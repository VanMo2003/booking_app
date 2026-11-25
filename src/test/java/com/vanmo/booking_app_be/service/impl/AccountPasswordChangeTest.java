package com.vanmo.booking_app_be.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.vanmo.booking_app_be.dto.request.AccountUpdateRequest;
import com.vanmo.booking_app_be.entity.Account;
import com.vanmo.booking_app_be.entity.enums.Role;
import com.vanmo.booking_app_be.mapper.AccountMapperImpl;
import com.vanmo.booking_app_be.repository.AccountRepository;
import com.vanmo.booking_app_be.repository.DeviceTokenRepository;
import com.vanmo.booking_app_be.repository.NotificationRepository;
import com.vanmo.booking_app_be.security.AccessGuard;

/**
 * Changing a password used to store the new one in plaintext: readable in the accounts table, and the holder was
 * locked out at the next login, because bcrypt never matches a plaintext value. The real generated mapper and a real
 * bcrypt encoder are used, so this is the path the API runs.
 */
class AccountPasswordChangeTest {

    private final PasswordEncoder bcrypt = new BCryptPasswordEncoder(4);
    private final AccountRepository accounts = mock(AccountRepository.class);
    private final AccessGuard guard = mock(AccessGuard.class);
    private final AccountServiceImpl service = new AccountServiceImpl(
            accounts,
            mock(NotificationRepository.class),
            mock(DeviceTokenRepository.class),
            new AccountMapperImpl(),
            bcrypt,
            guard,
            new com.vanmo.booking_app_be.security.RequestRateLimiter());

    @Test
    void theNewPasswordIsStoredHashedAndLogsIn() {
        Account me = Account.builder()
                .id("acc-1")
                .username("hotel1")
                .password(bcrypt.encode("old-password"))
                .role(Role.HOTEL_OWNER)
                .status(true)
                .build();
        when(guard.currentAccount()).thenReturn(me);
        when(accounts.findById("acc-1")).thenReturn(Optional.of(me));
        when(accounts.save(any(Account.class))).thenAnswer(inv -> inv.getArgument(0));

        AccountUpdateRequest req = new AccountUpdateRequest();
        req.setPassword("new-strong-password");
        req.setCurrentPassword("old-password");
        service.update("acc-1", req);

        assertThat(me.getPassword()).isNotEqualTo("new-strong-password").startsWith("$2");
        // What AuthenticationServiceImpl does at the next login.
        assertThat(bcrypt.matches("new-strong-password", me.getPassword())).isTrue();
        assertThat(bcrypt.matches("old-password", me.getPassword())).isFalse();
    }

    @Test
    void anUpdateWithoutAPasswordKeepsTheOldHash() {
        String oldHash = bcrypt.encode("old-password");
        Account me = Account.builder()
                .id("acc-1")
                .username("hotel1")
                .password(oldHash)
                .role(Role.HOTEL_OWNER)
                .status(true)
                .build();
        when(guard.currentAccount()).thenReturn(me);
        when(accounts.findById("acc-1")).thenReturn(Optional.of(me));
        when(accounts.save(any(Account.class))).thenAnswer(inv -> inv.getArgument(0));

        service.update("acc-1", new AccountUpdateRequest());

        assertThat(me.getPassword()).isEqualTo(oldHash);
    }

    @Test
    void aSessionAloneCannotSetANewPassword() {
        String oldHash = bcrypt.encode("old-password");
        Account me = Account.builder()
                .id("acc-1")
                .username("hotel1")
                .password(oldHash)
                .role(Role.HOTEL_OWNER)
                .build();
        when(guard.currentAccount()).thenReturn(me);
        when(accounts.findById("acc-1")).thenReturn(Optional.of(me));

        AccountUpdateRequest missing = new AccountUpdateRequest();
        missing.setPassword("new-strong-password");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.update("acc-1", missing))
                .isInstanceOf(com.vanmo.booking_app_be.exception.AppException.class);

        AccountUpdateRequest wrong = new AccountUpdateRequest();
        wrong.setPassword("new-strong-password");
        wrong.setCurrentPassword("a-guess");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.update("acc-1", wrong))
                .isInstanceOf(com.vanmo.booking_app_be.exception.AppException.class);

        assertThat(me.getPassword()).isEqualTo(oldHash);
    }

    @Test
    void guessingTheCurrentPasswordIsThrottled() {
        Account me = Account.builder()
                .id("acc-2")
                .username("hotel2")
                .password(bcrypt.encode("old-password"))
                .role(Role.HOTEL_OWNER)
                .build();
        when(guard.currentAccount()).thenReturn(me);
        when(accounts.findById("acc-2")).thenReturn(Optional.of(me));
        AccountUpdateRequest wrong = new AccountUpdateRequest();
        wrong.setPassword("new-strong-password");
        wrong.setCurrentPassword("a-guess");

        for (int i = 0; i < AccountServiceImpl.WRONG_CURRENT_PASSWORD_PER_HOUR; i++) {
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.update("acc-2", wrong))
                    .extracting(e -> ((com.vanmo.booking_app_be.exception.AppException) e).getErrorCode())
                    .isEqualTo(com.vanmo.booking_app_be.exception.ErrorCode.INCORRECT_ACCOUNT_OR_PASSWORD);
        }
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.update("acc-2", wrong))
                .extracting(e -> ((com.vanmo.booking_app_be.exception.AppException) e).getErrorCode())
                .isEqualTo(com.vanmo.booking_app_be.exception.ErrorCode.TOO_MANY_REQUESTS);
    }
}
