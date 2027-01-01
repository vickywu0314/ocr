package com.ocrservice.image;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.ocrservice.TestData;
import com.ocrservice.api.ErrorCode;
import com.ocrservice.api.OcrException;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** 测试配置中只有 localhost 可以指向本机,127.0.0.1 等写法仍应被拦截。 */
@ExtendWith(OutputCaptureExtension.class)
class ImageDownloaderTest {
    private final ImageDownloader downloader = new ImageDownloader(TestData.properties("http://unused"));
    private final AtomicInteger hits = new AtomicInteger();
    private volatile String lastUri;
    private HttpServer server;
    private ExecutorService threads;
    private int port;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        threads = Executors.newCachedThreadPool();
        server.setExecutor(threads);
        port = server.getAddress().getPort();
        server.createContext("/", exchange -> {
            hits.incrementAndGet();
            lastUri = exchange.getRequestURI().toString();
            String path = exchange.getRequestURI().getPath();
            try (exchange; OutputStream out = exchange.getResponseBody()) {
                switch (path) {
                    case "/missing" -> exchange.sendResponseHeaders(404, -1);
                    case "/to-blocked" -> {
                        exchange.getResponseHeaders().add("Location", "http://127.0.0.1:" + port + "/secret");
                        exchange.sendResponseHeaders(302, -1);
                    }
                    case "/to-file" -> {
                        exchange.getResponseHeaders().add("Location", "file:///etc/passwd");
                        exchange.sendResponseHeaders(302, -1);
                    }
                    case "/redirect" -> {
                        exchange.getResponseHeaders().add("Location", "/ok");
                        exchange.sendResponseHeaders(302, -1);
                    }
                    case "/huge" -> {
                        exchange.sendResponseHeaders(200, 0);
                        for (int i = 0; i < 11; i++) {
                            out.write(new byte[1024 * 1024]);
                        }
                    }
                    case "/drip" -> {
                        exchange.sendResponseHeaders(200, 0);
                        for (int i = 0; i < 50; i++) {
                            out.write(1);
                            out.flush();
                            Thread.sleep(100);
                        }
                    }
                    default -> {
                        exchange.sendResponseHeaders(200, 3);
                        out.write(new byte[] {1, 2, 3});
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (IOException e) {
                // 客户端提前断开
            }
        });
        server.start();
    }

    @AfterEach
    void stop() throws IOException {
        downloader.close();
        server.stop(0);
        threads.shutdownNow();
    }

    private String url(String path) {
        return "http://localhost:" + port + path;
    }

    private ErrorCode failure(String url) {
        return catchThrowableOfType(OcrException.class, () -> downloader.download(url)).code();
    }

    @Test
    void downloadsAndFollowsRedirect() {
        assertThat(downloader.download(url("/ok"))).containsExactly(1, 2, 3);
        assertThat(downloader.download(url("/redirect"))).containsExactly(1, 2, 3);
    }

    @Test
    void keepsSignatureAndEncodesChinese() {
        downloader.download(url("/报告.jpg?sign=a%2Fb%3D&t=1"));
        assertThat(lastUri).isEqualTo("/%E6%8A%A5%E5%91%8A.jpg?sign=a%2Fb%3D&t=1");
    }

    @ParameterizedTest
    @ValueSource(strings = {"127.0.0.1", "127.1", "2130706433", "0.0.0.0", "[::1]", "[::ffff:127.0.0.1]"})
    void neverConnectsToLoopback(String host) {
        // 有的写法会被判为格式错误或无法解析,关键是请求没有到达本机服务
        assertThat(failure("http://" + host + ":" + port + "/secret"))
                .isIn(ErrorCode.INVALID_PARAM, ErrorCode.IMAGE_DOWNLOAD_FAILED);
        assertThat(hits).hasValue(0);
    }

    @Test
    void checksRedirectTarget() {
        assertThat(failure(url("/to-blocked"))).isEqualTo(ErrorCode.INVALID_PARAM);
        assertThat(hits).hasValue(1);
        assertThat(failure(url("/to-file"))).isEqualTo(ErrorCode.IMAGE_DOWNLOAD_FAILED);
    }

    @ParameterizedTest
    @ValueSource(strings = {"10.0.0.1", "172.16.0.1", "192.168.1.1", "169.254.169.254", "169.254.0.23", "100.64.0.1",
            "0.0.0.0", "224.0.0.1", "255.255.255.255", "198.18.0.1", "::1", "fd00::1", "fe80::1", "64:ff9b::7f00:1",
            "2002:7f00:1::", "::ffff:10.0.0.1"})
    void nonPublicAddresses(String address) throws Exception {
        assertThat(ImageDownloader.isPublic(InetAddress.getByName(address))).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"1.1.1.1", "49.233.85.32", "100.128.0.1", "2400:3200::1"})
    void publicAddresses(String address) throws Exception {
        assertThat(ImageDownloader.isPublic(InetAddress.getByName(address))).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "not a url", "ftp://example.com/a.jpg", "file:///etc/passwd", "/a.jpg",
            "http://user:pw@example.com/a.jpg"})
    void rejectsInvalidUrls(String url) {
        assertThat(failure(url)).isEqualTo(ErrorCode.INVALID_PARAM);
    }

    @Test
    void reportsDownloadProblems(CapturedOutput output) {
        assertThat(failure(url("/missing?sign=secret-sign"))).isEqualTo(ErrorCode.IMAGE_DOWNLOAD_FAILED);
        assertThat(failure(url("/huge"))).isEqualTo(ErrorCode.IMAGE_TOO_LARGE);
        server.stop(0);
        assertThat(failure(url("/ok?sign=secret-sign"))).isEqualTo(ErrorCode.IMAGE_DOWNLOAD_FAILED);
        assertThat(output).contains("status=404").doesNotContain("secret-sign");
    }

    @Test
    void limitsTotalTime() {
        long start = System.nanoTime();
        assertThat(failure(url("/drip"))).isEqualTo(ErrorCode.IMAGE_DOWNLOAD_FAILED);
        assertThat((System.nanoTime() - start) / 1_000_000).isBetween(700L, 3000L);
    }
}
