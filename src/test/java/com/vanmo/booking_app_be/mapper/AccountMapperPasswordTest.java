package com.vanmo.booking_app_be.mapper;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.vanmo.booking_app_be.dto.request.AccountUpdateRequest;
import com.vanmo.booking_app_be.entity.Account;

/**
 * The generated updateEntity used to copy req.password onto the account as is: a changed password was stored in
 * plaintext, and the account could no longer log in because bcrypt never matches plaintext. The service hashes it
 * now; the mapper must leave the field alone.
 */
class AccountMapperPasswordTest {

    private final AccountMapper mapper = new AccountMapperImpl();

    @Test
    void updateEntityNeverWritesThePassword() {
        String hash = "$2a$10$abcdefghijklmnopqrstuuJ0cVYvYp3Jx8Ny6bTqWlCq5pZf3xH7u";
        Account account = Account.builder().username("hotel1").password(hash).build();
        AccountUpdateRequest req = new AccountUpdateRequest();
        req.setPassword("my-new-password");

        mapper.updateEntity(account, req);

        assertThat(account.getPassword()).isEqualTo(hash).isNotEqualTo("my-new-password");
    }
}
