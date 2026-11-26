package com.vanmo.booking_app_be.dto.request;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;

import org.junit.jupiter.api.Test;

/** The validator's own messages ("must not be blank") reached the app in English; the project bundle overrides them. */
class VietnameseValidationMessagesTest {

    private final Validator validator =
            Validation.buildDefaultValidatorFactory().getValidator();

    private String message(Object request, String field) {
        return validator.validate(request).stream()
                .filter(v -> v.getPropertyPath().toString().equals(field))
                .map(ConstraintViolation::getMessage)
                .findFirst()
                .orElse(null);
    }

    @Test
    void theDefaultMessagesAreVietnamese() {
        HotelUpdateRequest hotel = new HotelUpdateRequest();
        assertThat(message(hotel, "name")).isEqualTo("không được để trống");

        RoomUpdateRequest room = new RoomUpdateRequest();
        room.setCapacity(0);
        assertThat(message(room, "capacity")).isEqualTo("phải lớn hơn 0");
    }

    @Test
    void aMessageWrittenOnTheFieldStillWins() {
        CustomerUpdateRequest customer = new CustomerUpdateRequest();
        customer.setPhoneNumber("abc");
        assertThat(message(customer, "phoneNumber")).isEqualTo("phải có dạng 0xxxxxxxxx");
    }
}
