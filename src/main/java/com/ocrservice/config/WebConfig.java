package com.ocrservice.config;

import jakarta.servlet.MultipartConfigElement;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class WebConfig {

    /** 内存阈值不小于请求上限,因此上传的图片始终在内存中,不会产生临时文件。 */
    @Bean
    MultipartConfigElement multipartConfig(OcrProperties properties) {
        long maxFile = properties.maxUploadSize().toBytes();
        long maxRequest = maxFile + 1024 * 1024;
        return new MultipartConfigElement("", maxFile, maxRequest, Math.toIntExact(maxRequest));
    }
}
