package com.vanmo.booking_app_be.controller;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** A signed VNPay callback can be replayed; once a booking is paid, none may change it. */
class PaymentReplayTest {

    @Test
    void aPaidBookingIgnoresEveryLaterCallback() {
        assertThat(PaymentController.alreadySettled("PAID")).isTrue();
        assertThat(PaymentController.alreadySettled("PENDING")).isFalse();
        assertThat(PaymentController.alreadySettled("FAILED")).isFalse();
        assertThat(PaymentController.alreadySettled(null)).isFalse();
    }
}
