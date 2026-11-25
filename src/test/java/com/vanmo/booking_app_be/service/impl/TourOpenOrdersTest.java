package com.vanmo.booking_app_be.service.impl;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

import com.vanmo.booking_app_be.exception.AppException;

/** Open tour orders hold seats, so one guest could otherwise fill every departure with orders never confirmed. */
class TourOpenOrdersTest {

    @Test
    void aGuestHoldsAtMostFiveWaitingOrders() {
        assertThatCode(() -> TourBookingServiceImpl.checkOpenOrders(TourBookingServiceImpl.MAX_OPEN_ORDERS - 1))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> TourBookingServiceImpl.checkOpenOrders(TourBookingServiceImpl.MAX_OPEN_ORDERS))
                .isInstanceOf(AppException.class);
    }
}
