package com.vanmo.booking_app_be.entity.enums;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.persistence.Enumerated;

import org.junit.jupiter.api.Test;

import com.vanmo.booking_app_be.entity.Hotel;

/**
 * hotels.status is the one enum column stored by position (0/1/2) rather than by name. Every hotel in every
 * database - the laptop, Docker, the cluster - holds those numbers, so the order below is data, not style.
 */
class HotelStatusOrderTest {

    @Test
    void theStoredPositionsNeverMove() {
        // Changing this list is a data migration, not a refactor: write the UPDATE for every database first.
        assertThat(HotelStatus.values())
                .as("HotelStatus is stored by ordinal - add new values at the END only")
                .startsWith(HotelStatus.AVAILABLE, HotelStatus.FULL, HotelStatus.INACTIVE);
        assertThat(HotelStatus.AVAILABLE.ordinal()).isZero();
        assertThat(HotelStatus.FULL.ordinal()).isEqualTo(1);
        assertThat(HotelStatus.INACTIVE.ordinal()).isEqualTo(2);
    }

    @Test
    void theColumnIsStillMappedByPosition() throws Exception {
        // If someone switches it to @Enumerated(STRING) without migrating the data, Hibernate reads the old 0/1/2
        // as names and fails on every hotel. This test is the reminder to do both at once.
        Enumerated mapping = Hotel.class.getDeclaredField("status").getAnnotation(Enumerated.class);
        assertThat(mapping)
                .as("Hotel.status is stored by ordinal; changing that needs a migration of hotels.status first")
                .isNull();
    }
}
