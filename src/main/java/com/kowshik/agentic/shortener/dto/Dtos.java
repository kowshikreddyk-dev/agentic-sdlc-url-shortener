package com.kowshik.agentic.shortener.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;

import java.time.Instant;

/** API request/response contracts (versioned under /api/v1). */
public final class Dtos {

    private Dtos() {}

    public record CreateLinkRequest(
            @NotBlank(message = "url is required") String url,
            @Min(value = 0, message = "ttlSeconds must be >= 0") Long ttlSeconds) {}

    public record LinkResponse(String code, String shortUrl, String longUrl,
                               Instant createdAt, Instant expiresAt) {}

    public record AnalyticsResponse(String code, String longUrl, long totalClicks,
                                    Instant createdAt, Instant expiresAt, Instant lastClickAt,
                                    boolean expired) {}

    public record ErrorResponse(int status, String error, String message, Instant timestamp) {}
}
