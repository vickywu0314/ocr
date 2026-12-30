package com.ocrservice.provider.mock;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ocrservice.image.ImageLimits;
import com.ocrservice.provider.OcrProvider;
import com.ocrservice.provider.RawLabReport;
import com.ocrservice.provider.baidu.BaiduOcrProvider;
import com.ocrservice.provider.baidu.BaiduResponseMapper;
import java.io.IOException;
import java.io.InputStream;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/** 不访问外网,固定返回一份虚构的报告。数据用百度的格式存放,联调时能走到真实的字段映射。 */
@Component
@ConditionalOnProperty(name = "ocr.provider", havingValue = "mock")
public class MockOcrProvider implements OcrProvider {
    private final RawLabReport report;

    public MockOcrProvider(ObjectMapper objectMapper) throws IOException {
        try (InputStream in = new ClassPathResource("mock/lab-report.json").getInputStream()) {
            this.report = BaiduResponseMapper.toLabReport(objectMapper.readTree(in));
        }
    }

    @Override
    public ImageLimits imageLimits() {
        return BaiduOcrProvider.LIMITS;
    }

    @Override
    public RawLabReport recognizeLabReport(byte[] image) {
        return report;
    }
}
