package com.vanmo.booking_app_be.service.impl;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;

import com.vanmo.booking_app_be.entity.Hotel;
import com.vanmo.booking_app_be.exception.AppException;

/** An unpaid cash booking has no deadline, so a guest's own booking is bounded in length and in how far ahead. */
class BookingStayLimitTest {

    private final LocalDate today = LocalDate.of(2026, 11, 25);

    @Test
    void anOrdinaryStayPasses() {
        assertThatCode(() -> BookingServiceImpl.checkGuestStay(today.plusDays(6), today.plusDays(8), today))
                .doesNotThrowAnyException();
        assertThatCode(() -> BookingServiceImpl.checkGuestStay(today, today.plusDays(30), today))
                .doesNotThrowAnyException();
    }

    @Test
    void aGuestCannotHoldARoomForMonths() {
        assertThatThrownBy(() -> BookingServiceImpl.checkGuestStay(today, today.plusDays(31), today))
                .isInstanceOf(AppException.class);
    }

    @Test
    void norBookYearsAhead() {
        assertThatCode(() -> BookingServiceImpl.checkGuestStay(today.plusDays(365), today.plusDays(366), today))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> BookingServiceImpl.checkGuestStay(today.plusDays(366), today.plusDays(367), today))
                .isInstanceOf(AppException.class);
    }

    @Test
    void aPausedBranchTakesNoGuestBookings() {
        assertThatCode(() -> BookingServiceImpl.requireOpenForGuests(
                        Hotel.builder().id(1L).name("A").active(true).build()))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> BookingServiceImpl.requireOpenForGuests(
                        Hotel.builder().id(1L).name("A").active(false).build()))
                .isInstanceOf(AppException.class);
    }
}
