package com.ocrservice.config;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.unit.DataSize;

@ConfigurationProperties("ocr")
public record OcrProperties(
        @DefaultValue("baidu") ProviderType provider,
        @DefaultValue("file:./config/lab-items.yml") String dictPath,
        @DefaultValue("0.90") BigDecimal minConfidence,
        @DefaultValue("10MB") DataSize maxUploadSize,
        @DefaultValue("50000000") long maxPixels,
        @DefaultValue Baidu baidu,
        @DefaultValue List<Client> clients) {

    public enum ProviderType { BAIDU, MOCK }

    public record Baidu(
            @DefaultValue("https://aip.baidubce.com") String baseUrl,
            @DefaultValue("") String apiKey,
            @DefaultValue("") String secretKey,
            @DefaultValue("5s") Duration connectTimeout,
            @DefaultValue("30s") Duration readTimeout,
            @DefaultValue("2") int maxConcurrent,
            @DefaultValue("500ms") Duration retryBackoff) {

        /** 不输出密钥。 */
        @Override
        public String toString() {
            return "Baidu[baseUrl=" + baseUrl + "]";
        }
    }

    public record Client(String appId, @DefaultValue("") String apiKey) {

        /** 不输出密钥。 */
        @Override
        public String toString() {
            return "Client[appId=" + appId + "]";
        }
    }
}
