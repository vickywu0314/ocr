package com.ocrservice.provider.baidu;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ocrservice.TestData;
import com.ocrservice.api.ErrorCode;
import com.ocrservice.api.OcrException;
import com.ocrservice.provider.RawLabReport;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.List;
import java.util.ArrayList;
import java.util.Queue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class BaiduOcrProviderTest {
    private static final String SUCCESS = """
            {"log_id": 42, "words_result": {
              "CommonData": [{"word_name": "年龄", "word": "8个月"}],
              "Item": [[
                {"word_name": "结果", "word": "5.0", "probability": {"average": 0.99, "min": 0.91}},
                {"word_name": "项目名称", "word": "葡萄糖", "probability": {"average": 0.99, "min": 0.95}},
                {"word_name": "单位", "word": ""}]]}}""";

    private HttpServer server;
    private ExecutorService serverThreads;
    private BaiduOcrProvider provider;
    private final AtomicInteger tokenCalls = new AtomicInteger();
    private final List<String> ocrRequests = Collections.synchronizedList(new ArrayList<>());
    private final Queue<String> replies = new ArrayDeque<>();
    private volatile long ocrDelayMillis;
    private volatile String tokenReply;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        serverThreads = Executors.newCachedThreadPool();
        server.setExecutor(serverThreads);
        server.createContext("/oauth/2.0/token", exchange -> {
            exchange.getRequestBody().readAllBytes();
            int n = tokenCalls.incrementAndGet();
            sleep(30);
            reply(exchange, 200, tokenReply != null ? tokenReply
                    : "{\"access_token\":\"secret-token-" + n + "\",\"expires_in\":2592000}");
        });
        server.createContext("/rest/2.0/ocr/v1/medical_report_detection", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            ocrRequests.add(exchange.getRequestURI().getQuery() + " " + body);
            sleep(ocrDelayMillis);
            String next;
            synchronized (replies) {
                next = replies.isEmpty() ? SUCCESS : replies.poll();
            }
            boolean status = next.matches("\\d{3}");
            reply(exchange, status ? Integer.parseInt(next) : 200, status ? "<html/>" : next);
        });
        server.start();
        provider = new BaiduOcrProvider(
                TestData.properties("http://127.0.0.1:" + server.getAddress().getPort()), new ObjectMapper());
    }

    @AfterEach
    void stop() {
        server.stop(0);
        serverThreads.shutdownNow();
    }

    private static void reply(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static String error(int code) {
        return "{\"error_code\":" + code + ",\"error_msg\":\"x\"}";
    }

    private RawLabReport call() {
        return provider.recognizeLabReport(new byte[] {(byte) 0xFB, (byte) 0xFF});
    }

    private ErrorCode failure() {
        return catchThrowableOfType(OcrException.class, this::call).code();
    }

    @Test
    void mapsFieldsByNameAndCachesToken() {
        RawLabReport report = call();
        call();
        assertThat(tokenCalls).hasValue(1);
        assertThat(report.logId()).isEqualTo("42");
        assertThat(report.header().age()).isEqualTo("8个月");
        assertThat(report.header().hospital()).isNull();
        RawLabReport.Row row = report.rows().get(0);
        assertThat(row.name().text()).isEqualTo("葡萄糖");
        assertThat(row.result().confidence()).isEqualByComparingTo("0.91");
        assertThat(row.unit().text()).isEmpty();
        assertThat(row.code().text()).isNull();
        // base64 的 + / = 必须再做 urlencode
        assertThat(ocrRequests.get(0)).isEqualTo("access_token=secret-token-1 image=%2B%2F8%3D&probability=true");
    }

    @Test
    void refreshesTokenOnceWhenCalledConcurrently() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(8);
        List<Future<RawLabReport>> futures = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            futures.add(pool.submit(this::call));
        }
        for (Future<RawLabReport> future : futures) {
            future.get();
        }
        pool.shutdown();
        assertThat(tokenCalls).hasValue(1);
    }

    @ParameterizedTest
    @CsvSource({"110", "111"})
    void retriesOnceWithNewToken(int code) {
        replies.add(error(code));
        call();
        assertThat(tokenCalls).hasValue(2);
        assertThat(ocrRequests.get(1)).startsWith("access_token=secret-token-2 ");

        ocrRequests.clear();
        replies.addAll(List.of(error(code), error(code)));
        assertThat(failure()).isEqualTo(ErrorCode.OCR_PROVIDER_ERROR);
        assertThat(ocrRequests).hasSize(2);
    }

    @Test
    void retriesTransientErrors() {
        replies.addAll(List.of(error(18), "502"));
        call();
        assertThat(ocrRequests).hasSize(3);
    }

    @ParameterizedTest
    @CsvSource({"18,OCR_BUSY,3", "4,OCR_BUSY,3", "1,OCR_PROVIDER_ERROR,3", "2,OCR_PROVIDER_ERROR,3",
            "17,OCR_QUOTA_EXCEEDED,1", "19,OCR_QUOTA_EXCEEDED,1", "216201,OCR_PROVIDER_ERROR,1"})
    void mapsErrorCodeInsideHttp200(int code, ErrorCode expected, int calls) {
        replies.addAll(List.of(error(code), error(code), error(code)));
        assertThat(failure()).isEqualTo(expected);
        assertThat(ocrRequests).hasSize(calls);
    }

    @Test
    void doesNotRetryReadTimeout(CapturedOutput output) {
        call();
        ocrRequests.clear();
        ocrDelayMillis = 1500;
        assertThat(failure()).isEqualTo(ErrorCode.OCR_PROVIDER_ERROR);
        assertThat(ocrRequests).hasSize(1);
        assertThat(output).contains("TIMEOUT").doesNotContain("secret-token");
    }

    @Test
    void retriesConnectionFailure(CapturedOutput output) {
        call();
        server.stop(0);
        assertThat(failure()).isEqualTo(ErrorCode.OCR_PROVIDER_ERROR);
        assertThat(output.getOut().split("CONNECT", -1)).hasSize(4);
        assertThat(output).doesNotContain("secret-token");
    }

    @Test
    void rejectedKeysAreReportedAsProviderError(CapturedOutput output) {
        tokenReply = "{\"error\":\"invalid_client\"}";
        assertThat(failure()).isEqualTo(ErrorCode.OCR_PROVIDER_ERROR);
        assertThat(ocrRequests).isEmpty();
        assertThat(output).contains("invalid_client").doesNotContain("test-sk");
    }
}
