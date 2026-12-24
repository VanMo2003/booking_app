package com.vanmo.booking_app_be.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Set;

import org.junit.jupiter.api.Test;

/**
 * The cluster was found signing tokens with the demo key committed in docker-compose.yml: whoever has seen it can
 * sign in as any account without a password.
 */
class SigningKeyCheckTest {

    private static final String STRONG = "k".repeat(40) + "Zq7-vR2m-Wx9pLs3-Tn8bY4cQ"; // 65 bytes, never published

    @Test
    void aShortOrMissingKeyStopsTheApp() {
        assertThat(SigningKeyCheck.verdict(null)).isEqualTo(SigningKeyCheck.Verdict.TOO_SHORT);
        assertThat(SigningKeyCheck.verdict("")).isEqualTo(SigningKeyCheck.Verdict.TOO_SHORT);
        assertThat(SigningKeyCheck.verdict("x".repeat(63))).isEqualTo(SigningKeyCheck.Verdict.TOO_SHORT);

        assertThatThrownBy(() -> new SigningKeyCheck("too-short").check())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("at least 64 bytes");
    }

    @Test
    void theExamplePlaceholderIsTooShortAndTheOldComposeDefaultIsLeaked() {
        // .env.example's placeholder is only 47 bytes, so it never even gets to the leaked check.
        assertThat(SigningKeyCheck.verdict("please_change_this_jwt_signer_key_in_production"))
                .isEqualTo(SigningKeyCheck.Verdict.TOO_SHORT);
        // The compose default is only known here by its hash; a key with that hash is flagged.
        assertThat(SigningKeyCheck.LEAKED_KEY_SHA256)
                .contains("992262daf288b9f8d6bfa485b23c320189e8800074a947aed2c31e09aeea1006");
    }

    @Test
    void aLongKeyWhoseHashIsInTheLeakedSetIsFlagged() {
        // Length is no defence: a published key of any length signs tokens just as well.
        Set<String> leaked = Set.of(SigningKeyCheck.sha256(STRONG));

        assertThat(SigningKeyCheck.verdict(STRONG, leaked)).isEqualTo(SigningKeyCheck.Verdict.LEAKED);
        assertThat(SigningKeyCheck.verdict(STRONG + "x", leaked)).isEqualTo(SigningKeyCheck.Verdict.OK);
    }

    @Test
    void aStrongKeyDoesNotStopTheApp() {
        new SigningKeyCheck(STRONG).check();
    }

    @Test
    void aStrongUnpublishedKeyPasses() {
        assertThat(SigningKeyCheck.verdict(STRONG)).isEqualTo(SigningKeyCheck.Verdict.OK);
        assertThat(SigningKeyCheck.verdict("x".repeat(64))).isEqualTo(SigningKeyCheck.Verdict.OK);
    }

    @Test
    void lengthIsCountedInBytesNotCharacters() {
        // "ệ" is 3 bytes in UTF-8 and HS512 counts bytes: 22 of them are 66 bytes, 21 are 63.
        assertThat(SigningKeyCheck.verdict("ệ".repeat(22))).isEqualTo(SigningKeyCheck.Verdict.OK);
        assertThat(SigningKeyCheck.verdict("ệ".repeat(21))).isEqualTo(SigningKeyCheck.Verdict.TOO_SHORT);
    }
}
