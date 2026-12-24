package com.vanmo.booking_app_be.service.impl;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/**
 * POST /bookingRooms and /bookingServices checked the booking's branch but not the room's or the service's, so staff
 * of one branch could add another branch's room to their own booking and block it on that branch's calendar.
 */
class BookingLineBranchTest {

    @Test
    void aRoomOrServiceMustBelongToTheBookingsBranch() {
        assertThatCode(() -> BookingRoomServiceImpl.requireSameBranch(1L, 1L)).doesNotThrowAnyException();
        assertThatCode(() -> BookingServiceServiceImpl.requireSameBranch(1L, 1L))
                .doesNotThrowAnyException();

        assertThatThrownBy(() -> BookingRoomServiceImpl.requireSameBranch(1L, 2L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> BookingServiceServiceImpl.requireSameBranch(1L, 2L))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aRowWithNoBranchMatchesNothing() {
        assertThatThrownBy(() -> BookingRoomServiceImpl.requireSameBranch(1L, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> BookingServiceServiceImpl.requireSameBranch(null, null))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
