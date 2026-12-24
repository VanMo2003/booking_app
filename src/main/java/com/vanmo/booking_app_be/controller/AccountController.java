package com.vanmo.booking_app_be.controller;

import java.security.Principal;
import java.time.Duration;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;

import com.vanmo.booking_app_be.dto.common.ApiResponse;
import com.vanmo.booking_app_be.dto.request.AccountCreateRequest;
import com.vanmo.booking_app_be.dto.request.AccountUpdateRequest;
import com.vanmo.booking_app_be.dto.response.AccountResponse;
import com.vanmo.booking_app_be.dto.response.PageResponse;
import com.vanmo.booking_app_be.exception.ErrorCode;
import com.vanmo.booking_app_be.security.RequestRateLimiter;
import com.vanmo.booking_app_be.service.AccountService;

import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/accounts")
@RequiredArgsConstructor
public class AccountController {

    private final AccountService accountService;
    private final RequestRateLimiter rateLimiter;

    @Value("${app.signup.accounts-per-hour:30}")
    private int signupsPerHour;

    /**
     * Public for customer self-sign-up. Anonymous calls are capped per client address: without it a script could
     * create accounts without end. A signed-in caller (an owner adding a manager) is not counted.
     */
    @PostMapping
    public ApiResponse<AccountResponse> create(
            @Valid @RequestBody AccountCreateRequest req, Principal principal, HttpServletRequest http) {
        if (principal == null) {
            rateLimiter.check(
                    "signup:" + http.getRemoteAddr(), signupsPerHour, Duration.ofHours(1), ErrorCode.TOO_MANY_REQUESTS);
        }
        return ApiResponse.ok(accountService.create(req));
    }

    @PutMapping("/{id}")
    public ApiResponse<AccountResponse> update(@PathVariable String id, @Valid @RequestBody AccountUpdateRequest req) {
        return ApiResponse.ok(accountService.update(id, req));
    }

    @GetMapping("/{id}")
    public ApiResponse<AccountResponse> getById(@PathVariable String id) {
        return ApiResponse.ok(accountService.getById(id));
    }

    @GetMapping
    public ApiResponse<PageResponse<AccountResponse>> getAll(
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "10") int size) {
        return ApiResponse.ok(accountService.getAll(page, size));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable String id) {
        accountService.delete(id);
        return ApiResponse.ok(null);
    }
}
