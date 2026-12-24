package com.vanmo.booking_app_be.ai;

import java.time.Duration;

import org.springframework.stereotype.Component;

import com.vanmo.booking_app_be.exception.ErrorCode;
import com.vanmo.booking_app_be.security.RequestRateLimiter;

/**
 * Sliding-window limit per caller (account, or client address for anonymous calls) so one user can't run up the
 * model bill. A thin wrapper so the AI services keep their one-line {@code check(key, limit, window)}; the window,
 * the bounded memory and the error live in {@link RequestRateLimiter}.
 */
@Component
public class AiRateLimiter {

    private final RequestRateLimiter limiter;

    public AiRateLimiter(RequestRateLimiter limiter) {
        this.limiter = limiter;
    }

    public void check(String key, int limit, Duration window) {
        limiter.check("ai:" + key, limit, window, ErrorCode.AI_RATE_LIMITED);
    }
}
