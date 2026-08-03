package com.kowshik.agentic.shortener.web;

import com.kowshik.agentic.shortener.dto.Dtos.AnalyticsResponse;
import com.kowshik.agentic.shortener.model.UrlMapping;
import com.kowshik.agentic.shortener.service.UrlShortenerService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;

@RestController
public class AnalyticsController {

    private final UrlShortenerService service;
    private final Clock clock;

    public AnalyticsController(UrlShortenerService service, Clock clock) {
        this.service = service;
        this.clock = clock;
    }

    @GetMapping("/api/v1/analytics/{code}")
    public AnalyticsResponse analytics(@PathVariable String code) {
        UrlMapping m = service.lookup(code);
        return new AnalyticsResponse(m.getShortCode(), m.getLongUrl(), m.getClickCount(),
                m.getCreatedAt(), m.getExpiresAt(), m.getLastClickAt(), m.isExpired(clock.instant()));
    }
}
