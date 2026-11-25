package com.vanmo.booking_app_be.scheduler;

import java.time.Duration;
import java.time.Instant;
import java.util.Date;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.vanmo.booking_app_be.repository.NotificationRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * The in-app inbox only ever grew: every booking, chat message to an offline team, review and voucher adds rows for
 * several accounts, and nothing removed one. A notification someone has read is kept {@link #KEEP_READ}; anything,
 * read or not, goes after {@link #KEEP_ANY}. No report reads notifications - the figures come from bookings, orders
 * and chat messages - so this only trims the inbox.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class NotificationCleanupScheduler {

    static final Duration KEEP_READ = Duration.ofDays(90);
    static final Duration KEEP_ANY = Duration.ofDays(365);

    private final NotificationRepository notificationRepository;

    @Scheduled(cron = "0 45 3 * * *", zone = "Asia/Ho_Chi_Minh")
    public void deleteOld() {
        Instant now = Instant.now();
        int deleted = notificationRepository.deleteOld(readCutoff(now), anyCutoff(now));
        if (deleted > 0) {
            log.info("Removed {} old notification(s)", deleted);
        }
    }

    static Date readCutoff(Instant now) {
        return Date.from(now.minus(KEEP_READ));
    }

    static Date anyCutoff(Instant now) {
        return Date.from(now.minus(KEEP_ANY));
    }
}
