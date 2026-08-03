package com.kowshik.agentic.shortener.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Externalised service configuration (12-factor); see application.yml. */
@ConfigurationProperties(prefix = "shortener")
public record AppProperties(
        String baseUrl,
        int rateLimitCapacity,
        double rateLimitRefillPerSecond
) {
    public AppProperties {
        if (baseUrl == null || baseUrl.isBlank()) baseUrl = "http://localhost:8080";
        if (rateLimitCapacity <= 0) rateLimitCapacity = 10;
        if (rateLimitRefillPerSecond <= 0) rateLimitRefillPerSecond = 5.0;
    }
}
