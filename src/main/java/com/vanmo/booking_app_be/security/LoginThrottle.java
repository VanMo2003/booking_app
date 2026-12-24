package com.vanmo.booking_app_be.security;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.vanmo.booking_app_be.exception.AppException;
import com.vanmo.booking_app_be.exception.ErrorCode;

/**
 * Caps failed logins, so a password cannot be guessed by trying every candidate against {@code POST /auth/login}.
 * Before this the endpoint accepted unlimited attempts - harmless on a laptop, not once the API is on the Internet.
 *
 * <p>Two counters, both counting only failures:
 *
 * <ul>
 *   <li><b>per username</b> - {@link #MAX_FAILURES_PER_USERNAME} in {@link #WINDOW}: one account cannot be guessed at,
 *       however many addresses the guesses come from;
 *   <li><b>per client address</b> - {@link #MAX_FAILURES_PER_IP} in the same window: one address cannot walk through
 *       many usernames.
 * </ul>
 *
 * A successful login clears its username's counter, so a user who mistyped a few times is not punished afterwards.
 * The cost of the per-username counter is that someone can lock a known username out for the window by failing on
 * purpose - the usual trade, and a temporary one.
 *
 * <p>In memory and single instance, like {@code AiRateLimiter} and the chat socket registry. The client address is
 * the real one only because {@code server.forward-headers-strategy: native} resolves it through ngrok and the
 * ingress; without that every caller would share the proxy's address and one counter.
 */
@Component
public class LoginThrottle {

    static final int MAX_FAILURES_PER_USERNAME = 5;
    static final int MAX_FAILURES_PER_IP = 20;
    static final Duration WINDOW = Duration.ofMinutes(15);

    /** Keys are chosen by the caller (any username, any address), so the maps must not grow without bound. */
    static final int MAX_KEYS = 10_000;

    private final Map<String, Deque<Long>> failures = new ConcurrentHashMap<>();
    private final LongSupplier clock;

    @Autowired
    public LoginThrottle() {
        this(System::currentTimeMillis);
    }

    LoginThrottle(LongSupplier clock) {
        this.clock = clock;
    }

    /**
     * Runs {@code login} unless either counter is already full. A wrong username or password is counted against
     * both; any other failure (a locked account, a bad request) is not, since it is not a guess.
     */
    public <T> T attempt(String clientIp, String username, Supplier<T> login) {
        String userKey = userKey(username);
        String ipKey = "ip:" + (clientIp == null ? "unknown" : clientIp);
        long now = clock.getAsLong();
        if (count(userKey, now) >= MAX_FAILURES_PER_USERNAME || count(ipKey, now) >= MAX_FAILURES_PER_IP) {
            throw new AppException(ErrorCode.LOGIN_RATE_LIMITED);
        }
        try {
            T result = login.get();
            failures.remove(userKey);
            return result;
        } catch (AppException e) {
            if (e.getErrorCode() == ErrorCode.INCORRECT_ACCOUNT_OR_PASSWORD) {
                record(userKey, now);
                record(ipKey, now);
            }
            throw e;
        }
    }

    /** Case and surrounding spaces do not make a different account to guess at. */
    static String userKey(String username) {
        return "user:" + (username == null ? "" : username.strip().toLowerCase(Locale.ROOT));
    }

    private int count(String key, long now) {
        Deque<Long> times = failures.get(key);
        if (times == null) {
            return 0;
        }
        synchronized (times) {
            prune(times, now);
            return times.size();
        }
    }

    private void record(String key, long now) {
        if (failures.size() >= MAX_KEYS) {
            evictExpired(now);
        }
        Deque<Long> times = failures.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (times) {
            prune(times, now);
            times.addLast(now);
        }
    }

    private void prune(Deque<Long> times, long now) {
        long oldest = now - WINDOW.toMillis();
        while (!times.isEmpty() && times.peekFirst() < oldest) {
            times.pollFirst();
        }
    }

    private void evictExpired(long now) {
        failures.entrySet().removeIf(entry -> {
            Deque<Long> times = entry.getValue();
            synchronized (times) {
                prune(times, now);
                return times.isEmpty();
            }
        });
    }

    int trackedKeys() {
        return failures.size();
    }
}
