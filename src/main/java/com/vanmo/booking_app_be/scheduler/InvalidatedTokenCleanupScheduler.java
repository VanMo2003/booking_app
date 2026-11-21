package com.vanmo.booking_app_be.scheduler;

import java.time.Duration;
import java.time.Instant;
import java.util.Date;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.vanmo.booking_app_be.repository.InvalidatedRepository;

import lombok.extern.slf4j.Slf4j;

/**
 * Every logout and every token refresh adds a row to {@code invalidated_tokens}, and nothing ever removed one - the
 * cluster had 94, all expired. A revoked token whose own expiry has passed is rejected for that reason alone, so its
 * row only costs space.
 *
 * <p>The cutoff keeps one extra refresh lifetime on purpose. An access token and its refresh token share a jti, and
 * rows written before the logout fix carry the <b>access</b> token's expiry (10 h) while the refresh token lived 7
 * days. Deleting such a row at its stored expiry would bring a logged-out refresh token back to life. With the margin
 * an old row goes only after its refresh token is certainly dead; a new row (which already stores the refresh expiry)
 * just goes a week later than it could.
 */
@Slf4j
@Component
public class InvalidatedTokenCleanupScheduler {

    private final InvalidatedRepository invalidatedRepository;
    private final long refreshableSeconds;

    public InvalidatedTokenCleanupScheduler(
            InvalidatedRepository invalidatedRepository,
            @Value("${jwt.refreshable-duration}") long refreshableSeconds) {
        this.invalidatedRepository = invalidatedRepository;
        this.refreshableSeconds = refreshableSeconds;
    }

    @Scheduled(cron = "0 30 3 * * *", zone = "Asia/Ho_Chi_Minh")
    public void deleteExpired() {
        int deleted = invalidatedRepository.deleteExpiredBefore(cutoff(Instant.now(), refreshableSeconds));
        if (deleted > 0) {
            log.info("Removed {} revoked token(s) no token can need any more", deleted);
        }
    }

    /** Rows whose stored expiry is older than one full refresh lifetime ago. */
    static Date cutoff(Instant now, long refreshableSeconds) {
        return Date.from(now.minus(Duration.ofSeconds(refreshableSeconds)));
    }
}
