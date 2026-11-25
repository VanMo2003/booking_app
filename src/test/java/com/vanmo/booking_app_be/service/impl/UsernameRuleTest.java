package com.vanmo.booking_app_be.service.impl;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class UsernameRuleTest {

    @Test
    void theAppsRuleHoldsOnTheServerToo() {
        assertThatCode(() -> AccountServiceImpl.checkUsername("cust_one_1764000000000"))
                .doesNotThrowAnyException();
        assertThatCode(() -> AccountServiceImpl.checkUsername("đức2026")).doesNotThrowAnyException();

        for (String bad : new String[] {null, "", "abc", " guest1", "guest1 ", "two words", "x".repeat(51)}) {
            assertThatThrownBy(() -> AccountServiceImpl.checkUsername(bad))
                    .as(String.valueOf(bad))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }
}
