package com.ocrservice.provider.baidu;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ocrservice.api.ErrorCode;
import com.ocrservice.api.OcrException;
import com.ocrservice.config.OcrProperties;
import com.ocrservice.image.ImageLimits;
import com.ocrservice.provider.OcrProvider;
import com.ocrservice.provider.RawLabReport;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Base64;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "ocr.provider", havingValue = "baidu", matchIfMissing = true)
public class BaiduOcrProvider implements OcrProvider {
    /** 百度限制编码后 4M(4194304),这里留出余量。 */
    public static final ImageLimits LIMITS = new ImageLimits(4_100_000, 15, 4096);

    private static final Logger log = LoggerFactory.getLogger(BaiduOcrProvider.class);
    private static final String LAB_REPORT_PATH = "/rest/2.0/ocr/v1/medical_report_detection";
    private static final int MAX_RETRIES = 2;
    private static final Set<Integer> TOKEN_INVALID = Set.of(110, 111);
    private static final Set<Integer> TRANSIENT = Set.of(1, 2, 4, 18);
    private static final Set<Integer> RATE_LIMITED = Set.of(4, 18);
    private static final Set<Integer> QUOTA_EXCEEDED = Set.of(17, 19);

    private final BaiduHttpClient http;
    private final BaiduTokenManager tokens;
    private final long backoffMillis;

    public BaiduOcrProvider(OcrProperties properties, ObjectMapper objectMapper) {
        OcrProperties.Baidu config = properties.baidu();
        if (config.apiKey().isBlank() || config.secretKey().isBlank()) {
            throw new IllegalStateException("ocr.provider=baidu 但缺少百度密钥,请设置环境变量 "
                    + "BAIDU_OCR_API_KEY 和 BAIDU_OCR_SECRET_KEY;没有密钥时可设置 ocr.provider=mock");
        }
        this.http = new BaiduHttpClient(config, objectMapper);
        this.tokens = new BaiduTokenManager(http, config, Clock.systemUTC());
        this.backoffMillis = config.retryBackoff().toMillis();
    }

    @Override
    public ImageLimits imageLimits() {
        return LIMITS;
    }

    @Override
    public RawLabReport recognizeLabReport(byte[] image) {
        String form = "image=" + URLEncoder.encode(Base64.getEncoder().encodeToString(image), StandardCharsets.US_ASCII)
                + "&probability=true";
        return BaiduResponseMapper.toLabReport(call(LAB_REPORT_PATH, form));
    }

    private JsonNode call(String path, String form) {
        boolean tokenRetried = false;
        int retries = 0;
        while (true) {
            ErrorCode failure;
            try {
                String token = tokens.get();
                JsonNode body = http.postForm(
                        path + "?access_token=" + URLEncoder.encode(token, StandardCharsets.UTF_8), form);
                int errorCode = body.path("error_code").asInt(0);
                if (errorCode == 0) {
                    return body;
                }
                log.warn("百度返回错误 error_code={} log_id={}", errorCode, body.path("log_id").asText());
                if (TOKEN_INVALID.contains(errorCode) && !tokenRetried) {
                    tokenRetried = true;
                    tokens.invalidate(token);
                    continue;
                }
                if (QUOTA_EXCEEDED.contains(errorCode)) {
                    throw new OcrException(ErrorCode.OCR_QUOTA_EXCEEDED);
                }
                if (!TRANSIENT.contains(errorCode)) {
                    throw new OcrException(ErrorCode.OCR_PROVIDER_ERROR);
                }
                failure = RATE_LIMITED.contains(errorCode) ? ErrorCode.OCR_BUSY : ErrorCode.OCR_PROVIDER_ERROR;
            } catch (BaiduHttpClient.TransportException e) {
                log.warn("调用百度失败 {}", e.getMessage());
                if (!e.retryable()) {
                    throw new OcrException(ErrorCode.OCR_PROVIDER_ERROR);
                }
                failure = ErrorCode.OCR_PROVIDER_ERROR;
            }
            if (retries >= MAX_RETRIES) {
                throw new OcrException(failure);
            }
            sleep(backoffMillis << retries++);
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new OcrException(ErrorCode.OCR_BUSY);
        }
    }
}
