package com.vanmo.booking_app_be.entity.enums;

/**
 * Stored by POSITION, not by name: {@code Hotel.status} has no {@code @Enumerated(STRING)}, unlike every other enum
 * column, so {@code hotels.status} holds 0/1/2. Reordering these values, or inserting one anywhere but at the end,
 * silently changes the status of every hotel already in the database - no error, no failed query.
 * {@code HotelStatusOrderTest} fails the build if that happens. Add new values at the end only.
 */
public enum HotelStatus {
    AVAILABLE,
    FULL,
    INACTIVE
}
