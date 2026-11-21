package com.vanmo.booking_app_be.websocket;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.vanmo.booking_app_be.exception.AppException;
import com.vanmo.booking_app_be.exception.ErrorCode;

/**
 * One-use tickets for opening the chat WebSocket.
 *
 * <p>A browser cannot set headers on a WebSocket, so the socket used to be opened with the access token in the URL
 * ({@code /ws/chat?token=…}). URLs are what proxies write down: ngrok keeps every request line in its dashboard and
 * the ingress logs them, so each chat connection left a token good for 10 hours with a third party. A ticket is
 * fetched over plain authenticated REST and is what goes in the URL instead - random, valid for {@link #TTL}, and
 * gone the moment it is used, so a copy in a log opens nothing.
 *
 * <p>In memory and single instance, like the chat socket registry it feeds.
 */
@Component
public class ChatTicketStore {

    public static final Duration TTL = Duration.ofSeconds(60);

    /** Tickets are only issued to signed-in callers, but the map must still not grow without bound. */
    static final int MAX_TICKETS = 5_000;

    private record Ticket(String accountId, long expiresAt) {}

    private final Map<String, Ticket> tickets = new ConcurrentHashMap<>();
    private final SecureRandom random = new SecureRandom();
    private final LongSupplier clock;

    @Autowired
    public ChatTicketStore() {
        this(System::currentTimeMillis);
    }

    ChatTicketStore(LongSupplier clock) {
        this.clock = clock;
    }

    public String issue(String accountId) {
        long now = clock.getAsLong();
        if (tickets.size() >= MAX_TICKETS) {
            tickets.values().removeIf(t -> t.expiresAt() <= now);
            if (tickets.size() >= MAX_TICKETS) {
                throw new AppException(ErrorCode.TOO_MANY_REQUESTS);
            }
        }
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String ticket = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        tickets.put(ticket, new Ticket(accountId, now + TTL.toMillis()));
        return ticket;
    }

    /** The account the ticket was issued to, or null when it is unknown, used already, or expired. */
    public String redeem(String ticket) {
        if (ticket == null || ticket.isBlank()) {
            return null;
        }
        // remove, not get: a ticket opens at most one socket, so a copy left in a log opens nothing.
        Ticket found = tickets.remove(ticket);
        if (found == null || found.expiresAt() <= clock.getAsLong()) {
            return null;
        }
        return found.accountId();
    }

    int size() {
        return tickets.size();
    }
}
