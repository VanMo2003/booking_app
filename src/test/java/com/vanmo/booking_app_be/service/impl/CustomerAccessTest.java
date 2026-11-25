package com.vanmo.booking_app_be.service.impl;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

import com.vanmo.booking_app_be.entity.Account;
import com.vanmo.booking_app_be.entity.Customer;
import com.vanmo.booking_app_be.entity.enums.Role;
import com.vanmo.booking_app_be.exception.AppException;

/**
 * GET, PUT and DELETE /customers/{id} had no access check: any signed-in account could read every guest's name and
 * phone by counting ids, change them, or delete the guest - and their bookings and chats with them.
 */
class CustomerAccessTest {

    private final Account guestA = Account.builder().id("a").role(Role.CUSTOMER).build();
    private final Account guestB = Account.builder().id("b").role(Role.CUSTOMER).build();
    private final Account staff = Account.builder().id("s").role(Role.STAFF).build();
    private final Account admin = Account.builder().id("ad").role(Role.ADMIN).build();

    private final Customer profileOfA =
            Customer.builder().id(1L).account(guestA).build();
    private final Customer walkIn = Customer.builder().id(2L).build();

    @Test
    void aGuestReachesOnlyTheirOwnProfile() {
        assertThatCode(() -> CustomerServiceImpl.checkCustomerAccess(guestA, profileOfA, false))
                .doesNotThrowAnyException();
        assertThatCode(() -> CustomerServiceImpl.checkCustomerAccess(guestA, profileOfA, true))
                .doesNotThrowAnyException();

        assertThatThrownBy(() -> CustomerServiceImpl.checkCustomerAccess(guestB, profileOfA, false))
                .isInstanceOf(AppException.class);
        assertThatThrownBy(() -> CustomerServiceImpl.checkCustomerAccess(guestB, profileOfA, true))
                .isInstanceOf(AppException.class);
        // A walk-in profile has no account: no guest owns it.
        assertThatThrownBy(() -> CustomerServiceImpl.checkCustomerAccess(guestA, walkIn, false))
                .isInstanceOf(AppException.class);
    }

    @Test
    void theBranchSideReadsAndEditsGuestsAsTheFrontDeskDoes() {
        assertThatCode(() -> CustomerServiceImpl.checkCustomerAccess(staff, profileOfA, true))
                .doesNotThrowAnyException();
        assertThatCode(() -> CustomerServiceImpl.checkCustomerAccess(staff, walkIn, true))
                .doesNotThrowAnyException();
    }

    @Test
    void anAdminReadsButDoesNotEdit() {
        assertThatCode(() -> CustomerServiceImpl.checkCustomerAccess(admin, profileOfA, false))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> CustomerServiceImpl.checkCustomerAccess(admin, profileOfA, true))
                .isInstanceOf(AppException.class);
    }
}
