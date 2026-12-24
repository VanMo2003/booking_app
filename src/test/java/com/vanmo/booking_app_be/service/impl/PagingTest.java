package com.vanmo.booking_app_be.service.impl;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class PagingTest {

    @Test
    void theCallersNumbersAreKeptInBounds() {
        assertThat(Paging.of(0, 1_000_000).getPageSize()).isEqualTo(Paging.MAX_SIZE);
        assertThat(Paging.of(-3, -1).getPageNumber()).isZero();
        assertThat(Paging.of(-3, -1).getPageSize()).isEqualTo(1);
        assertThat(Paging.of(2, 10).getPageSize()).isEqualTo(10);
    }
}
