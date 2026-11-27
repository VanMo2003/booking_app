package com.vanmo.booking_app_be.service.impl;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;

import com.vanmo.booking_app_be.exception.AppException;

class TourGuestCancelTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 27);

    @Test
    void fromTheTourDayOnTheGuestCancelsThroughTheBranch() {
        assertThatThrownBy(() -> TourBookingServiceImpl.checkGuestCancel(TODAY, TODAY))
                .isInstanceOf(AppException.class);
        assertThatThrownBy(() -> TourBookingServiceImpl.checkGuestCancel(TODAY.minusDays(1), TODAY))
                .isInstanceOf(AppException.class);
    }

    @Test
    void beforeTheTourDayTheGuestMayCancel() {
        assertThatCode(() -> TourBookingServiceImpl.checkGuestCancel(TODAY.plusDays(1), TODAY))
                .doesNotThrowAnyException();
    }
}
