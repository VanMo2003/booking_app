package com.vanmo.booking_app_be.controller;

import java.time.Duration;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;

import com.vanmo.booking_app_be.dto.common.ApiResponse;
import com.vanmo.booking_app_be.dto.request.OwnerRegistrationRequest;
import com.vanmo.booking_app_be.dto.request.OwnerRejectRequest;
import com.vanmo.booking_app_be.dto.request.OwnerResubmitRequest;
import com.vanmo.booking_app_be.dto.response.ListHotelChainResponse;
import com.vanmo.booking_app_be.dto.response.PageResponse;
import com.vanmo.booking_app_be.entity.enums.ApprovalStatus;
import com.vanmo.booking_app_be.exception.ErrorCode;
import com.vanmo.booking_app_be.security.RequestRateLimiter;
import com.vanmo.booking_app_be.service.OwnerRegistrationService;

import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/owner-registrations")
@RequiredArgsConstructor
public class OwnerRegistrationController {

    private final OwnerRegistrationService ownerRegistrationService;
    private final RequestRateLimiter rateLimiter;

    @Value("${app.signup.owners-per-hour:10}")
    private int ownersPerHour;

    /**
     * Public sign-up: creates the HOTEL_OWNER account and its hotel chain, waiting for an admin's review. Capped per
     * client address: each registration also notifies every admin, so an unlimited loop flooded their inbox too.
     */
    @PostMapping
    public ApiResponse<ListHotelChainResponse> register(
            @Valid @RequestBody OwnerRegistrationRequest req, HttpServletRequest http) {
        rateLimiter.check(
                "owner-signup:" + http.getRemoteAddr(),
                ownersPerHour,
                Duration.ofHours(1),
                ErrorCode.TOO_MANY_REQUESTS);
        return ApiResponse.ok(ownerRegistrationService.register(req));
    }

    @GetMapping("/me")
    public ApiResponse<ListHotelChainResponse> getMine() {
        return ApiResponse.ok(ownerRegistrationService.getMine());
    }

    @PutMapping("/me")
    public ApiResponse<ListHotelChainResponse> resubmit(@Valid @RequestBody OwnerResubmitRequest req) {
        return ApiResponse.ok(ownerRegistrationService.resubmit(req));
    }

    @GetMapping
    public ApiResponse<PageResponse<ListHotelChainResponse>> getAll(
            @RequestParam(required = false) ApprovalStatus status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size) {
        return ApiResponse.ok(ownerRegistrationService.getAll(status, page, size));
    }

    @GetMapping("/{id}")
    public ApiResponse<ListHotelChainResponse> getById(@PathVariable Long id) {
        return ApiResponse.ok(ownerRegistrationService.getById(id));
    }

    @PutMapping("/{id}/approve")
    public ApiResponse<ListHotelChainResponse> approve(@PathVariable Long id) {
        return ApiResponse.ok(ownerRegistrationService.approve(id));
    }

    @PutMapping("/{id}/reject")
    public ApiResponse<ListHotelChainResponse> reject(
            @PathVariable Long id, @Valid @RequestBody OwnerRejectRequest req) {
        return ApiResponse.ok(ownerRegistrationService.reject(id, req));
    }
}
