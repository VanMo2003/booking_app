package com.vanmo.booking_app_be.service.impl;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

import com.vanmo.booking_app_be.entity.Account;
import com.vanmo.booking_app_be.entity.Booking;
import com.vanmo.booking_app_be.entity.Customer;
import com.vanmo.booking_app_be.entity.enums.BookingStatus;
import com.vanmo.booking_app_be.entity.enums.Role;
import com.vanmo.booking_app_be.exception.AppException;

/**
 * POST /feedbacks: staff or an owner could post a review under any customer's name, and a guest could review any
 * booking id - a competitor's included - without having stayed.
 */
class FeedbackCreateRuleTest {

    private final Account guest = Account.builder().id("g").role(Role.CUSTOMER).build();
    private final Account stranger =
            Account.builder().id("x").role(Role.CUSTOMER).build();
    private final Account owner =
            Account.builder().id("o").role(Role.HOTEL_OWNER).build();
    private final Customer profile = Customer.builder().id(1L).account(guest).build();
    private final Customer strangerProfile =
            Customer.builder().id(2L).account(stranger).build();

    private Booking booking(Customer of, BookingStatus status) {
        return Booking.builder().id(9L).customer(of).bookingStatus(status).build();
    }

    @Test
    void theGuestReviewsTheirOwnCompletedStayOnce() {
        assertThatCode(() -> FeedbackServiceImpl.checkReview(
                        guest, booking(profile, BookingStatus.COMPLETED), profile, false))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> FeedbackServiceImpl.checkReview(
                        guest, booking(profile, BookingStatus.COMPLETED), profile, true))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void noReviewBeforeTheStayIsOver() {
        assertThatThrownBy(() -> FeedbackServiceImpl.checkReview(
                        guest, booking(profile, BookingStatus.CONFIRMED), profile, false))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void notSomeoneElsesBooking() {
        assertThatThrownBy(() -> FeedbackServiceImpl.checkReview(
                        stranger, booking(profile, BookingStatus.COMPLETED), strangerProfile, false))
                .isInstanceOf(AppException.class);
    }

    @Test
    void theHotelSideNeverWritesAGuestsReview() {
        assertThatThrownBy(() -> FeedbackServiceImpl.checkReview(
                        owner, booking(profile, BookingStatus.COMPLETED), profile, false))
                .isInstanceOf(AppException.class);
    }
}
