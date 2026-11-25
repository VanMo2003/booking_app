package com.vanmo.booking_app_be.exception;

import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;

import lombok.Getter;

@Getter
public enum ErrorCode {
    UNCATEGORIZED_EXCEPTION(999, "Uncategorized exception", HttpStatus.INTERNAL_SERVER_ERROR),
    UN_AUTHENTICATED(1001, "Unauthenticated", HttpStatus.UNAUTHORIZED),
    UN_AUTHORIZED(1002, "You do not have permission", HttpStatus.FORBIDDEN),
    INTERNAL_ERROR(1003, "Internal server error", HttpStatus.INTERNAL_SERVER_ERROR),
    INVALID_KEY(1004, "Invalid message key", HttpStatus.BAD_REQUEST),
    INVALID_USERNAME(1005, "Username must be at least {min} character", HttpStatus.BAD_REQUEST),
    INVALID_PASSWORD(1006, "password must be al least {min} characters", HttpStatus.BAD_REQUEST),
    INVALID_DOB(1007, "Your age must be at least {min}", HttpStatus.BAD_REQUEST),
    INCORRECT_ACCOUNT_OR_PASSWORD(1008, "Incorrect account or password", HttpStatus.BAD_REQUEST),
    NOT_FOUND(1009, "Resource not found", HttpStatus.NOT_FOUND),
    BAD_REQUEST(1010, "Bad request", HttpStatus.BAD_REQUEST),
    OWNER_NOT_APPROVED(1011, "Hotel owner account is not approved yet", HttpStatus.FORBIDDEN),
    ADMIN_READ_ONLY(1012, "Admin can only view this data", HttpStatus.FORBIDDEN),
    REGISTRATION_NOT_PENDING(1013, "Registration is not waiting for review", HttpStatus.BAD_REQUEST),
    CUSTOMER_PROFILE_REQUIRED(1014, "Create your customer profile before chatting", HttpStatus.BAD_REQUEST),
    AI_UNAVAILABLE(1015, "AI assistant is unavailable right now", HttpStatus.SERVICE_UNAVAILABLE),
    AI_RATE_LIMITED(1016, "Too many AI requests, try again in a few minutes", HttpStatus.TOO_MANY_REQUESTS),
    // The provider's own answers, after retries and fallback models were tried.
    AI_OVERLOADED(1017, "AI model is overloaded, try again shortly", HttpStatus.SERVICE_UNAVAILABLE),
    AI_QUOTA_EXCEEDED(1018, "AI quota exceeded, try again later", HttpStatus.TOO_MANY_REQUESTS),
    PAYMENT_METHOD_LOCKED(1019, "Payment method can no longer be changed", HttpStatus.BAD_REQUEST),
    // Message is Vietnamese and specific: it is shown to the guest and fed back to the AI receptionist as is.
    TOUR_BOOKING_INVALID(1020, "Tour booking is not valid", HttpStatus.BAD_REQUEST),
    LOGIN_RATE_LIMITED(1021, "Too many failed logins, try again in a few minutes", HttpStatus.TOO_MANY_REQUESTS),
    // Vietnamese on purpose: the app shows it as is.
    INVALID_IMAGE(1022, "Chỉ nhận ảnh JPEG, PNG, WEBP hoặc GIF", HttpStatus.BAD_REQUEST),
    TOO_MANY_REQUESTS(1023, "Quá nhiều yêu cầu từ địa chỉ này, thử lại sau ít phút", HttpStatus.TOO_MANY_REQUESTS),
    // Message comes from PasswordPolicy, in Vietnamese, saying which rule failed.
    WEAK_PASSWORD(1024, "Mật khẩu chưa đủ mạnh", HttpStatus.BAD_REQUEST),
    DATA_CONFLICT(1025, "Dữ liệu trùng hoặc đang được dùng ở nơi khác", HttpStatus.CONFLICT),
    ACCOUNT_LOCKED(1026, "Tài khoản đã bị khoá, hãy liên hệ quản trị viên", HttpStatus.FORBIDDEN);

    private int code;
    private String message;
    private HttpStatusCode httpStatusCode;

    ErrorCode(int code, String message, HttpStatusCode httpStatusCode) {
        this.code = code;
        this.message = message;
        this.httpStatusCode = httpStatusCode;
    }
}
