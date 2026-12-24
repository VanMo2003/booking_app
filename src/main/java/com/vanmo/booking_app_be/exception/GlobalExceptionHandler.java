package com.vanmo.booking_app_be.exception;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import com.vanmo.booking_app_be.dto.common.ApiResponse;

import lombok.extern.slf4j.Slf4j;

@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    /**
     * Code of a "field: message" answer. The app reads it to put its own Vietnamese label on the field, so every
     * field-level refusal uses it - request validation, entity validation and the database's column errors.
     */
    static final int FIELD_ERROR = 402;

    @ExceptionHandler(AppException.class)
    public ResponseEntity<ApiResponse<Object>> handleAppException(AppException ex) {
        return ResponseEntity.status(ex.getErrorCode().getHttpStatusCode())
                .body(ApiResponse.fail(userMessage(ex), ex.getErrorCode().getCode()));
    }

    /**
     * The not-found messages are developer notes ("Booking not found id=5"), dozens of them, and the app showed them
     * as they came. A not-found with no Vietnamese in it answers the Vietnamese default; the note stays in the log.
     */
    static String userMessage(AppException ex) {
        String message = ex.getMessage();
        if (ex.getErrorCode() == ErrorCode.NOT_FOUND && (message == null || isAscii(message))) {
            log.debug("Not found: {}", message);
            return ErrorCode.NOT_FOUND.getMessage();
        }
        return message;
    }

    private static boolean isAscii(String text) {
        return text.chars().allMatch(c -> c < 128);
    }

    /**
     * A unique key or foreign key said no - two requests racing for the same review, a row still referenced. That is
     * a 409 for the caller, not a server fault; the constraint text names tables and columns, so it goes to the log.
     */
    @ExceptionHandler(org.springframework.dao.DataIntegrityViolationException.class)
    public ResponseEntity<ApiResponse<Object>> handleDataIntegrity(
            org.springframework.dao.DataIntegrityViolationException ex) {
        String cause = ex.getMostSpecificCause().getMessage();
        log.warn("Data integrity violation: {}", cause);
        // Text longer than its column is the caller's input, not a conflict: "Dữ liệu trùng" sent people looking
        // for a duplicate that did not exist. The column name is the field name the app knows.
        String column = tooLongColumn(cause);
        if (column != null) {
            return ResponseEntity.badRequest().body(ApiResponse.fail(column + ": nội dung quá dài", FIELD_ERROR));
        }
        String missing = camel(CANNOT_BE_NULL, cause);
        if (missing != null) {
            return ResponseEntity.badRequest().body(ApiResponse.fail(missing + ": không được để trống", FIELD_ERROR));
        }
        // Same for a number bigger than its column (a price of 10^15 in a 12-digit column).
        String outOfRange = camel(OUT_OF_RANGE, cause);
        if (outOfRange != null) {
            return ResponseEntity.badRequest().body(ApiResponse.fail(outOfRange + ": giá trị quá lớn", FIELD_ERROR));
        }
        return ResponseEntity.status(ErrorCode.DATA_CONFLICT.getHttpStatusCode())
                .body(ApiResponse.fail(ErrorCode.DATA_CONFLICT.getMessage(), ErrorCode.DATA_CONFLICT.getCode()));
    }

    /**
     * An entity's own Bean Validation (@NotNull, @Length...) failing at save. It used to fall through to the catch-all
     * as a 500, although it is the caller's data that is wrong. Raised directly at flush, or wrapped in a
     * TransactionSystemException when the commit triggers it.
     */
    @ExceptionHandler({
        jakarta.validation.ConstraintViolationException.class,
        org.springframework.transaction.TransactionSystemException.class
    })
    public ResponseEntity<ApiResponse<Object>> handleEntityValidation(Exception ex) {
        jakarta.validation.ConstraintViolationException violation = constraintViolation(ex);
        if (violation == null) {
            return handleOther(ex);
        }
        String msg = violation.getConstraintViolations().stream()
                .findFirst()
                .map(v -> v.getPropertyPath() + ": " + v.getMessage())
                .orElse("Dữ liệu không hợp lệ");
        return ResponseEntity.badRequest().body(ApiResponse.fail(msg, ErrorCode.BAD_REQUEST.getCode()));
    }

    private static final java.util.regex.Pattern TOO_LONG =
            java.util.regex.Pattern.compile("Data too long for column '([A-Za-z0-9_]+)'");

    /** MySQL's "Data too long for column 'x'" -> x in camelCase; null for any other violation. */
    private static final java.util.regex.Pattern CANNOT_BE_NULL =
            java.util.regex.Pattern.compile("Column '([A-Za-z0-9_]+)' cannot be null");

    private static final java.util.regex.Pattern OUT_OF_RANGE =
            java.util.regex.Pattern.compile("Out of range value for column '([A-Za-z0-9_]+)'");

    static String tooLongColumn(String message) {
        return camel(TOO_LONG, message);
    }

    /** The column a MySQL message names, in camelCase; null when the message is something else. */
    static String camel(java.util.regex.Pattern pattern, String message) {
        if (message == null) {
            return null;
        }
        java.util.regex.Matcher m = pattern.matcher(message);
        if (!m.find()) {
            return null;
        }
        StringBuilder out = new StringBuilder();
        boolean upper = false;
        for (char c : m.group(1).toCharArray()) {
            if (c == '_') {
                upper = true;
            } else {
                out.append(upper ? Character.toUpperCase(c) : c);
                upper = false;
            }
        }
        return out.toString();
    }

    static jakarta.validation.ConstraintViolationException constraintViolation(Throwable ex) {
        for (Throwable t = ex; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof jakarta.validation.ConstraintViolationException cve) {
                return cve;
            }
        }
        return null;
    }

    /**
     * A request that left out a required id ("hotelId", "roomTypeId"...) reached findById(null), which Spring Data
     * answers with "The given id must not be null" - wrapped as a data-access error, so it fell to the catch-all 500.
     */
    @ExceptionHandler(org.springframework.dao.InvalidDataAccessApiUsageException.class)
    public ResponseEntity<ApiResponse<Object>> handleMissingId(
            org.springframework.dao.InvalidDataAccessApiUsageException ex) {
        String cause = ex.getMostSpecificCause().getMessage();
        if (cause != null && cause.contains("must not be null")) {
            return ResponseEntity.badRequest()
                    .body(ApiResponse.fail(
                            "Thiếu mã của một mục bắt buộc (cơ sở, phòng, khách...).",
                            ErrorCode.BAD_REQUEST.getCode()));
        }
        return handleOther(ex);
    }

    /** An upload without its "data" or "files" part - the caller's mistake, which fell to the catch-all 500. */
    @ExceptionHandler(org.springframework.web.multipart.support.MissingServletRequestPartException.class)
    public ResponseEntity<ApiResponse<Object>> handleMissingPart(
            org.springframework.web.multipart.support.MissingServletRequestPartException ex) {
        return ResponseEntity.badRequest()
                .body(ApiResponse.fail(
                        ex.getRequestPartName() + ": thiếu phần bắt buộc của yêu cầu",
                        ErrorCode.BAD_REQUEST.getCode()));
    }

    /** A plain JSON body sent to an upload endpoint ("Current request is not a multipart request"). */
    @ExceptionHandler(org.springframework.web.multipart.MultipartException.class)
    public ResponseEntity<ApiResponse<Object>> handleNotMultipart(
            org.springframework.web.multipart.MultipartException ex) {
        // Too-large uploads have their own, more specific handler (413), which Spring picks first.
        return ResponseEntity.badRequest()
                .body(ApiResponse.fail(
                        "Yêu cầu này cần gửi kèm tệp (multipart/form-data)", ErrorCode.BAD_REQUEST.getCode()));
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ApiResponse<Object>> handleAccessDenied(AccessDeniedException ex) {
        return ResponseEntity.status(ErrorCode.UN_AUTHORIZED.getHttpStatusCode())
                .body(ApiResponse.fail(ErrorCode.UN_AUTHORIZED.getMessage(), ErrorCode.UN_AUTHORIZED.getCode()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResponse<Object>> handleValidate(MethodArgumentNotValidException ex) {
        String msg = ex.getBindingResult().getFieldErrors().stream()
                .findFirst()
                .map(err -> err.getField() + ": " + err.getDefaultMessage())
                .orElse("Dữ liệu không hợp lệ");
        return ResponseEntity.badRequest().body(ApiResponse.fail(msg, FIELD_ERROR));
    }

    /** A query or path parameter of the wrong type, e.g. an unknown enum value: the caller's mistake, not a 500. */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiResponse<Object>> handleTypeMismatch(MethodArgumentTypeMismatchException ex) {
        return ResponseEntity.badRequest()
                .body(ApiResponse.fail(
                        ex.getName() + ": giá trị không hợp lệ '" + ex.getValue() + "'",
                        ErrorCode.BAD_REQUEST.getCode()));
    }

    /** A required query parameter left out (e.g. a report without `from`): the caller's mistake, not a 500. */
    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ApiResponse<Object>> handleMissingParameter(MissingServletRequestParameterException ex) {
        return ResponseEntity.badRequest()
                .body(ApiResponse.fail(
                        ex.getParameterName() + ": thiếu tham số bắt buộc", ErrorCode.BAD_REQUEST.getCode()));
    }

    /** A body that is not readable JSON at all (truncated, wrong type in a field) - also a 400. */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiResponse<Object>> handleUnreadableBody(HttpMessageNotReadableException ex) {
        // A value of the wrong type ("category": "XYZ", "price": "abc") names its field, so the app can say which
        // one; only a body that is not JSON at all keeps the general message.
        String field = badField(ex.getCause());
        if (field != null) {
            return ResponseEntity.badRequest().body(ApiResponse.fail(field + ": giá trị không hợp lệ", FIELD_ERROR));
        }
        return ResponseEntity.badRequest()
                .body(ApiResponse.fail("Nội dung gửi lên không đọc được", ErrorCode.BAD_REQUEST.getCode()));
    }

    static String badField(Throwable cause) {
        if (cause instanceof com.fasterxml.jackson.databind.exc.MismatchedInputException mismatch
                && !mismatch.getPath().isEmpty()) {
            com.fasterxml.jackson.databind.JsonMappingException.Reference last =
                    mismatch.getPath().get(mismatch.getPath().size() - 1);
            return last.getFieldName();
        }
        return null;
    }

    /**
     * Thrown on purpose by the services with a message written for the user ("Room 5 is already booked…", "Booking
     * already paid") - a mistake in the request, so 400 with the message as is. They used to reach the catch-all
     * below and come back as HTTP 500 with code 403. The app translates them by content, not by status.
     */
    @ExceptionHandler({IllegalArgumentException.class, IllegalStateException.class})
    public ResponseEntity<ApiResponse<Object>> handleRejectedRequest(RuntimeException ex) {
        return ResponseEntity.badRequest()
                .body(ApiResponse.fail(rejection(ex.getMessage()), ErrorCode.BAD_REQUEST.getCode()));
    }

    /**
     * Enum.valueOf on a value the caller sent ("role": "BOSS", ?bookingStatus=XYZ) says "No enum constant
     * com.vanmo...Role.BOSS" - the class path, in English. The caller gets the value back in Vietnamese instead.
     */
    static String rejection(String message) {
        if (message != null && message.startsWith("No enum constant ")) {
            String constant = message.substring(message.lastIndexOf('.') + 1);
            return "Giá trị không hợp lệ: " + constant;
        }
        // Every message this project writes for the user is Vietnamese; one with no Vietnamese in it comes from a
        // library ("Failed to convert...", "Could not ...") and may describe internals. Logged, not returned.
        if (message == null || message.chars().allMatch(c -> c < 128)) {
            log.warn("Rejected request with a library message: {}", message);
            return ErrorCode.BAD_REQUEST.getMessage();
        }
        return message;
    }

    /**
     * A path nobody mapped. Since Spring Boot 3.2 it arrives here as an exception, and the catch-all turned every
     * scanner probe for /wp-admin or /.env into a 500 with a full stack trace in the log.
     */
    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ApiResponse<Object>> handleNoResource(NoResourceFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ApiResponse.fail("Không tìm thấy", ErrorCode.NOT_FOUND.getCode()));
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiResponse<Object>> handleMethod(HttpRequestMethodNotSupportedException ex) {
        return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED)
                .body(ApiResponse.fail(
                        "Phương thức " + ex.getMethod() + " không được hỗ trợ ở đường dẫn này",
                        ErrorCode.BAD_REQUEST.getCode()));
    }

    /** A client that will not take JSON (Accept: text/html only) - nothing wrong with the server. */
    @ExceptionHandler(org.springframework.web.HttpMediaTypeNotAcceptableException.class)
    public ResponseEntity<Void> handleNotAcceptable(org.springframework.web.HttpMediaTypeNotAcceptableException ex) {
        // No body: the client has just said it cannot read the JSON one.
        return ResponseEntity.status(HttpStatus.NOT_ACCEPTABLE).build();
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<ApiResponse<Object>> handleMediaType(HttpMediaTypeNotSupportedException ex) {
        return ResponseEntity.status(HttpStatus.UNSUPPORTED_MEDIA_TYPE)
                .body(ApiResponse.fail("Kiểu nội dung gửi lên không được hỗ trợ", ErrorCode.BAD_REQUEST.getCode()));
    }

    /**
     * Anything nobody planned for. The details stay in the server log under a short reference the user can quote;
     * the answer used to carry ex.getMessage() itself - SQL with table and column names, file paths on the server,
     * Hibernate internals - to whoever sent the request.
     */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Object>> handleOther(Exception ex) {
        String ref = UUID.randomUUID().toString().substring(0, 8);
        log.error("Unexpected error ref={}", ref, ex);
        return ResponseEntity.internalServerError()
                .body(ApiResponse.fail(
                        "Lỗi không mong muốn ở máy chủ (mã tra cứu: " + ref + ")",
                        ErrorCode.UNCATEGORIZED_EXCEPTION.getCode()));
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ApiResponse<Void>> handleMaxSizeException(MaxUploadSizeExceededException ex) {
        ApiResponse<Void> res = ApiResponse.fail("File quá lớn. Vui lòng upload file nhỏ hơn.", 413);
        return ResponseEntity.status(413).body(res);
    }
}
