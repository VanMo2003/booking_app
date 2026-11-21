package com.vanmo.booking_app_be.websocket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

import com.vanmo.booking_app_be.exception.AppException;

/**
 * The chat socket used to be opened with the access token in its URL, which ngrok and the ingress write down. A
 * ticket replaces it: short-lived and good for one socket.
 */
class ChatTicketStoreTest {

    private final AtomicLong now = new AtomicLong(1_000_000L);
    private final ChatTicketStore store = new ChatTicketStore(now::get);

    @Test
    void aTicketOpensOneSocketForItsAccount() {
        String ticket = store.issue("acc-1");

        assertThat(store.redeem(ticket)).isEqualTo("acc-1");
    }

    @Test
    void aTicketCannotBeUsedTwice() {
        // A copy of the URL in a proxy log is worth nothing once the app has connected.
        String ticket = store.issue("acc-1");
        store.redeem(ticket);

        assertThat(store.redeem(ticket)).isNull();
    }

    @Test
    void aTicketExpiresAfterOneMinute() {
        String ticket = store.issue("acc-1");
        now.addAndGet(ChatTicketStore.TTL.toMillis());

        assertThat(store.redeem(ticket)).isNull();
    }

    @Test
    void anUnknownOrBlankTicketOpensNothing() {
        assertThat(store.redeem("made-up")).isNull();
        assertThat(store.redeem("")).isNull();
        assertThat(store.redeem(null)).isNull();
    }

    @Test
    void ticketsAreUnguessableAndSafeInAUrl() {
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 500; i++) {
            String ticket = store.issue("acc-1");
            // 32 random bytes, URL-safe base64 without padding: 43 characters, nothing to escape.
            assertThat(ticket).hasSize(43).matches("[A-Za-z0-9_-]+");
            seen.add(ticket);
        }
        assertThat(seen).hasSize(500);
    }

    @Test
    void theStoreIsBoundedAndFreesExpiredTicketsWhenFull() {
        for (int i = 0; i < ChatTicketStore.MAX_TICKETS; i++) {
            store.issue("acc-" + i);
        }
        assertThatThrownBy(() -> store.issue("one-more")).isInstanceOf(AppException.class);

        now.addAndGet(ChatTicketStore.TTL.toMillis());
        store.issue("after-expiry");

        assertThat(store.size()).isEqualTo(1);
    }
}
