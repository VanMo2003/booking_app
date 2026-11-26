package com.vanmo.booking_app_be.exception;

import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;

import lombok.Getter;

@Getter
public enum ErrorCode {
    UNCATEGORIZED_EXCEPTION(999, "Đã có lỗi xảy ra. Vui lòng thử lại.", HttpStatus.INTERNAL_SERVER_ERROR),
    UN_AUTHENTICATED(1001, "Phiên đăng nhập đã hết hạn. Vui lòng đăng nhập lại.", HttpStatus.UNAUTHORIZED),
    UN_AUTHORIZED(1002, "Tài khoản không có quyền thực hiện thao tác này.", HttpStatus.FORBIDDEN),
    INTERNAL_ERROR(1003, "Máy chủ gặp sự cố. Vui lòng thử lại sau.", HttpStatus.INTERNAL_SERVER_ERROR),
    INVALID_KEY(1004, "Invalid message key", HttpStatus.BAD_REQUEST),
    INVALID_USERNAME(1005, "Username must be at least {min} character", HttpStatus.BAD_REQUEST),
    INVALID_PASSWORD(1006, "password must be al least {min} characters", HttpStatus.BAD_REQUEST),
    INVALID_DOB(1007, "Your age must be at least {min}", HttpStatus.BAD_REQUEST),
    INCORRECT_ACCOUNT_OR_PASSWORD(1008, "Sai tên đăng nhập hoặc mật khẩu.", HttpStatus.BAD_REQUEST),
    NOT_FOUND(1009, "Không tìm thấy dữ liệu yêu cầu.", HttpStatus.NOT_FOUND),
    BAD_REQUEST(1010, "Yêu cầu không hợp lệ.", HttpStatus.BAD_REQUEST),
    OWNER_NOT_APPROVED(1011, "Tài khoản chủ khách sạn đang chờ quản trị viên duyệt.", HttpStatus.FORBIDDEN),
    ADMIN_READ_ONLY(1012, "Quản trị viên chỉ được xem, không tạo hay sửa dữ liệu này.", HttpStatus.FORBIDDEN),
    REGISTRATION_NOT_PENDING(1013, "Hồ sơ này đã được xử lý trước đó.", HttpStatus.BAD_REQUEST),
    CUSTOMER_PROFILE_REQUIRED(1014, "Hãy tạo hồ sơ khách hàng trước khi nhắn tin.", HttpStatus.BAD_REQUEST),
    AI_UNAVAILABLE(
            1015, "Trợ lý AI đang bận hoặc chưa được bật trên máy chủ. Thử lại sau.", HttpStatus.SERVICE_UNAVAILABLE),
    AI_RATE_LIMITED(1016, "Bạn dùng AI hơi nhiều, thử lại sau vài phút nhé.", HttpStatus.TOO_MANY_REQUESTS),
    // The provider's own answers, after retries and fallback models were tried.
    AI_OVERLOADED(1017, "Máy chủ AI đang quá tải. Thử lại sau ít phút.", HttpStatus.SERVICE_UNAVAILABLE),
    AI_QUOTA_EXCEEDED(1018, "Đã hết lượt AI (theo phút hoặc theo ngày). Thử lại sau.", HttpStatus.TOO_MANY_REQUESTS),
    PAYMENT_METHOD_LOCKED(1019, "Không đổi được phương thức thanh toán nữa.", HttpStatus.BAD_REQUEST),
    // Message is Vietnamese and specific: it is shown to the guest and fed back to the AI receptionist as is.
    TOUR_BOOKING_INVALID(1020, "Đơn tour không hợp lệ.", HttpStatus.BAD_REQUEST),
    LOGIN_RATE_LIMITED(
            1021, "Đăng nhập sai quá nhiều lần. Vui lòng thử lại sau 15 phút.", HttpStatus.TOO_MANY_REQUESTS),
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
