package com.vanmo.booking_app_be.controller;

import java.security.Principal;
import java.util.Map;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.vanmo.booking_app_be.dto.common.ApiResponse;
import com.vanmo.booking_app_be.entity.Account;
import com.vanmo.booking_app_be.entity.enums.Role;
import com.vanmo.booking_app_be.exception.AppException;
import com.vanmo.booking_app_be.exception.ErrorCode;
import com.vanmo.booking_app_be.repository.AccountRepository;
import com.vanmo.booking_app_be.websocket.ChatTicketStore;

import lombok.RequiredArgsConstructor;

/**
 * {@code POST /ws/ticket}: a one-use ticket for opening {@code /ws/chat}, fetched with the ordinary Authorization
 * header so the access token never has to go in the socket's URL. Not public - it sits outside
 * {@code PUBLIC_ENDPOINT_POST}, so only a signed-in caller gets here.
 */
@RestController
@RequestMapping("/ws")
@RequiredArgsConstructor
public class ChatTicketController {

    private final ChatTicketStore tickets;
    private final AccountRepository accountRepository;

    @PostMapping("/ticket")
    public ApiResponse<Map<String, Object>> ticket(Principal principal) {
        Account account = accountRepository
                .findByUsername(principal.getName())
                .orElseThrow(() -> new AppException(ErrorCode.UN_AUTHENTICATED));
        if (account.isLockedOut()) {
            throw new AppException(ErrorCode.ACCOUNT_LOCKED);
        }
        // Same rule as the handshake itself: chats are private, admins have none.
        if (account.getRole() == Role.ADMIN) {
            throw new AppException(ErrorCode.UN_AUTHORIZED);
        }
        return ApiResponse.ok(Map.of(
                "ticket", tickets.issue(account.getId()),
                "expiresInSeconds", ChatTicketStore.TTL.toSeconds()));
    }
}
