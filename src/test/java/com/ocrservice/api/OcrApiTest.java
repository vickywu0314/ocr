package com.ocrservice.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ocrservice.TestData;
import com.ocrservice.provider.OcrProvider;
import com.ocrservice.provider.RawLabReport;
import com.ocrservice.provider.baidu.BaiduOcrProvider;
import com.sun.net.httpserver.HttpServer;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "ocr.provider=mock", "ocr.max-image-size=1MB", "ocr.download.trusted-hosts=localhost", "ocr.baidu.max-concurrent=1",
        "ocr.log-dir=target/test-logs",
        "ocr.clients[0].app-id=demo", "ocr.clients[0].api-key=demo-key",
        "ocr.clients[1].app-id=nokey", "ocr.clients[1].api-key="})
@ExtendWith(OutputCaptureExtension.class)
class OcrApiTest {
    /** 默认走 mock;个别用例替换返回内容。 */
    static volatile Supplier<RawLabReport> override;

    @TestConfiguration
    static class Config {
        @Bean
        @Primary
        OcrProvider switchable(com.ocrservice.provider.mock.MockOcrProvider mock) {
            return new OcrProvider() {
                @Override
                public com.ocrservice.image.ImageLimits imageLimits() {
                    return BaiduOcrProvider.LIMITS;
                }

                @Override
                public RawLabReport recognizeLabReport(byte[] image) {
                    return override == null ? mock.recognizeLabReport(image) : override.get();
                }
            };
        }
    }

    @Autowired
    private TestRestTemplate rest;
    private final ObjectMapper json = new ObjectMapper();
    private byte[] image;
    private HttpServer imageServer;
    private volatile byte[] served;

