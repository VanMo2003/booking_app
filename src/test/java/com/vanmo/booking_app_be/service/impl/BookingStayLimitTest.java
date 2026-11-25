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

    @Test
    void aGuestCannotMarkTheirOwnBookingPaid() {
        com.vanmo.booking_app_be.entity.Account guest = com.vanmo.booking_app_be.entity.Account.builder()
                .id("g")
                .role(com.vanmo.booking_app_be.entity.enums.Role.CUSTOMER)
                .build();
        com.vanmo.booking_app_be.entity.Account desk = com.vanmo.booking_app_be.entity.Account.builder()
                .id("s")
                .role(com.vanmo.booking_app_be.entity.enums.Role.STAFF)
                .build();
        var unpaid = com.vanmo.booking_app_be.entity.enums.PaymentStatus.UNPAID;
        var paid = com.vanmo.booking_app_be.entity.enums.PaymentStatus.PAID;
        var failed = com.vanmo.booking_app_be.entity.enums.PaymentStatus.FAILED;

        assertThatThrownBy(() -> BookingServiceImpl.checkGuestPaymentStatus(guest, unpaid, paid))
                .isInstanceOf(AppException.class);
        // Nor undo a payment.
        assertThatThrownBy(() -> BookingServiceImpl.checkGuestPaymentStatus(guest, paid, unpaid))
                .isInstanceOf(AppException.class);
        // What the VNPay callback records in the guest's session.
        assertThatCode(() -> BookingServiceImpl.checkGuestPaymentStatus(guest, unpaid, failed))
                .doesNotThrowAnyException();
        assertThatCode(() -> BookingServiceImpl.checkGuestPaymentStatus(desk, unpaid, paid))
                .doesNotThrowAnyException();
    }
}
