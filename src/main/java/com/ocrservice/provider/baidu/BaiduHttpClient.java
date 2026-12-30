package com.ocrservice.provider.baidu;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ocrservice.config.OcrProperties;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** 发送表单请求,并把网络异常归类。异常中不保留 URL,因为其中带有 access_token。 */
class BaiduHttpClient {

    enum FailureKind { CONNECT, TIMEOUT, SERVER_ERROR, OTHER }

    static class TransportException extends RuntimeException {
        private final FailureKind kind;

        TransportException(FailureKind kind, String detail) {
            super(kind + " " + detail);
            this.kind = kind;
        }

        boolean retryable() {
            return kind == FailureKind.CONNECT || kind == FailureKind.SERVER_ERROR;
        }
    }

    private record RawResponse(int status, byte[] body) {
    }

    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final String baseUrl;

    BaiduHttpClient(OcrProperties.Baidu config, ObjectMapper objectMapper) {
        HttpClient http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(config.connectTimeout())
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(config.readTimeout());
        this.restClient = RestClient.builder().requestFactory(factory).build();
        this.objectMapper = objectMapper;
        this.baseUrl = config.baseUrl().replaceAll("/+$", "");
    }

    JsonNode postForm(String pathAndQuery, String form) {
        RawResponse response;
        try {
            response = restClient.post()
                    .uri(URI.create(baseUrl + pathAndQuery))
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(form.getBytes(StandardCharsets.US_ASCII))
                    .exchange((request, res) ->
                            new RawResponse(res.getStatusCode().value(), res.getBody().readAllBytes()));
        } catch (RestClientException e) {
            throw classify(e);
        }

        JsonNode body = null;
        try {
            body = objectMapper.readTree(response.body());
        } catch (JsonProcessingException e) {
            // 非 JSON,按状态码处理
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
        boolean hasErrorCode = body != null && body.hasNonNull("error_code");
        if (response.status() >= 500 && !hasErrorCode) {
            throw new TransportException(FailureKind.SERVER_ERROR, "status=" + response.status());
        }
        if (body == null || !body.isObject()) {
            throw new TransportException(FailureKind.OTHER, "非 JSON 响应 status=" + response.status());
        }
        return body;
    }

    private static TransportException classify(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof ConnectException || t instanceof HttpConnectTimeoutException) {
                return new TransportException(FailureKind.CONNECT, t.getClass().getSimpleName());
            }
            if (t instanceof HttpTimeoutException) {
                return new TransportException(FailureKind.TIMEOUT, t.getClass().getSimpleName());
            }
        }
        // 请求可能已经发出,重试会重复计费
        Throwable cause = e.getCause() == null ? e : e.getCause();
        return new TransportException(FailureKind.OTHER, cause.getClass().getSimpleName());
    }
}
