package com.vanmo.booking_app_be.config;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Set;

import jakarta.annotation.PostConstruct;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import lombok.extern.slf4j.Slf4j;

/**
 * Checks the JWT signing key once, before the app takes a single request.
 *
 * <p>Whoever holds the HS512 key can sign a token for any account - admin included - without a password, so
 * changing passwords does nothing against a leaked key. The cluster and the local .env were found running on the
 * demo key that used to sit, as a default, in docker-compose.yml: anyone with read access to the repository, or to
 * its history on GitHub, could have signed in as anyone once the API was on the Internet.
 *
 * <ul>
 *   <li><b>Shorter than 64 bytes</b>: the app refuses to start. HS512 needs a 512-bit key; a short one either
 *       fails at the first login or is brute-forceable.
 *   <li><b>A key known to have been published</b> (only its SHA-256 is kept here, not the key): an ERROR on every
 *       start until it is rotated. Not a refusal, so a laptop still running on it is not broken overnight.
 * </ul>
 */
@Slf4j
@Component
public class SigningKeyCheck {

    static final int MIN_BYTES = 64;

    /**
     * SHA-256 of signing keys that have been public: the old docker-compose.yml default and the .env.example
     * placeholder. Hashes, so this file does not publish them again.
     */
    static final Set<String> LEAKED_KEY_SHA256 = Set.of(
            "992262daf288b9f8d6bfa485b23c320189e8800074a947aed2c31e09aeea1006",
            "7234d58cc6894c4913b933f5064d7cfe4dd47cee894d9de177f03d46f65c0256");

    enum Verdict {
        OK,
        TOO_SHORT,
        LEAKED
    }

    private final String signerKey;

    public SigningKeyCheck(@Value("${jwt.signer-key}") String signerKey) {
        this.signerKey = signerKey;
    }

    @PostConstruct
    void check() {
        switch (verdict(signerKey)) {
            case TOO_SHORT -> throw new IllegalStateException("JWT_SIGNER_KEY must be at least " + MIN_BYTES
                    + " bytes for HS512 (it is " + bytes(signerKey) + "). Generate one with a password manager"
                    + " or: openssl rand -base64 64");
            case LEAKED -> log.error(
                    "JWT_SIGNER_KEY is a key that has been published (the old docker-compose.yml default or the"
                            + " .env.example placeholder). Anyone who has seen it can sign a token for any account."
                            + " Rotate it before exposing the API - every signed-in user will have to log in again.");
            case OK -> {}
        }
    }

    static Verdict verdict(String key) {
        return verdict(key, LEAKED_KEY_SHA256);
    }

    /** The leaked set is a parameter so a test can exercise that branch without the real key in the source. */
    static Verdict verdict(String key, Set<String> leakedSha256) {
        if (bytes(key) < MIN_BYTES) {
            return Verdict.TOO_SHORT;
        }
        return leakedSha256.contains(sha256(key)) ? Verdict.LEAKED : Verdict.OK;
    }

    private static int bytes(String key) {
        return key == null ? 0 : key.getBytes(StandardCharsets.UTF_8).length;
    }

    static String sha256(String value) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
