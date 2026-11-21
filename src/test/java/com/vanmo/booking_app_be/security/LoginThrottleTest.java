package com.vanmo.booking_app_be.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import com.vanmo.booking_app_be.exception.AppException;
import com.vanmo.booking_app_be.exception.ErrorCode;

/**
 * POST /auth/login used to accept unlimited guesses. Once the API went on the Internet that meant a bot could try
 * every password in a list against admin123 for as long as it liked.
 */
class LoginThrottleTest {

    private final AtomicLong now = new AtomicLong(1_000_000L);
    private final LoginThrottle throttle = new LoginThrottle(now::get);

    private static final Supplier<String> WRONG = () -> {
        throw new AppException(ErrorCode.INCORRECT_ACCOUNT_OR_PASSWORD);
    };
    private static final Supplier<String> RIGHT = () -> "token";

    private void fail(String ip, String user) {
        assertThatThrownBy(() -> throttle.attempt(ip, user, WRONG))
                .isInstanceOfSatisfying(AppException.class, e -> assertThat(e.getErrorCode())
                        .isEqualTo(ErrorCode.INCORRECT_ACCOUNT_OR_PASSWORD));
    }

    private void assertLocked(String ip, String user) {
        // Locked means the login is not even tried: the right password is refused too.
        assertThatThrownBy(() -> throttle.attempt(ip, user, RIGHT))
                .isInstanceOfSatisfying(
                        AppException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.LOGIN_RATE_LIMITED));
    }

    @Test
    void oneAccountIsLockedAfterFiveWrongPasswordsEvenFromManyAddresses() {
        for (int i = 0; i < LoginThrottle.MAX_FAILURES_PER_USERNAME; i++) {
            fail("203.0.113." + i, "admin123");
        }

        assertLocked("198.51.100.7", "admin123");
    }

    @Test
    void oneAddressIsLockedAfterTwentyFailuresAcrossManyUsernames() {
        for (int i = 0; i < LoginThrottle.MAX_FAILURES_PER_IP; i++) {
            fail("203.0.113.9", "user" + i);
        }

        assertLocked("203.0.113.9", "someone-new");
        // Another address is unaffected.
        assertThat(throttle.attempt("198.51.100.7", "someone-new", RIGHT)).isEqualTo("token");
    }

    @Test
    void theLockLiftsWhenTheWindowHasPassed() {
        for (int i = 0; i < LoginThrottle.MAX_FAILURES_PER_USERNAME; i++) {
            fail("203.0.113.1", "manage11");
        }
        assertLocked("203.0.113.1", "manage11");

        now.addAndGet(LoginThrottle.WINDOW.toMillis() + 1);

        assertThat(throttle.attempt("203.0.113.1", "manage11", RIGHT)).isEqualTo("token");
    }

    @Test
    void aSuccessfulLoginForgivesEarlierTypos() {
        for (int i = 0; i < LoginThrottle.MAX_FAILURES_PER_USERNAME - 1; i++) {
            fail("203.0.113.1", "hotel1");
        }
        throttle.attempt("203.0.113.1", "hotel1", RIGHT);

        // Without the reset, this one failure would lock the account.
        fail("203.0.113.1", "hotel1");
        assertThat(throttle.attempt("203.0.113.1", "hotel1", RIGHT)).isEqualTo("token");
    }

    @Test
    void caseAndSpacesDoNotMakeANewAccountToGuessAt() {
        for (String variant : new String[] {"admin123", "ADMIN123", " Admin123", "admin123 ", "AdMiN123"}) {
            fail("203.0.113.1", variant);
        }

        assertLocked("203.0.113.2", "admin123");
    }

    @Test
    void anErrorThatIsNotAGuessIsNotCounted() {
        Supplier<String> locked = () -> {
            throw new AppException(ErrorCode.UN_AUTHORIZED);
        };
        for (int i = 0; i < 10; i++) {
            assertThatThrownBy(() -> throttle.attempt("203.0.113.1", "staff1", locked))
                    .isInstanceOf(AppException.class);
        }

        assertThat(throttle.attempt("203.0.113.1", "staff1", RIGHT)).isEqualTo("token");
    }

    @Test
    void randomUsernamesCannotGrowMemoryWithoutBound() {
        // Every failure from a fresh address and a fresh username adds two keys. Once the window has passed,
        // expired keys are dropped when the map reaches its cap.
        for (int i = 0; i < LoginThrottle.MAX_KEYS / 2; i++) {
            fail("10.0." + (i / 250) + "." + (i % 250), "guess-" + i);
        }
        now.addAndGet(LoginThrottle.WINDOW.toMillis() + 1);
        fail("10.9.9.9", "one-more");

        assertThat(throttle.trackedKeys()).isLessThanOrEqualTo(4);
    }
}
