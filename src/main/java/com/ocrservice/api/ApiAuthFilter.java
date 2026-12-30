package com.ocrservice.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ocrservice.config.OcrProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** 生成 requestId 并校验调用方身份。在解析 multipart 之前执行,未授权的请求不会读取图片。 */
@Component
public class ApiAuthFilter extends OncePerRequestFilter {
    public static final String REQUEST_ID = "ocr.requestId";
    public static final String APP_ID = "ocr.appId";
    private static final Logger log = LoggerFactory.getLogger(ApiAuthFilter.class);

    private final ObjectMapper objectMapper;
    private final Map<String, byte[]> keyDigests = new HashMap<>();

    public ApiAuthFilter(OcrProperties properties, ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        for (OcrProperties.Client client : properties.clients()) {
            if (client.appId() == null || client.appId().isBlank()) {
                throw new IllegalStateException("ocr.clients 中存在没有 app-id 的条目");
            }
            if (client.apiKey().isBlank()) {
                log.warn("客户端 {} 没有配置 api-key,该客户端不可用", client.appId());
            } else if (keyDigests.put(client.appId(), sha256(client.apiKey())) != null) {
                throw new IllegalStateException("ocr.clients 中 app-id 重复: " + client.appId());
            }
        }
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        // 只放行健康检查;其余路径一律鉴权,避免靠路径匹配时被变形的 URL 绕过
        return "/actuator/health".equals(request.getRequestURI());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String requestId = UUID.randomUUID().toString().replace("-", "");
        request.setAttribute(REQUEST_ID, requestId);

        String appId = request.getHeader("X-App-Id");
        if (!authorized(appId, request.getHeader("X-Api-Key"))) {
            log.warn("requestId={} code={}", requestId, ErrorCode.UNAUTHORIZED);
            response.setStatus(ErrorCode.UNAUTHORIZED.httpStatus());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            objectMapper.writeValue(response.getOutputStream(), ApiResponse.error(
                    ErrorCode.UNAUTHORIZED, ErrorCode.UNAUTHORIZED.defaultMessage(), requestId));
            return;
        }
        request.setAttribute(APP_ID, appId);
        chain.doFilter(request, response);
    }

    private boolean authorized(String appId, String apiKey) {
        byte[] expected = appId == null ? null : keyDigests.get(appId);
        byte[] actual = sha256(apiKey == null ? "" : apiKey);
        // appId 不存在时也做一次比较,耗时不暴露 appId 是否存在
        boolean equal = MessageDigest.isEqual(expected == null ? new byte[actual.length] : expected, actual);
        return expected != null && equal;
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
