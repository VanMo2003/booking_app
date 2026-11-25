package com.vanmo.booking_app_be.websocket;

import java.util.Map;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;
import org.springframework.web.util.UriComponentsBuilder;

import com.vanmo.booking_app_be.config.CustomJwtDecoder;
import com.vanmo.booking_app_be.entity.Account;
import com.vanmo.booking_app_be.entity.enums.Role;
import com.vanmo.booking_app_be.repository.AccountRepository;

import lombok.RequiredArgsConstructor;

/**
 * Authenticates the WebSocket upgrade. The app first fetches a one-use ticket over authenticated REST
 * ({@code POST /ws/ticket}) and opens {@code /ws/chat?ticket=…}, so no access token ends up in a URL that ngrok or the
 * ingress writes down (see {@link ChatTicketStore}). {@code ?token=} and an {@code Authorization: Bearer} header still
 * work, so an app version from before the ticket keeps its chat; tokens go through {@link CustomJwtDecoder}, so
 * logged-out tokens are refused like everywhere else. Admins have no chat.
 */
@Component
@RequiredArgsConstructor
public class ChatHandshakeInterceptor implements HandshakeInterceptor {

    public static final String ACCOUNT_ID = "accountId";

    private final CustomJwtDecoder jwtDecoder;
    private final AccountRepository accountRepository;
    private final ChatTicketStore tickets;

    @Override
    public boolean beforeHandshake(
            ServerHttpRequest request,
            ServerHttpResponse response,
            WebSocketHandler wsHandler,
            Map<String, Object> attributes) {
        Account account = null;
        String ticket = query(request, "ticket");
        if (ticket != null) {
            String accountId = tickets.redeem(ticket);
            account = accountId == null
                    ? null
                    : accountRepository.findById(accountId).orElse(null);
        }
        String token = ticket == null ? token(request) : null;
        if (token != null) {
            try {
                Jwt jwt = jwtDecoder.decode(token);
                account = accountRepository.findByUsername(jwt.getSubject()).orElse(null);
            } catch (RuntimeException e) {
                account = null;
            }
        }
        if (account != null && account.isLockedOut()) {
            account = null;
        }
        if (account == null || account.getRole() == Role.ADMIN) {
            response.setStatusCode(account == null ? HttpStatus.UNAUTHORIZED : HttpStatus.FORBIDDEN);
            return false;
        }
        attributes.put(ACCOUNT_ID, account.getId());
        return true;
    }

    @Override
    public void afterHandshake(
            ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler wsHandler, Exception exception) {}

    private static String query(ServerHttpRequest request, String name) {
        String value = UriComponentsBuilder.fromUri(request.getURI())
                .build()
                .getQueryParams()
                .getFirst(name);
        return value == null || value.isBlank() ? null : value;
    }

    private static String token(ServerHttpRequest request) {
        String query = query(request, "token");
        if (query != null) {
            return query;
        }
        String header = request.getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
        if (header != null && header.startsWith("Bearer ")) {
            return header.substring(7);
        }
        return null;
    }
}
