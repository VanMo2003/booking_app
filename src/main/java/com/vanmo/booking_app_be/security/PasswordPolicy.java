package com.vanmo.booking_app_be.security;

import java.util.List;
import java.util.Locale;

import com.vanmo.booking_app_be.exception.AppException;
import com.vanmo.booking_app_be.exception.ErrorCode;

/**
 * The one rule every password goes through when it is set - customer sign-up, owner registration, a new staff
 * login and a password change all reach {@code AccountServiceImpl.createAccount} or {@code update}.
 *
 * <p>Before it the only check was the owner form's six characters. When the API went on the Internet, 9 of the 14
 * accounts in the cluster opened with a password from the repository or one of the first a guesser tries. The rule is
 * deliberately short - length, not the username, not on the list - because that is what those 9 failed; composition
 * rules ("one symbol, one digit") mostly produce {@code Password1!}.
 */
public final class PasswordPolicy {

    public static final int MIN_LENGTH = 8;

    /** The passwords a guesser tries first - the old seeded admin one included. Compared case-insensitively. */
    public static final List<String> COMMON = List.of(
            "admin123",
            "admin",
            "123456",
            "12345678",
            "123456789",
            "1234567890",
            "password",
            "password1",
            "qwerty123",
            "11111111",
            "00000000",
            "abc12345",
            "iloveyou");

    private PasswordPolicy() {}

    /** bcrypt hashes at most this many bytes of a password. */
    public static final int MAX_BYTES = 72;

    /** Null when the password may be used; otherwise the reason, written for the user. */
    public static String problem(String username, String password) {
        if (password == null || password.length() < MIN_LENGTH) {
            return "Mật khẩu cần ít nhất " + MIN_LENGTH + " ký tự.";
        }
        // bcrypt reads only the first 72 bytes, and Spring Security refuses anything longer with an English error
        // (a 400 the app could not explain). Vietnamese letters take 2-3 bytes each, hence bytes, not characters.
        if (password.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > MAX_BYTES) {
            return "Mật khẩu quá dài (tối đa " + MAX_BYTES + " byte - khoảng 72 chữ không dấu).";
        }
        String lower = password.toLowerCase(Locale.ROOT);
        if (username != null && lower.equals(username.strip().toLowerCase(Locale.ROOT))) {
            return "Mật khẩu không được trùng tên đăng nhập.";
        }
        if (COMMON.contains(lower)) {
            return "Mật khẩu này quá phổ biến, dễ bị đoán. Hãy chọn mật khẩu khác.";
        }
        return null;
    }

    public static void require(String username, String password) {
        String problem = problem(username, password);
        if (problem != null) {
            throw new AppException(ErrorCode.WEAK_PASSWORD, problem);
        }
    }
}
