package com.vanmo.booking_app_be.service.impl;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

import com.vanmo.booking_app_be.entity.Account;
import com.vanmo.booking_app_be.entity.enums.Role;
import com.vanmo.booking_app_be.exception.AppException;

/** POST /customers with an accountId: only for oneself, only a guest account, only once. */
class CustomerProfileOwnerTest {

    private final Account guest = Account.builder().id("g").role(Role.CUSTOMER).build();
    private final Account other = Account.builder().id("o").role(Role.CUSTOMER).build();
    private final Account admin = Account.builder().id("ad").role(Role.ADMIN).build();
    private final Account staff = Account.builder().id("s").role(Role.STAFF).build();

    @Test
    void aGuestCreatesTheirOwnProfileOnce() {
        assertThatCode(() -> CustomerServiceImpl.checkProfileOwner(guest, guest, false))
                .doesNotThrowAnyException();
        // A second profile made every lookup by account fail.
        assertThatThrownBy(() -> CustomerServiceImpl.checkProfileOwner(guest, guest, true))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void nobodyAttachesAProfileToSomeoneElsesAccount() {
        assertThatThrownBy(() -> CustomerServiceImpl.checkProfileOwner(other, guest, false))
                .isInstanceOf(AppException.class);
        assertThatThrownBy(() -> CustomerServiceImpl.checkProfileOwner(admin, guest, false))
                .isInstanceOf(AppException.class);
    }

    @Test
    void onlyAGuestAccountHasAGuestProfile() {
        assertThatThrownBy(() -> CustomerServiceImpl.checkProfileOwner(staff, staff, false))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
