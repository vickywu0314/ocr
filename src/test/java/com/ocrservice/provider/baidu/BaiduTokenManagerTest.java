package com.ocrservice.provider.baidu;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ocrservice.TestData;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class BaiduTokenManagerTest {
    private Instant now = Instant.parse("2026-01-01T00:00:00Z");
    private int calls;
    private boolean failing;

    private final BaiduHttpClient http =
            new BaiduHttpClient(TestData.properties("http://unused").baidu(), new ObjectMapper()) {
                @Override
                JsonNode postForm(String path, String form) {
                    calls++;
                    if (failing) {
                        throw new TransportException(FailureKind.CONNECT, "x");
                    }
                    return new ObjectMapper().createObjectNode().put("access_token", "t" + calls)
                            .put("expires_in", Duration.ofDays(30).toSeconds());
                }
            };
    private final Clock clock = new Clock() {
        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    };
    private final BaiduTokenManager tokens =
            new BaiduTokenManager(http, TestData.properties("http://unused").baidu(), clock);

    @Test
    void refreshesOneDayBeforeExpiry() {
        assertThat(tokens.get()).isEqualTo("t1");
        now = now.plus(Duration.ofDays(29)).minusSeconds(1);
        assertThat(tokens.get()).isEqualTo("t1");
        now = now.plusSeconds(1);
        assertThat(tokens.get()).isEqualTo("t2");
    }

    @Test
    void keepsValidTokenWhenEarlyRefreshFails() {
        tokens.get();
        now = now.plus(Duration.ofDays(29));
        failing = true;
        assertThat(tokens.get()).isEqualTo("t1");
        failing = false;
        now = now.plus(Duration.ofMinutes(2));
        assertThat(tokens.get()).isEqualTo("t3");
    }

    @Test
    void invalidatesOnlyTheFailedToken() {
        tokens.get();
        tokens.invalidate("older-token");
        assertThat(tokens.get()).isEqualTo("t1");
        tokens.invalidate("t1");
        assertThat(tokens.get()).isEqualTo("t2");
    }
}
