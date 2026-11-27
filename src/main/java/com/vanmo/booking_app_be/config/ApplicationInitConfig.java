package com.vanmo.booking_app_be.config;

import java.security.SecureRandom;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.vanmo.booking_app_be.entity.Account;
import com.vanmo.booking_app_be.entity.enums.Role;
import com.vanmo.booking_app_be.repository.AccountRepository;
import com.vanmo.booking_app_be.repository.HotelChainRepository;
import com.vanmo.booking_app_be.security.PasswordPolicy;

import lombok.extern.slf4j.Slf4j;

/**
 * Runs on every start: creates the one ADMIN account when there is none, warns loudly about any ADMIN still on a
 * well-known password, and approves hotel chains that predate owner registration.
 *
 * <p>The admin used to be created with the password {@code admin123}, written right here. That was harmless while
 * the app only ran on a laptop; once the API went on the Internet through ngrok, the same well-known pair opened
 * the ADMIN role - every booking and every guest's phone number - to anyone who tried it. Now the first password
 * comes from {@code ADMIN_INITIAL_PASSWORD}, and when that is not set a random one is generated and logged once.
 */
@Configuration
@Slf4j
public class ApplicationInitConfig {

    static final String ADMIN_USER_NAME = "admin123";

    /** Passwords anyone would try first against an admin login - the old seeded one included. */
    static final List<String> WELL_KNOWN_PASSWORDS = PasswordPolicy.COMMON;

    private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789";
    private static final int GENERATED_LENGTH = 20;

    private final PasswordEncoder passwordEncoder;
    private final String initialPassword;

    public ApplicationInitConfig(
            PasswordEncoder passwordEncoder, @Value("${app.admin.initial-password:}") String initialPassword) {
        this.passwordEncoder = passwordEncoder;
        this.initialPassword = initialPassword;
    }

    @Bean
    ApplicationRunner applicationRunner(
            AccountRepository accountRepository, HotelChainRepository hotelChainRepository) {
        return args -> {
            if (accountRepository.findByUsername(ADMIN_USER_NAME).isEmpty()) {
                boolean generated = initialPassword == null || initialPassword.isBlank();
                String password = generated ? randomPassword(new SecureRandom()) : initialPassword;
                accountRepository.save(Account.builder()
                        .username(ADMIN_USER_NAME)
                        .password(passwordEncoder.encode(password))
                        .role(Role.ADMIN)
                        .status(true)
                        .build());
                if (generated) {
                    // Shown once, like Argo CD's or Jenkins' first password: whoever reads the first startup
                    // log owns the admin. Set ADMIN_INITIAL_PASSWORD to choose it instead.
                    log.warn(
                            "Created ADMIN account '{}' with a generated password: {} - save it now, it is not"
                                    + " shown again. Set ADMIN_INITIAL_PASSWORD to choose it yourself.",
                            ADMIN_USER_NAME,
                            password);
                } else {
                    log.info(
                            "Created ADMIN account '{}' with the password from ADMIN_INITIAL_PASSWORD",
                            ADMIN_USER_NAME);
                }
            }

            // A password change used to store the new password as plaintext (AccountMapper copied it unhashed).
            // The stored value IS the password, so hashing it is exactly the repair: the holder logs in again with
            // the password they set. Runs before the well-known check, which can only judge bcrypt hashes.
            List<Account> repaired = hashPlaintextPasswords(accountRepository.findAll(), passwordEncoder);
            if (!repaired.isEmpty()) {
                accountRepository.saveAll(repaired);
                log.warn(
                        "Hashed {} password(s) that had been stored in plaintext by an older password change: {}",
                        repaired.size(),
                        repaired.stream().map(Account::getUsername).toList());
            }

            // Checked on every start, not only when the account is created: an admin seeded by an older build
            // still carries the password that used to be hardcoded above.
            for (String username : onWellKnownPassword(accountRepository.findAllByRole(Role.ADMIN), passwordEncoder)) {
                log.error(
                        "ADMIN account '{}' still uses a well-known password. Anyone who reaches this API can log in"
                                + " as admin - change it before exposing the API (ngrok, a public IP).",
                        username);
            }

            // Chains opened before owner approval existed were already live - keep them running.
            int approved = hotelChainRepository.approveLegacyChains();
            if (approved > 0) {
                log.info("Marked {} existing hotel chain(s) as APPROVED", approved);
            }
        };
    }

    /** Branch ratings were never written from the reviews (see {@code FeedbackRepository.refreshHotelRating}). */
    @Bean
    ApplicationRunner hotelRatingRepair(com.vanmo.booking_app_be.repository.FeedbackRepository feedbackRepository) {
        return args -> {
            int refreshed = feedbackRepository.refreshAllHotelRatings();
            if (refreshed > 0) {
                log.info("Recomputed the rating of {} branch(es) from their reviews", refreshed);
            }
        };
    }

    /** A password with no look-alike characters (0/O, 1/l/I), so it can be copied from a log by hand. */
    static String randomPassword(SecureRandom random) {
        StringBuilder out = new StringBuilder(GENERATED_LENGTH);
        for (int i = 0; i < GENERATED_LENGTH; i++) {
            out.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
        }
        return out.toString();
    }

    /** Usernames whose password is one of {@link #WELL_KNOWN_PASSWORDS}. Never returns or logs a password. */
    /** A bcrypt hash: "$2a$", "$2b$" or "$2y$", cost, salt and hash - 60 characters. */
    static boolean isBcrypt(String stored) {
        return stored != null && stored.length() == 60 && stored.matches("\\$2[aby]\\$\\d{2}\\$.{53}");
    }

    /**
     * Accounts whose stored password is not a bcrypt hash, with the password replaced by its hash (the returned
     * objects are changed; the caller saves them). Empty and missing passwords are left alone - there is nothing to
     * hash, and no login can match them anyway.
     */
    static List<Account> hashPlaintextPasswords(List<Account> accounts, PasswordEncoder encoder) {
        return accounts.stream()
                .filter(a -> a.getPassword() != null && !a.getPassword().isEmpty() && !isBcrypt(a.getPassword()))
                .peek(a -> a.setPassword(encoder.encode(a.getPassword())))
                .toList();
    }

    static List<String> onWellKnownPassword(List<Account> accounts, PasswordEncoder encoder) {
        return accounts.stream()
                .filter(account -> account.getPassword() != null)
                .filter(account -> WELL_KNOWN_PASSWORDS.stream()
                        .anyMatch(candidate -> encoder.matches(candidate, account.getPassword())))
                .map(Account::getUsername)
                .toList();
    }
}
