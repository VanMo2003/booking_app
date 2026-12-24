package com.vanmo.booking_app_be.config;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;

/** A refresh token lives 7 days and was accepted as a bearer token on every endpoint. */
class AccessTokenOnlyTest {

    private Jwt token(String type) {
        Jwt.Builder builder = Jwt.withTokenValue("t")
                .header("alg", "HS512")
                .subject("guest")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(60));
        if (type != null) {
            builder.claim("token_type", type);
        }
        return builder.build();
    }

    @Test
    void onlyAnAccessTokenOpensTheApi() {
        assertThatCode(() -> CustomJwtDecoder.requireAccessToken(token("ACCESS")))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> CustomJwtDecoder.requireAccessToken(token("REFRESH")))
                .isInstanceOf(BadJwtException.class);
        assertThatThrownBy(() -> CustomJwtDecoder.requireAccessToken(token(null)))
                .isInstanceOf(BadJwtException.class);
    }
}
