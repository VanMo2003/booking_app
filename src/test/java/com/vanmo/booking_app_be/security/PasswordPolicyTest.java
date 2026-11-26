package com.vanmo.booking_app_be.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

import com.vanmo.booking_app_be.exception.AppException;
import com.vanmo.booking_app_be.exception.ErrorCode;

/** 9 of the 14 accounts in the cluster used a password from the repository or the top of a guessing list. */
class PasswordPolicyTest {

    @Test
    void tooShortIsRefused() {
        assertThat(PasswordPolicy.problem("hotel1", "Ab3$xyz")).contains("ít nhất 8");
        assertThat(PasswordPolicy.problem("hotel1", null)).contains("ít nhất 8");
    }

    @Test
    void theUsernameItselfIsRefusedWhateverTheCase() {
        assertThat(PasswordPolicy.problem("manage11x", "MANAGE11X")).contains("trùng tên đăng nhập");
        assertThat(PasswordPolicy.problem(" Manage11x ", "manage11x")).contains("trùng tên đăng nhập");
    }

    @Test
    void theFirstPasswordsAGuesserTriesAreRefused() {
        for (String common : PasswordPolicy.COMMON) {
            if (common.length() >= PasswordPolicy.MIN_LENGTH) {
                assertThat(PasswordPolicy.problem("someone", common)).as(common).contains("phổ biến");
                assertThat(PasswordPolicy.problem("someone", common.toUpperCase()))
                        .as(common)
                        .contains("phổ biến");
            }
        }
    }

    @Test
    void anOrdinaryLongPasswordIsAccepted() {
        assertThat(PasswordPolicy.problem("hotel1", "Bk-Postman-2026!")).isNull();
        assertThat(PasswordPolicy.problem("hotel1", "mùa thu hà nội")).isNull();
    }

    @Test
    void requireThrowsWeakPasswordWithTheReason() {
        assertThatThrownBy(() -> PasswordPolicy.require("hotel1", "123456"))
                .isInstanceOfSatisfying(AppException.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo(ErrorCode.WEAK_PASSWORD);
                    assertThat(e.getMessage()).contains("ít nhất 8");
                });
    }

    @org.junit.jupiter.api.Test
    void aPasswordBcryptCannotHashWhollyIsRefused() {
        org.assertj.core.api.Assertions.assertThat(PasswordPolicy.problem("guest_one", "a".repeat(72)))
                .isNull();
        org.assertj.core.api.Assertions.assertThat(PasswordPolicy.problem("guest_one", "a".repeat(73)))
                .contains("quá dài");
        // 25 letters of 3 bytes each: 75 bytes although only 25 characters.
        org.assertj.core.api.Assertions.assertThat(PasswordPolicy.problem("guest_one", "ữ".repeat(25)))
                .contains("quá dài");
    }
}
