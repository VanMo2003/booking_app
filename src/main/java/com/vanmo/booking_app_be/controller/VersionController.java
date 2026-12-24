package com.vanmo.booking_app_be.controller;

import java.time.Instant;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.vanmo.booking_app_be.dto.common.ApiResponse;

/**
 * Which build is answering. {@code APP_VERSION} is the short commit SHA, baked into the image by the CI build
 * ({@code GIT_SHA} build arg in the Dockerfile); a local run says "dev".
 *
 * <p>Without this there is no way to tell from outside whether a deploy actually landed: Argo CD can report
 * "Synced" while a pod is still crash-looping on the old image, and the API itself looks the same either way.
 */
@RestController
@RequestMapping("/version")
public class VersionController {

    public record VersionResponse(String version, Instant startedAt) {}

    private final VersionResponse response;

    public VersionController(@Value("${APP_VERSION:dev}") String version) {
        this.response = new VersionResponse(version, Instant.now());
    }

    @GetMapping
    public ApiResponse<VersionResponse> version() {
        return ApiResponse.ok(response);
    }
}
