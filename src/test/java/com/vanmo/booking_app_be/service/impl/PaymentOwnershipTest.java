package com.vanmo.booking_app_be.service.impl;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.vanmo.booking_app_be.entity.Account;
import com.vanmo.booking_app_be.entity.Booking;
import com.vanmo.booking_app_be.entity.Customer;
import com.vanmo.booking_app_be.entity.enums.Role;

/**
 * GET /payment/vn-pay had no ownership check: any signed-in account could reopen a stranger's failed payment and keep
 * pushing its 15-minute deadline forward, so the booking never expired.
 */
class PaymentOwnershipTest {

    private final Account guestA = Account.builder().id("a").role(Role.CUSTOMER).build();
    private final Account guestB = Account.builder().id("b").role(Role.CUSTOMER).build();
    private final Account staff = Account.builder().id("s").role(Role.STAFF).build();

    private final Booking bookingOfA = Booking.builder()
            .id(1L)
            .customer(Customer.builder().id(1L).account(guestA).build())
            .build();

    @Test
    void aGuestPaysOnlyTheirOwnBooking() {
        assertThat(PaymentServiceImpl.mayPayFor(guestA, bookingOfA)).isTrue();
        assertThat(PaymentServiceImpl.mayPayFor(guestB, bookingOfA)).isFalse();
    }

    @Test
    void aWalkInBookingHasNoGuestAccountToPayFromTheApp() {
        Booking walkIn = Booking.builder()
                .id(2L)
                .customer(Customer.builder().id(2L).build())
                .build();
        assertThat(PaymentServiceImpl.mayPayFor(guestA, walkIn)).isFalse();
    }

    @Test
    void theBranchSideGoesThroughTheBranchEditorCheck() {
        // Not allowed by this shortcut: the service then calls requireBranchEditor, which refuses admin too.
        assertThat(PaymentServiceImpl.mayPayFor(staff, bookingOfA)).isFalse();
    }
}
