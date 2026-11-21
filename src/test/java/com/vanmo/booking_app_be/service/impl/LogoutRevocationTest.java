package com.vanmo.booking_app_be.service.impl;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Date;

import org.junit.jupiter.api.Test;

/**
 * Logout is called with the ACCESS token, but the refresh token issued with it shares its jti and lives much longer.
 * The revocation used to last only until the access token's expiry.
 */
class LogoutRevocationTest {

    private static final long ACCESS_MS = 36_000_000L; // 10 h
    private static final long REFRESH_S = 604_800L; // 7 days

    @Test
    void loggingOutWithTheAccessTokenRevokesUntilTheRefreshTokenWouldHaveExpired() {
        Date issued = new Date(1_763_600_000_000L);
        Date accessExpiry = new Date(issued.getTime() + ACCESS_MS);

        Date until = AuthenticationServiceImpl.revokeUntil(issued, accessExpiry, REFRESH_S);

        assertThat(until).isEqualTo(new Date(issued.getTime() + REFRESH_S * 1000));
        assertThat(until).isAfter(accessExpiry);
    }

    @Test
    void aTokenThatOutlivesTheRefreshWindowKeepsItsOwnExpiry() {
        Date issued = new Date(1_763_600_000_000L);
        Date longExpiry = new Date(issued.getTime() + REFRESH_S * 1000 + 3_600_000L);

        assertThat(AuthenticationServiceImpl.revokeUntil(issued, longExpiry, REFRESH_S))
                .isEqualTo(longExpiry);
    }

    @Test
    void aTokenWithoutAnIssueTimeIsRevokedForAFullRefreshLifetimeBeyondItsExpiry() {
        Date ownExpiry = new Date(1_763_636_000_000L);

        assertThat(AuthenticationServiceImpl.revokeUntil(null, ownExpiry, REFRESH_S))
                .isEqualTo(new Date(ownExpiry.getTime() + REFRESH_S * 1000));
    }
}
