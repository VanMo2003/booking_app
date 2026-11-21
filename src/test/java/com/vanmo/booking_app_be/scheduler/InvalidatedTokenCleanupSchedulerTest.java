package com.vanmo.booking_app_be.scheduler;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.Date;

import org.junit.jupiter.api.Test;

/**
 * invalidated_tokens only ever grew (94 rows in the cluster, every one expired). Cleaning it is only safe if no
 * revoked token can come back to life, and rows written before the logout fix store the access token's 10 h expiry
 * while the refresh token sharing their jti lives 7 days.
 */
class InvalidatedTokenCleanupSchedulerTest {

    private static final long ACCESS = 36_000; // jwt.valid-duration, 10 h
    private static final long REFRESH = 604_800; // jwt.refreshable-duration, 7 days

    /** The cleanup deletes a row when its stored expiry is before the cutoff. */
    private static boolean deleted(Instant storedExpiry, Instant now) {
        return Date.from(storedExpiry).before(InvalidatedTokenCleanupScheduler.cutoff(now, REFRESH));
    }

    @Test
    void anOldStyleRowIsNeverDeletedWhileItsRefreshTokenIsAlive() {
        Instant issued = Instant.parse("2026-11-20T08:00:00Z");
        Instant storedExpiry = issued.plusSeconds(ACCESS); // what logout used to write
        Instant refreshDies = issued.plusSeconds(REFRESH);

        // Walk every hour of the refresh token's life: the row must survive all of them.
        for (Instant now = issued; now.isBefore(refreshDies); now = now.plus(Duration.ofHours(1))) {
            assertThat(deleted(storedExpiry, now)).as("deleted at %s", now).isFalse();
        }
        // And it does go eventually.
        assertThat(deleted(storedExpiry, refreshDies.plus(Duration.ofDays(1)))).isTrue();
    }

    @Test
    void aRowLongPastAnyTokenIsDeleted() {
        Instant now = Instant.parse("2026-11-22T03:30:00Z");

        assertThat(deleted(now.minus(Duration.ofDays(8)), now)).isTrue();
        assertThat(deleted(now.minus(Duration.ofDays(6)), now)).isFalse();
    }

    @Test
    void theCutoffIsOneRefreshLifetimeAgo() {
        Instant now = Instant.parse("2026-11-22T03:30:00Z");

        assertThat(InvalidatedTokenCleanupScheduler.cutoff(now, REFRESH))
                .isEqualTo(Date.from(now.minusSeconds(REFRESH)));
    }
}
