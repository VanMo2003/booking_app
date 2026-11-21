package com.vanmo.booking_app_be.security;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.vanmo.booking_app_be.exception.AppException;
import com.vanmo.booking_app_be.exception.ErrorCode;

/**
 * Sliding-window limit per key ("ip:203.0.113.5", "user:hotel1"…), shared by the AI calls and the anonymous sign-up
 * endpoints. In memory and single instance, like the chat socket registry.
 *
 * <p>The keys are chosen by callers - every new address is a new key, and IPv6 hands one attacker millions of them -
 * so the map is bounded: past {@link #MAX_KEYS} the expired keys are dropped, and if it is still full a new key is
 * refused rather than let memory grow. Refusing is the safe side: it only happens while something is flooding.
 */
@Component
public class RequestRateLimiter {

    static final int MAX_KEYS = 20_000;

    private final Map<String, Deque<Long>> calls = new ConcurrentHashMap<>();
    private final LongSupplier clock;

    @Autowired
    public RequestRateLimiter() {
        this(System::currentTimeMillis);
    }

    RequestRateLimiter(LongSupplier clock) {
        this.clock = clock;
    }

    /** Counts this call for {@code key}; throws {@code onLimit} when the key already made {@code limit} calls. */
    public void check(String key, int limit, Duration window, ErrorCode onLimit) {
        long now = clock.getAsLong();
        Deque<Long> times = calls.get(key);
        if (times == null) {
            if (calls.size() >= MAX_KEYS) {
                evictIdle(now, window);
                if (calls.size() >= MAX_KEYS) {
                    throw new AppException(onLimit);
                }
            }
            times = calls.computeIfAbsent(key, k -> new ArrayDeque<>());
        }
        synchronized (times) {
            prune(times, now, window);
            if (times.size() >= limit) {
                throw new AppException(onLimit);
            }
            times.addLast(now);
        }
    }

    private static void prune(Deque<Long> times, long now, Duration window) {
        long oldest = now - window.toMillis();
        while (!times.isEmpty() && times.peekFirst() < oldest) {
            times.pollFirst();
        }
    }

    /**
     * Drops keys with nothing left in the window. The window passed is the caller's; keys from a longer window may
     * be dropped early, which only ever forgives a few calls - never blocks anyone.
     */
    private void evictIdle(long now, Duration window) {
        calls.entrySet().removeIf(entry -> {
            Deque<Long> times = entry.getValue();
            synchronized (times) {
                prune(times, now, window);
                return times.isEmpty();
            }
        });
    }

    int trackedKeys() {
        return calls.size();
    }
}
