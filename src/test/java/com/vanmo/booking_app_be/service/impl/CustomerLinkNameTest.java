package com.vanmo.booking_app_be.service.impl;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * POST /customers/link-by-phone handed a walk-in guest's profile - and every stay on it - to anyone who typed the
 * phone number. The name given at the desk now has to match as well.
 */
class CustomerLinkNameTest {

    @Test
    void theNameMatchesAsPeopleTypeIt() {
        assertThat(CustomerServiceImpl.sameName("Nguyễn Văn Đức", "nguyen van duc"))
                .isTrue();
        assertThat(CustomerServiceImpl.sameName("Nguyễn Văn Đức", "  NGUYỄN   văn ĐỨC "))
                .isTrue();
    }

    @Test
    void aDifferentOrMissingNameDoesNot() {
        assertThat(CustomerServiceImpl.sameName("Nguyễn Văn Đức", "Nguyễn Văn An"))
                .isFalse();
        assertThat(CustomerServiceImpl.sameName("Nguyễn Văn Đức", null)).isFalse();
        assertThat(CustomerServiceImpl.sameName("Nguyễn Văn Đức", "")).isFalse();
        // A profile saved with no name is not claimable by typing nothing.
        assertThat(CustomerServiceImpl.sameName(null, null)).isFalse();
        assertThat(CustomerServiceImpl.sameName("", "")).isFalse();
    }
}
