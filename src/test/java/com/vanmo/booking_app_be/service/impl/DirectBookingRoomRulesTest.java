package com.vanmo.booking_app_be.service.impl;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

import com.vanmo.booking_app_be.entity.enums.BookingStatus;
import com.vanmo.booking_app_be.entity.enums.RoomStatus;

/** POST /bookingRooms skipped every rule of POST /bookings and could double-book a room. */
class DirectBookingRoomRulesTest {

    @Test
    void aRoomHeldByAnotherBookingIsRefused() {
        assertThatThrownBy(
                        () -> BookingRoomServiceImpl.checkRoomFits(BookingStatus.PENDING, RoomStatus.AVAILABLE, true))
                .hasMessageContaining("đã có người đặt");
    }

    @Test
    void aRoomUnderMaintenanceIsRefused() {
        assertThatThrownBy(() ->
                        BookingRoomServiceImpl.checkRoomFits(BookingStatus.CONFIRMED, RoomStatus.MAINTENANCE, false))
                .hasMessageContaining("bảo trì");
    }

    @Test
    void aClosedBookingTakesNoRoom() {
        assertThatThrownBy(
                        () -> BookingRoomServiceImpl.checkRoomFits(BookingStatus.CANCELED, RoomStatus.AVAILABLE, false))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() ->
                        BookingRoomServiceImpl.checkRoomFits(BookingStatus.COMPLETED, RoomStatus.AVAILABLE, false))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aFreeRoomOnAnOpenBookingIsAdded() {
        assertThatCode(() -> BookingRoomServiceImpl.checkRoomFits(BookingStatus.PENDING, RoomStatus.AVAILABLE, false))
                .doesNotThrowAnyException();
    }

    @Test
    void aServiceLineLeftWithoutQuantityOrTotalIsPricedByTheServer() {
        com.vanmo.booking_app_be.dto.request.BookingServiceCreateRequest req =
                new com.vanmo.booking_app_be.dto.request.BookingServiceCreateRequest();

        BookingServiceServiceImpl.fillDefaults(req, new java.math.BigDecimal("50000"));

        org.assertj.core.api.Assertions.assertThat(req.getQuantity()).isEqualTo(1L);
        org.assertj.core.api.Assertions.assertThat(req.getTotal()).isEqualByComparingTo("50000");
    }

    @Test
    void aServiceLineWithItsOwnTotalKeepsIt() {
        com.vanmo.booking_app_be.dto.request.BookingServiceCreateRequest req =
                new com.vanmo.booking_app_be.dto.request.BookingServiceCreateRequest();
        req.setQuantity(2L);
        req.setTotal(new java.math.BigDecimal("100000"));

        BookingServiceServiceImpl.fillDefaults(req, new java.math.BigDecimal("70000"));

        org.assertj.core.api.Assertions.assertThat(req.getTotal()).isEqualByComparingTo("100000");
    }
}
