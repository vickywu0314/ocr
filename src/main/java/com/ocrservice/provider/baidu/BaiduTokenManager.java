package com.ocrservice.provider.baidu;

import com.fasterxml.jackson.databind.JsonNode;
import com.ocrservice.api.ErrorCode;
import com.ocrservice.api.OcrException;
import com.ocrservice.config.OcrProperties;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** access_token 只缓存在内存中,提前 1 天刷新;并发时只有一个线程去刷新。 */
class BaiduTokenManager {
    private static final Logger log = LoggerFactory.getLogger(BaiduTokenManager.class);
    private static final Duration REFRESH_AHEAD = Duration.ofDays(1);
    private static final Duration REFRESH_RETRY_INTERVAL = Duration.ofMinutes(1);

    private record Token(String value, Instant refreshAt, Instant expiresAt) {
    }

    private final BaiduHttpClient http;
    private final OcrProperties.Baidu config;
    private final Clock clock;
    private volatile Token cached;

    BaiduTokenManager(BaiduHttpClient http, OcrProperties.Baidu config, Clock clock) {
        this.http = http;
        this.config = config;
        this.clock = clock;
    }

    String get() {
        Token token = cached;
        if (token != null && clock.instant().isBefore(token.refreshAt())) {
            return token.value();
        }
        return refresh();
    }

    private synchronized String refresh() {
        Token current = cached;
        Instant now = clock.instant();
        if (current != null && now.isBefore(current.refreshAt())) {
            return current.value(); // 其它线程已经刷新
        }
        try {
            cached = fetch(now);
        } catch (RuntimeException e) {
            if (current == null || !now.isBefore(current.expiresAt())) {
                throw e;
            }
            // 提前刷新失败但旧 token 仍有效:继续使用,稍后再试
            log.warn("百度 token 提前刷新失败,继续使用未过期的 token");
            cached = new Token(current.value(), now.plus(REFRESH_RETRY_INTERVAL), current.expiresAt());
        }
        return cached.value();
    }

    /** 只有缓存中仍是刚才失败的那个 token 时才清除,避免误删其它线程刚取到的新 token。 */
    synchronized void invalidate(String failed) {
        if (cached != null && cached.value().equals(failed)) {
            cached = null;
        }
    }

    private Token fetch(Instant now) {
        JsonNode body = http.postForm("/oauth/2.0/token", "grant_type=client_credentials"
                + "&client_id=" + encode(config.apiKey())
                + "&client_secret=" + encode(config.secretKey()));
        String value = body.path("access_token").asText("");
        long expiresIn = body.path("expires_in").asLong(0);
        if (value.isEmpty() || expiresIn <= 0) {
            log.error("获取百度 token 失败 error={}", body.path("error").asText(body.path("error_code").asText()));
            throw new OcrException(ErrorCode.OCR_PROVIDER_ERROR);
        }
        Duration lifetime = Duration.ofSeconds(expiresIn);
        // 有效期很短时按一半计算,否则每次请求都会刷新
        Duration ahead = lifetime.compareTo(REFRESH_AHEAD.multipliedBy(2)) > 0 ? REFRESH_AHEAD : lifetime.dividedBy(2);
        return new Token(value, now.plus(lifetime).minus(ahead), now.plus(lifetime));
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
