package com.kowshik.agentic.shortener.web;

import com.kowshik.agentic.shortener.config.AppProperties;
import com.kowshik.agentic.shortener.dto.Dtos.CreateLinkRequest;
import com.kowshik.agentic.shortener.dto.Dtos.LinkResponse;
import com.kowshik.agentic.shortener.model.UrlMapping;
import com.kowshik.agentic.shortener.service.ShortenerExceptions.RateLimitExceededException;
import com.kowshik.agentic.shortener.service.TokenBucketRateLimiter;
import com.kowshik.agentic.shortener.service.UrlShortenerService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;

@RestController
public class UrlController {

    private final UrlShortenerService service;
    private final TokenBucketRateLimiter rateLimiter;
    private final AppProperties props;

    public UrlController(UrlShortenerService service, TokenBucketRateLimiter rateLimiter, AppProperties props) {
        this.service = service;
        this.rateLimiter = rateLimiter;
        this.props = props;
    }

    /** Create a short link. Write path is rate-limited per client IP. */
    @PostMapping("/api/v1/links")
    public ResponseEntity<LinkResponse> create(@Valid @RequestBody CreateLinkRequest request,
                                               HttpServletRequest http) {
        if (!rateLimiter.tryAcquire(clientKey(http))) throw new RateLimitExceededException();
        UrlMapping m = service.createShortLink(request.url(), request.ttlSeconds());
        return ResponseEntity.status(HttpStatus.CREATED).body(toResponse(m));
    }

    /** Link metadata (no click recorded). */
    @GetMapping("/api/v1/links/{code}")
    public LinkResponse metadata(@PathVariable String code) {
        return toResponse(service.lookup(code));
    }

    /** Redirect endpoint — the hot read path. */
    @GetMapping("/r/{code}")
    public ResponseEntity<Void> redirect(@PathVariable String code) {
        UrlMapping m = service.resolveAndRecordClick(code);
        return ResponseEntity.status(HttpStatus.FOUND).location(URI.create(m.getLongUrl())).build();
    }

    private LinkResponse toResponse(UrlMapping m) {
        return new LinkResponse(m.getShortCode(), props.baseUrl() + "/r/" + m.getShortCode(),
                m.getLongUrl(), m.getCreatedAt(), m.getExpiresAt());
    }

    private String clientKey(HttpServletRequest http) {
        String xff = http.getHeader("X-Forwarded-For");
        return (xff != null && !xff.isBlank()) ? xff.split(",")[0].trim() : http.getRemoteAddr();
    }
}
