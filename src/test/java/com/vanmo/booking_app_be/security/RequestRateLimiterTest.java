package com.vanmo.booking_app_be.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

import com.vanmo.booking_app_be.exception.AppException;
import com.vanmo.booking_app_be.exception.ErrorCode;

/**
 * Shared by the AI calls and the anonymous sign-ups. The AI limiter it replaced kept every key forever: every new
 * client address added one, and IPv6 gives a single attacker millions.
 */
class RequestRateLimiterTest {

    private static final Duration HOUR = Duration.ofHours(1);

    private final AtomicLong now = new AtomicLong(1_000_000L);
    private final RequestRateLimiter limiter = new RequestRateLimiter(now::get);

    private void call(String key, int limit) {
        limiter.check(key, limit, HOUR, ErrorCode.TOO_MANY_REQUESTS);
    }

    @Test
    void theCallPastTheLimitIsRefusedWithTheCallersOwnCode() {
        for (int i = 0; i < 3; i++) {
            call("signup:203.0.113.1", 3);
        }

        assertThatThrownBy(() -> call("signup:203.0.113.1", 3))
                .isInstanceOfSatisfying(
                        AppException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.TOO_MANY_REQUESTS));
        assertThatThrownBy(() -> limiter.check("ai:x", 0, HOUR, ErrorCode.AI_RATE_LIMITED))
                .isInstanceOfSatisfying(
                        AppException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.AI_RATE_LIMITED));
    }

    @Test
    void eachKeyHasItsOwnBudget() {
        for (int i = 0; i < 3; i++) {
            call("signup:203.0.113.1", 3);
        }

        call("signup:203.0.113.2", 3);
        call("owner-signup:203.0.113.1", 3);
    }

    @Test
    void theWindowSlides() {
        for (int i = 0; i < 3; i++) {
            call("k", 3);
        }
        now.addAndGet(HOUR.toMillis() + 1);

        call("k", 3);
    }

    @Test
    void aFloodOfNewKeysCannotGrowMemoryPastTheCap() {
        for (int i = 0; i < RequestRateLimiter.MAX_KEYS; i++) {
            call("ip:" + i, 5);
        }

        // Full and nothing expired yet: a new key is refused rather than stored.
        assertThatThrownBy(() -> call("ip:one-too-many", 5)).isInstanceOf(AppException.class);
        assertThat(limiter.trackedKeys()).isEqualTo(RequestRateLimiter.MAX_KEYS);

        // Once the window has passed, the idle keys make room again.
        now.addAndGet(HOUR.toMillis() + 1);
        call("ip:after-the-flood", 5);
        assertThat(limiter.trackedKeys()).isEqualTo(1);
    }

    @Test
    void aKnownKeyStillWorksWhileTheMapIsFull() {
        call("ip:regular", 5);
        for (int i = 0; i < RequestRateLimiter.MAX_KEYS - 1; i++) {
            call("ip:" + i, 5);
        }

        // The flood blocks newcomers, not a client the limiter already knows.
        call("ip:regular", 5);
    }
}
