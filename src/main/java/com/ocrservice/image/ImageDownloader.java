package com.ocrservice.image;

import com.ocrservice.api.ErrorCode;
import com.ocrservice.api.OcrException;
import com.ocrservice.config.OcrProperties;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.SystemDefaultDnsResolver;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.HttpHost;
import org.apache.hc.core5.util.Timeout;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 下载调用方给出的图片 URL,只保存在内存中。
 *
 * <p>只允许访问公网地址,防止借本服务访问服务器内网。检查放在 DNS 解析这一步:连接使用的就是检查过的地址,
 * 重定向后的地址同样会被检查,也不能通过两次解析结果不同来绕过。
 *
 * <p>URL 中可能带有签名,日志里不记录。
 */
@Component
public class ImageDownloader {
    private static final Logger log = LoggerFactory.getLogger(ImageDownloader.class);
    private static final int MAX_URL_LENGTH = 4096;
    private static final int MAX_REDIRECTS = 3;

    private static final class BlockedAddressException extends UnknownHostException {
    }

    private final int maxBytes;
    private final long totalTimeoutMillis;
    private final List<String> trustedHosts;
    private final Semaphore permits;
    private final CloseableHttpClient http;
    private final ScheduledExecutorService watchdog;

    public ImageDownloader(OcrProperties properties) {
        OcrProperties.Download config = properties.download();
        this.maxBytes = Math.toIntExact(properties.maxImageSize().toBytes());
        this.totalTimeoutMillis = config.totalTimeout().toMillis();
        this.trustedHosts = config.trustedHosts().stream().map(h -> h.toLowerCase(Locale.ROOT)).toList();
        this.permits = new Semaphore(config.maxConcurrent());
        Timeout connect = Timeout.of(config.connectTimeout());
        Timeout total = Timeout.of(config.totalTimeout());
        this.http = HttpClients.custom()
                .setConnectionManager(PoolingHttpClientConnectionManagerBuilder.create()
                        .setDnsResolver(new CheckedDnsResolver())
                        .setMaxConnTotal(config.maxConcurrent())
                        .setMaxConnPerRoute(config.maxConcurrent())
                        .setDefaultConnectionConfig(ConnectionConfig.custom()
                                .setConnectTimeout(connect).setSocketTimeout(total).build())
                        .build())
                .setDefaultRequestConfig(RequestConfig.custom()
                        .setResponseTimeout(total).setMaxRedirects(MAX_REDIRECTS).build())
                .setConnectionReuseStrategy((request, response, context) -> false)
                .setUserAgent("ocr-service")
                .disableAutomaticRetries()
                .disableCookieManagement()
                .disableAuthCaching()
                .disableContentCompression()
                .build();
        this.watchdog = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "image-download-watchdog");
            thread.setDaemon(true);
            return thread;
        });
    }

    @PreDestroy
    void close() throws IOException {
        watchdog.shutdownNow();
        http.close();
    }

    public byte[] download(String url) {
        HttpGet request = new HttpGet(parse(url));
        if (!permits.tryAcquire()) {
            throw new OcrException(ErrorCode.OCR_BUSY);
        }
        // 读超时只限制每次读取的间隔,总时长由定时取消保证
        Future<?> timeout = watchdog.schedule(request::cancel, totalTimeoutMillis, TimeUnit.MILLISECONDS);
        HttpHost target = new HttpHost(
                request.getScheme(), request.getAuthority().getHostName(), request.getAuthority().getPort());
        try (ClassicHttpResponse response = http.executeOpen(target, request, null)) {
            try {
                return read(response);
            } finally {
                request.cancel(); // 直接断开,不读完剩余内容
            }
        } catch (BlockedAddressException e) {
            throw new OcrException(ErrorCode.INVALID_PARAM, "不允许访问该 url 指向的地址");
        } catch (IOException e) {
            log.warn("图片下载失败 {}", e.getClass().getSimpleName());
            throw new OcrException(ErrorCode.IMAGE_DOWNLOAD_FAILED);
        } finally {
            timeout.cancel(false);
            permits.release();
        }
    }

    private byte[] read(ClassicHttpResponse response) throws IOException {
        if (response.getCode() != 200 || response.getEntity() == null) {
            log.warn("图片下载失败 status={}", response.getCode());
            throw new OcrException(ErrorCode.IMAGE_DOWNLOAD_FAILED,
                    "图片下载失败,对方返回 HTTP " + response.getCode());
        }
        byte[] data = response.getEntity().getContent().readNBytes(maxBytes + 1);
        if (data.length > maxBytes) {
            throw new OcrException(ErrorCode.IMAGE_TOO_LARGE, "图片超过大小限制");
        }
        return data;
    }

    private static URI parse(String url) {
        if (url == null || url.isBlank() || url.length() > MAX_URL_LENGTH) {
            throw new OcrException(ErrorCode.INVALID_PARAM, "url 不能为空或过长");
        }
        try {
            // 链接中的中文转成百分号编码,已有的编码和签名保持不变
            URI uri = URI.create(URI.create(url.strip()).toASCIIString());
            boolean web = "http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme());
            if (web && uri.getHost() != null && uri.getRawUserInfo() == null) {
                return uri;
            }
        } catch (IllegalArgumentException e) {
            // 与格式不符的情况一并处理
        }
        throw new OcrException(ErrorCode.INVALID_PARAM, "url 必须是 http 或 https 的图片链接");
    }

    private final class CheckedDnsResolver implements DnsResolver {
        @Override
        public InetAddress[] resolve(String host) throws UnknownHostException {
            InetAddress[] addresses = SystemDefaultDnsResolver.INSTANCE.resolve(host);
            if (!isTrusted(host)) {
                for (InetAddress address : addresses) {
                    if (!isPublic(address)) {
                        throw new BlockedAddressException();
                    }
                }
            }
            return addresses;
        }

        @Override
        public String resolveCanonicalHostname(String host) {
            return host;
        }
    }

    private boolean isTrusted(String host) {
        String name = host.toLowerCase(Locale.ROOT);
        return trustedHosts.stream().anyMatch(t -> t.startsWith(".") ? name.endsWith(t) : name.equals(t));
    }

    static boolean isPublic(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
                || address.isSiteLocalAddress() || address.isMulticastAddress()) {
            return false;
        }
        byte[] b = address.getAddress();
        int b0 = b[0] & 0xFF;
        int b1 = b[1] & 0xFF;
        if (b.length == 4) {
            return b0 != 0 && b0 < 240                       // 本网络、保留地址
                    && !(b0 == 100 && b1 >= 64 && b1 < 128)  // 运营商及云厂商内网
                    && !(b0 == 192 && b1 == 0 && b[2] == 0)
                    && !(b0 == 198 && (b1 == 18 || b1 == 19));
        }
        // IPv6 只放行全球单播 2000::/3,并排除内嵌 IPv4 的 6to4 和 Teredo
        boolean globalUnicast = (b0 & 0xE0) == 0x20;
        boolean sixToFour = b0 == 0x20 && b1 == 0x02;
        boolean teredo = b0 == 0x20 && b1 == 0x01 && b[2] == 0 && b[3] == 0;
        return globalUnicast && !sixToFour && !teredo;
    }
}
