package com.vanmo.booking_app_be.scheduler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.time.Instant;
import java.util.Date;

import org.junit.jupiter.api.Test;

import com.vanmo.booking_app_be.repository.NotificationRepository;

class NotificationCleanupSchedulerTest {

    private final Instant now = Instant.parse("2026-11-26T20:45:00Z");

    @Test
    void readOnesGoAfterThreeMonthsAndEverythingAfterAYear() {
        assertThat(NotificationCleanupScheduler.readCutoff(now))
                .isEqualTo(Date.from(Instant.parse("2026-08-28T20:45:00Z")));
        assertThat(NotificationCleanupScheduler.anyCutoff(now))
                .isEqualTo(Date.from(Instant.parse("2025-11-26T20:45:00Z")));
    }

    @Test
    void theJobAsksForBothCutoffs() {
        NotificationRepository repository = mock(NotificationRepository.class);
        new NotificationCleanupScheduler(repository).deleteOld();
        verify(repository)
                .deleteOld(org.mockito.ArgumentMatchers.any(Date.class), org.mockito.ArgumentMatchers.any(Date.class));
    }
}
