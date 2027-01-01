package com.ocrservice;

import com.ocrservice.config.OcrProperties;
import com.ocrservice.provider.RawField;
import com.ocrservice.provider.RawLabReport;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import org.springframework.util.unit.DataSize;

/** 虚构的测试数据。 */
public final class TestData {
    private TestData() {
    }

    public static OcrProperties properties(String baseUrl) {
        return new OcrProperties(OcrProperties.ProviderType.BAIDU, "classpath:lab-items.yml", new BigDecimal("0.90"),
                DataSize.ofMegabytes(10), 50_000_000,
                new OcrProperties.Download(Duration.ofSeconds(1), Duration.ofMillis(800), 2, List.of("localhost")),
                new OcrProperties.Baidu(baseUrl, "test-ak", "test-sk", Duration.ofSeconds(1), Duration.ofMillis(500),
                        2, Duration.ofMillis(5)),
                List.of());
    }

    public static RawField field(String text) {
        return text == null ? RawField.MISSING : new RawField(text, new BigDecimal("0.98"));
    }

    public static RawLabReport.Row row(String name, String code, String result, String unit, String range, String flag) {
        return new RawLabReport.Row(field(name), field(code), field(result), field(unit), field(range), field(flag),
                RawField.MISSING);
    }

    public static RawLabReport report(String specimen, String reportName, RawLabReport.Row... rows) {
        return new RawLabReport("1", new RawLabReport.Header("示例医院", reportName, "张三", "男", "8个月", "内科",
                specimen, null, "2026-01-01 08:00:00", null), List.of(rows));
    }
}
