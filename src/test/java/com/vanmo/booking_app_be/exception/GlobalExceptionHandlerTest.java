package com.vanmo.booking_app_be.exception;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import com.vanmo.booking_app_be.dto.common.ApiResponse;

/**
 * The catch-all used to answer {@code "Unexpected error: " + ex.getMessage()} with HTTP 500 and code 403: SQL,
 * server paths and Hibernate internals went to whoever sent the request, and the services' own "this booking is
 * already paid" messages came back as server errors.
 */
class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    void anUnexpectedErrorShowsAReferenceAndNothingOfTheCause() {
        RuntimeException leaky = new RuntimeException(
                "could not execute statement [Duplicate entry 'x' for key 'accounts.UK_username'] /app/uploads/hotels");

        ResponseEntity<ApiResponse<Object>> response = handler.handleOther(leaky);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(response.getBody().getMessage())
                .doesNotContain("Duplicate", "accounts", "UK_username", "/app/", "statement")
                .matches("Lỗi không mong muốn ở máy chủ \\(mã tra cứu: [0-9a-f]{8}\\)");
        // Was 403, which the app read as "you have no permission".
        assertThat(response.getBody().getCode()).isEqualTo(ErrorCode.UNCATEGORIZED_EXCEPTION.getCode());
    }

    @Test
    void everyUnexpectedErrorGetsItsOwnReference() {
        String first = handler.handleOther(new RuntimeException("a")).getBody().getMessage();
        String second = handler.handleOther(new RuntimeException("a")).getBody().getMessage();

        assertThat(first).isNotEqualTo(second);
    }

    @Test
    void aRefusalWrittenForTheUserIsA400WithItsOwnWords() {
        ResponseEntity<ApiResponse<Object>> paid =
                handler.handleRejectedRequest(new IllegalStateException("Đơn đã được thanh toán."));
        ResponseEntity<ApiResponse<Object>> dates =
                handler.handleRejectedRequest(new IllegalArgumentException("Ngày trả phòng phải sau ngày nhận phòng."));

        assertThat(paid.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        // No "Unexpected error: " prefix any more - the app no longer has to strip it.
        assertThat(paid.getBody().getMessage()).isEqualTo("Đơn đã được thanh toán.");
        assertThat(dates.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(dates.getBody().getMessage()).isEqualTo("Ngày trả phòng phải sau ngày nhận phòng.");
    }

    @Test
    void aLibrarysOwnMessageIsNotHandedToTheUser() {
        ResponseEntity<ApiResponse<Object>> response = handler.handleRejectedRequest(
                new IllegalStateException("Failed to convert value of type 'java.lang.String' to required type"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody().getMessage())
                .isEqualTo("Yêu cầu không hợp lệ.")
                .doesNotContain("java.lang");
    }

    @Test
    void anUnknownPathIsA404NotAServerError() {
        ResponseEntity<ApiResponse<Object>> response =
                handler.handleNoResource(new NoResourceFoundException(HttpMethod.GET, "uploads/wp-login.php"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getBody().getMessage()).doesNotContain("wp-login");
    }

    @Test
    void aConstraintViolationIsAConflictThatNamesNoTable() {
        ResponseEntity<ApiResponse<Object>> response =
                handler.handleDataIntegrity(new org.springframework.dao.DataIntegrityViolationException(
                        "could not execute statement",
                        new RuntimeException("Duplicate entry '9-5' for key 'feedbacks.UKbooking_customer'")));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(response.getBody().getCode()).isEqualTo(1025);
        assertThat(response.getBody().getMessage()).doesNotContain("Duplicate", "feedbacks", "UK");
    }

    @Test
    void anEntityFailingItsOwnValidationAtSaveIsA400() {
        jakarta.validation.Validator validator =
                jakarta.validation.Validation.buildDefaultValidatorFactory().getValidator();
        com.vanmo.booking_app_be.entity.Booking invalid = new com.vanmo.booking_app_be.entity.Booking();
        var violations = validator.validate(invalid);
        org.springframework.transaction.TransactionSystemException wrapped =
                new org.springframework.transaction.TransactionSystemException(
                        "Could not commit", new jakarta.validation.ConstraintViolationException(violations));

        ResponseEntity<ApiResponse<Object>> response = handler.handleEntityValidation(wrapped);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody().getMessage()).contains(":");
    }

    @Test
    void aTransactionFailureWithoutAViolationIsStillA500() {
        ResponseEntity<ApiResponse<Object>> response = handler.handleEntityValidation(
                new org.springframework.transaction.TransactionSystemException("disk full"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
    }

    @Test
    void textTooLongForItsColumnIsA400NamingTheField() {
        ResponseEntity<ApiResponse<Object>> response =
                handler.handleDataIntegrity(new org.springframework.dao.DataIntegrityViolationException(
                        "could not execute statement",
                        new RuntimeException("Data truncation: Data too long for column 'full_name' at row 1")));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody().getMessage()).isEqualTo("fullName: nội dung quá dài");
        assertThat(GlobalExceptionHandler.tooLongColumn("Duplicate entry 'x' for key 'y'"))
                .isNull();
    }

    @Test
    void aDevelopersNotFoundNoteIsNotShownToTheUser() {
        ResponseEntity<ApiResponse<Object>> response =
                handler.handleAppException(new ResourceNotFoundException("Booking not found id=5"));
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getBody().getMessage()).isEqualTo("Không tìm thấy dữ liệu yêu cầu.");

        // A message written for the user stays as it is.
        assertThat(handler.handleAppException(new ResourceNotFoundException("Không có mã ABC."))
                        .getBody()
                        .getMessage())
                .isEqualTo("Không có mã ABC.");
    }

    @Test
    void aNumberTooBigForItsColumnIsA400() {
        ResponseEntity<ApiResponse<Object>> response =
                handler.handleDataIntegrity(new org.springframework.dao.DataIntegrityViolationException(
                        "could not execute statement",
                        new RuntimeException("Data truncation: Out of range value for column 'unit_price' at row 1")));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody().getMessage()).isEqualTo("unitPrice: giá trị quá lớn");
    }

    @Test
    void aMissingRequiredColumnIsA400() {
        ResponseEntity<ApiResponse<Object>> response =
                handler.handleDataIntegrity(new org.springframework.dao.DataIntegrityViolationException(
                        "could not execute statement", new RuntimeException("Column 'room_type_id' cannot be null")));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody().getMessage()).isEqualTo("roomTypeId: không được để trống");
    }

    @Test
    void aForeignKeyRefusalStaysAConflict() {
        ResponseEntity<ApiResponse<Object>> response =
                handler.handleDataIntegrity(new org.springframework.dao.DataIntegrityViolationException(
                        "could not execute statement",
                        new RuntimeException("Cannot delete or update a parent row: a foreign key constraint fails")));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void aRequestWithoutARequiredIdIsA400() {
        ResponseEntity<ApiResponse<Object>> response =
                handler.handleMissingId(new org.springframework.dao.InvalidDataAccessApiUsageException(
                        "The given id must not be null",
                        new IllegalArgumentException("The given id must not be null")));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody().getMessage()).startsWith("Thiếu mã");
    }

    @Test
    void anUploadWithoutItsPartsIsA400() {
        assertThat(handler.handleMissingPart(
                                new org.springframework.web.multipart.support.MissingServletRequestPartException(
                                        "data"))
                        .getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(handler.handleNotMultipart(new org.springframework.web.multipart.MultipartException(
                                "Current request is not a multipart request"))
                        .getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void aClientThatWillNotTakeJsonGets406() {
        assertThat(handler.handleNotAcceptable(new org.springframework.web.HttpMediaTypeNotAcceptableException("x"))
                        .getStatusCode())
                .isEqualTo(HttpStatus.NOT_ACCEPTABLE);
    }

    @Test
    void aValueOfTheWrongTypeNamesItsField() throws Exception {
        com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        Exception cause = null;
        try {
            mapper.readValue(
                    "{\"name\":\"Pho\",\"category\":\"XYZ\"}",
                    com.vanmo.booking_app_be.dto.request.DishUpdateRequest.class);
        } catch (Exception e) {
            cause = e;
        }
        org.springframework.http.converter.HttpMessageNotReadableException ex =
                new org.springframework.http.converter.HttpMessageNotReadableException(
                        "JSON parse error", cause, new org.springframework.mock.http.MockHttpInputMessage(new byte[0]));

        ResponseEntity<ApiResponse<Object>> response = handler.handleUnreadableBody(ex);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody().getMessage()).isEqualTo("category: giá trị không hợp lệ");
        assertThat(response.getBody().getCode()).isEqualTo(402);
    }

    @Test
    void anUnknownEnumValueIsNamedWithoutTheClassPath() {
        IllegalArgumentException ex;
        try {
            com.vanmo.booking_app_be.entity.enums.Role.valueOf("BOSS");
            throw new AssertionError();
        } catch (IllegalArgumentException e) {
            ex = e;
        }

        String message = handler.handleRejectedRequest(ex).getBody().getMessage();

        assertThat(message).isEqualTo("Giá trị không hợp lệ: BOSS").doesNotContain("com.vanmo");
    }
}
