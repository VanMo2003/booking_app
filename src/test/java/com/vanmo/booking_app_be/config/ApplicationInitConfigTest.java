package com.vanmo.booking_app_be.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.security.SecureRandom;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.vanmo.booking_app_be.entity.Account;
import com.vanmo.booking_app_be.entity.enums.Role;

/**
 * The admin account used to be seeded as admin123/admin123, hardcoded in the source. Exposed through ngrok, that pair
 * opened the ADMIN role to the Internet. These tests pin the two things that replaced it.
 */
class ApplicationInitConfigTest {

    // Low cost: the tests hash a handful of passwords and must stay fast.
    private final PasswordEncoder bcrypt = new BCryptPasswordEncoder(4);

    private Account admin(String username, String password) {
        return Account.builder()
                .username(username)
                .password(bcrypt.encode(password))
                .role(Role.ADMIN)
                .status(true)
                .build();
    }

    @Test
    void theOldSeededPasswordIsFlagged() {
        assertThat(ApplicationInitConfig.onWellKnownPassword(List.of(admin("admin123", "admin123")), bcrypt))
                .containsExactly("admin123");
    }

    @Test
    void everyWellKnownPasswordIsFlaggedAndAStrongOneIsNot() {
        List<Account> admins = List.of(
                admin("a", "admin"), admin("b", "123456"), admin("c", "password"), admin("d", "vR7kq-Zt2mWx-9pLs"));

        assertThat(ApplicationInitConfig.onWellKnownPassword(admins, bcrypt)).containsExactly("a", "b", "c");
    }

    @Test
    void anAccountWithNoPasswordDoesNotCrashTheStartup() {
        Account noPassword = Account.builder().username("x").role(Role.ADMIN).build();

        assertThat(ApplicationInitConfig.onWellKnownPassword(List.of(noPassword), bcrypt))
                .isEmpty();
    }

    @Test
    void aGeneratedPasswordIsLongAndHasNoLookAlikeCharacters() {
        String password = ApplicationInitConfig.randomPassword(new SecureRandom());

        assertThat(password).hasSize(20);
        // Copied by hand from a log: 0/O, 1/l/I would be misread.
        assertThat(password).doesNotContainPattern("[0O1lI]");
    }

    @Test
    void generatedPasswordsDoNotRepeat() {
        SecureRandom random = new SecureRandom();
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 200; i++) {
            seen.add(ApplicationInitConfig.randomPassword(random));
        }

        assertThat(seen).hasSize(200);
    }

    @Test
    void aGeneratedPasswordIsNeverOneOfTheWellKnownOnes() {
        String password = ApplicationInitConfig.randomPassword(new SecureRandom());

        assertThat(ApplicationInitConfig.WELL_KNOWN_PASSWORDS).doesNotContain(password);
    }

    @Test
    void aPasswordStoredInPlaintextIsHashedAndStillLogsIn() {
        // What an older password change left behind: the new password itself, unhashed.
        Account broken =
                Account.builder().username("hotel1").password("my-new-password").build();
        Account fine = admin("admin123", "some-strong-pass");
        String fineHash = fine.getPassword();

        List<Account> repaired = ApplicationInitConfig.hashPlaintextPasswords(List.of(broken, fine), bcrypt);

        assertThat(repaired).containsExactly(broken);
        assertThat(ApplicationInitConfig.isBcrypt(broken.getPassword())).isTrue();
        // The holder logs in with exactly the password they had set.
        assertThat(bcrypt.matches("my-new-password", broken.getPassword())).isTrue();
        // A real hash is never hashed again.
        assertThat(fine.getPassword()).isEqualTo(fineHash);
    }

    @Test
    void missingAndEmptyPasswordsAreLeftAlone() {
        Account none = Account.builder().username("a").build();
        Account empty = Account.builder().username("b").password("").build();

        assertThat(ApplicationInitConfig.hashPlaintextPasswords(List.of(none, empty), bcrypt))
                .isEmpty();
    }

    @Test
    void onlyARealBcryptHashCountsAsOne() {
        assertThat(ApplicationInitConfig.isBcrypt(bcrypt.encode("x"))).isTrue();
        assertThat(ApplicationInitConfig.isBcrypt("admin123")).isFalse();
        // Starts like a hash but is too short - a password someone chose, not a hash.
        assertThat(ApplicationInitConfig.isBcrypt("$2a$10$short")).isFalse();
        assertThat(ApplicationInitConfig.isBcrypt(null)).isFalse();
    }
}