    @BeforeEach
    void setUp() throws Exception {
        override = null;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(100, 100, BufferedImage.TYPE_INT_RGB), "png", out);
        image = out.toByteArray();
        imageServer = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        imageServer.createContext("/", exchange -> {
            byte[] body = served;
            exchange.sendResponseHeaders(200, body.length);
            try (exchange) {
                exchange.getResponseBody().write(body);
            } catch (java.io.IOException e) {
                // 超限时客户端会提前断开
            }
        });
        imageServer.start();
    }

    @AfterEach
    void tearDown() {
        imageServer.stop(0);
    }

    private record Reply(int status, JsonNode body, String raw) {
        String code() {
            return body.path("code").asText();
        }
    }

    private Reply exchange(HttpMethod method, String path, String appId, String key, String body) throws Exception {
        HttpHeaders headers = new HttpHeaders();
        if (appId != null) {
            headers.add("X-App-Id", appId);
            headers.add("X-Api-Key", key);
        }
        if (body != null) {
            headers.setContentType(MediaType.APPLICATION_JSON);
        }
        ResponseEntity<byte[]> response = rest.exchange(path, method, new HttpEntity<>(body, headers), byte[].class);
        String raw = new String(response.getBody(), StandardCharsets.UTF_8);
        return new Reply(response.getStatusCode().value(), json.readTree(raw), raw);
    }

    private Reply post(String body) throws Exception {
        return exchange(HttpMethod.POST, "/api/ocr/recognize", "demo", "demo-key", body);
    }

    private String imageUrl() {
        return "http://localhost:" + imageServer.getAddress().getPort() + "/r.jpg?sign=secret-sign";
    }

    private Reply recognize(byte[] file, String type) throws Exception {
        served = file;
        return post(json.writeValueAsString(java.util.Map.of("type", type, "url", imageUrl())));
    }

    private static void assertError(Reply reply, int status, ErrorCode code) {
        assertThat(reply.status()).isEqualTo(status);
        assertThat(reply.code()).isEqualTo(code.name());
        assertThat(reply.body().get("data").isNull()).isTrue();
        assertThat(reply.body().get("requestId").asText()).isNotEmpty();
    }

    @Test
    void recognizesWithMockAndLogsNoPrivateData(CapturedOutput output) throws Exception {
        Reply reply = recognize(image, "LAB_REPORT");
        assertThat(reply.status()).isEqualTo(200);
        JsonNode data = reply.body().get("data");
        assertThat(data.at("/report/patientName").asText()).isEqualTo("张三");
        assertThat(data.get("items")).hasSize(4);
        JsonNode hct = data.get("items").get(1);
        assertThat(hct.get("code").asText()).isEqualTo("BLD_HCT");
        assertThat(hct.get("comparator").isNull()).isTrue();
        // 数字按普通写法输出,不能是 3.5E+1
        assertThat(reply.raw()).contains("\"value\":39.7,").contains("\"rangeLow\":35,").contains("\"rangeHigh\":45,");
        assertThat(data.at("/summary/matched").asInt()).isEqualTo(3);

        String unmatched = Files.readString(Path.of("target/test-logs/unmatched-items.log"));
        assertThat(unmatched).contains("name=[示例未知项目] code=[XYZ] unit=[mg/L] specimen=[BLOOD]");
        assertThat(output).contains("appId=demo type=LAB_REPORT").contains("rows=4");
        for (String log : new String[] {output.toString(), unmatched}) {
            assertThat(log).doesNotContain("张三", "0.397", "39.7", "示例医院", "demo-key", "secret-sign");
        }
    }

    @Test
    void rejectsBadCredentials() throws Exception {
        String path = "/api/ocr/lab-items";
        assertError(exchange(HttpMethod.GET, path, null, null, null), 401, ErrorCode.UNAUTHORIZED);
        assertError(exchange(HttpMethod.GET, path, "demo", "wrong", null), 401, ErrorCode.UNAUTHORIZED);
        assertError(exchange(HttpMethod.GET, path, "other", "demo-key", null), 401, ErrorCode.UNAUTHORIZED);
        // 没有配置 key 的客户端不可用,不能当成免鉴权
        assertError(exchange(HttpMethod.GET, path, "nokey", "", null), 401, ErrorCode.UNAUTHORIZED);
        assertError(exchange(HttpMethod.POST, "/api/ocr/recognize", "demo", "wrong",
                "{\"type\":\"LAB_REPORT\",\"url\":\"" + imageUrl() + "\"}"), 401, ErrorCode.UNAUTHORIZED);
    }

    @Test
    void listsDictionaryAndHealth() throws Exception {
        Reply items = exchange(HttpMethod.GET, "/api/ocr/lab-items", "demo", "demo-key", null);
        assertThat(items.raw()).contains("{\"code\":\"BLD_WBC\",\"name\":\"白细胞计数\",\"specimen\":\"血\",\"unit\":\"10^9/L\"}");
        Reply health = exchange(HttpMethod.GET, "/actuator/health", null, null, null);
        assertThat(health.body().get("status").asText()).isEqualTo("UP");
    }

    @Test
    void validatesParametersAndImages() throws Exception {
        assertError(recognize(image, "INVOICE"), 400, ErrorCode.INVALID_PARAM);
        assertError(post("{\"url\":\"" + imageUrl() + "\"}"), 400, ErrorCode.INVALID_PARAM);
        assertError(post("{\"type\":\"LAB_REPORT\"}"), 400, ErrorCode.INVALID_PARAM);
        assertError(post("{broken"), 400, ErrorCode.INVALID_PARAM);
        // 不能借本服务访问服务器内网
        assertError(post("{\"type\":\"LAB_REPORT\",\"url\":\"http://127.0.0.1:1/\"}"), 400, ErrorCode.INVALID_PARAM);
        // 扩展名是 .jpg,内容不是图片
        assertError(recognize("not an image".getBytes(), "LAB_REPORT"), 400, ErrorCode.INVALID_IMAGE);
        assertError(recognize(new byte[1024 * 1024 + 1], "LAB_REPORT"), 413, ErrorCode.IMAGE_TOO_LARGE);
        assertThat(exchange(HttpMethod.GET, "/api/ocr/recognize", "demo", "demo-key", null).status()).isEqualTo(405);
        assertThat(exchange(HttpMethod.GET, "/nothing", "demo", "demo-key", null).status()).isEqualTo(404);
    }

    @Test
    void reportsEmptyResultAndHidesUnexpectedErrors(CapturedOutput output) throws Exception {
        override = () -> TestData.report("血清", null);
        assertError(recognize(image, "LAB_REPORT"), 422, ErrorCode.NO_CONTENT_RECOGNIZED);
        override = () -> {
            throw new IllegalStateException("张三 0.397");
        };
        Reply reply = recognize(image, "LAB_REPORT");
        assertError(reply, 500, ErrorCode.INTERNAL_ERROR);
        assertThat(reply.raw()).doesNotContain("张三", "IllegalState");
        assertThat(output).contains("IllegalStateException").doesNotContain("张三");
    }

    @Test
    void rejectsWhenConcurrencyIsFull() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        override = () -> {
            entered.countDown();
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return TestData.report("血清", null, TestData.row("葡萄糖", "GLU", "5", "mmol/L", "", ""));
        };
        ExecutorService pool = Executors.newSingleThreadExecutor();
        Future<Reply> first = pool.submit(() -> recognize(image, "LAB_REPORT"));
        assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
        assertError(recognize(image, "LAB_REPORT"), 503, ErrorCode.OCR_BUSY);
        release.countDown();
        assertThat(first.get().status()).isEqualTo(200);
        assertThat(recognize(image, "LAB_REPORT").status()).isEqualTo(200);
        pool.shutdown();
    }
}
