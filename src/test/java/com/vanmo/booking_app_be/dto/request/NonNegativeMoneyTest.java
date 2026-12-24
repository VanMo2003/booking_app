package com.vanmo.booking_app_be.dto.request;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;

import jakarta.validation.Validation;
import jakarta.validation.Validator;

import org.junit.jupiter.api.Test;

/**
 * A negative room price or service price made negative booking totals, and the revenue reports summed them; a
 * zero or negative quantity did the same to a service line.
 */
class NonNegativeMoneyTest {

    private final Validator validator =
            Validation.buildDefaultValidatorFactory().getValidator();

    private boolean rejects(Object request, String field) {
        return validator.validate(request).stream()
                .anyMatch(v -> v.getPropertyPath().toString().equals(field));
    }

    @Test
    void aRoomCannotCostLessThanNothing() {
        RoomUpdateRequest room = new RoomUpdateRequest();
        room.setPrice(new BigDecimal("-1"));
        room.setCapacity(0);
        assertThat(rejects(room, "price")).isTrue();
        assertThat(rejects(room, "capacity")).isTrue();

        room.setPrice(BigDecimal.ZERO);
        room.setCapacity(2);
        assertThat(rejects(room, "price")).isFalse();
        assertThat(rejects(room, "capacity")).isFalse();
    }

    @Test
    void norAServiceOrItsLine() {
        ServiceCreateRequest service = new ServiceCreateRequest();
        service.setUnitPrice(new BigDecimal("-50000"));
        assertThat(rejects(service, "unitPrice")).isTrue();

        BookingServiceUpdateRequest line = new BookingServiceUpdateRequest();
        line.setQuantity(0L);
        line.setTotal(new BigDecimal("-1"));
        assertThat(rejects(line, "quantity")).isTrue();
        assertThat(rejects(line, "total")).isTrue();
    }
}
