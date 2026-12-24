package com.vanmo.booking_app_be.service.impl;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;

import com.vanmo.booking_app_be.entity.enums.PaymentStatus;

/** What a guest may cancel by themselves; the branch can still cancel any open booking. */
class GuestCancelRuleTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 27);

    @Test
    void aPaidBookingIsCancelledThroughTheBranch() {
        assertThatThrownBy(() -> BookingServiceImpl.checkGuestCancel(PaymentStatus.PAID, TODAY.plusDays(10), TODAY))
                .hasMessageContaining("hoàn tiền");
    }

    @Test
    void fromTheCheckInDayOnTheGuestCannotCancel() {
        assertThatThrownBy(() -> BookingServiceImpl.checkGuestCancel(PaymentStatus.UNPAID, TODAY, TODAY))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> BookingServiceImpl.checkGuestCancel(PaymentStatus.UNPAID, TODAY.minusDays(2), TODAY))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void anUnpaidBookingBeforeItsDayIsCancelled() {
        assertThatCode(() -> BookingServiceImpl.checkGuestCancel(PaymentStatus.UNPAID, TODAY.plusDays(1), TODAY))
                .doesNotThrowAnyException();
        assertThatCode(() -> BookingServiceImpl.checkGuestCancel(PaymentStatus.PENDING, TODAY.plusDays(3), TODAY))
                .doesNotThrowAnyException();
    }

    @Test
    void aPaidBookingKeepsItsPaymentMethodInTheEditScreenToo() {
        assertThatThrownBy(() -> BookingServiceImpl.checkPaidMethodKept(
                        PaymentStatus.PAID, com.vanmo.booking_app_be.entity.enums.PaymentMethod.VN_PAY, "CASH"))
                .isInstanceOf(com.vanmo.booking_app_be.exception.AppException.class);
        assertThatCode(() -> BookingServiceImpl.checkPaidMethodKept(
                        PaymentStatus.PAID, com.vanmo.booking_app_be.entity.enums.PaymentMethod.VN_PAY, "VN_PAY"))
                .doesNotThrowAnyException();
        assertThatCode(() -> BookingServiceImpl.checkPaidMethodKept(
                        PaymentStatus.UNPAID, com.vanmo.booking_app_be.entity.enums.PaymentMethod.CASH, "VN_PAY"))
                .doesNotThrowAnyException();
    }

    @Test
    void markingAPaidBookingPaidAgainKeepsWhenTheMoneyCameIn() {
        java.time.LocalDateTime first = java.time.LocalDateTime.of(2026, 11, 20, 9, 0);
        java.time.LocalDateTime now = java.time.LocalDateTime.of(2026, 11, 27, 15, 0);

        org.assertj.core.api.Assertions.assertThat(
                        BookingServiceImpl.paidAtAfter(PaymentStatus.PAID, PaymentStatus.PAID, first, now))
                .isEqualTo(first);
        org.assertj.core.api.Assertions.assertThat(
                        BookingServiceImpl.paidAtAfter(PaymentStatus.UNPAID, PaymentStatus.PAID, null, now))
                .isEqualTo(now);
        org.assertj.core.api.Assertions.assertThat(
                        BookingServiceImpl.paidAtAfter(PaymentStatus.PAID, PaymentStatus.UNPAID, first, now))
                .isNull();
    }
}
