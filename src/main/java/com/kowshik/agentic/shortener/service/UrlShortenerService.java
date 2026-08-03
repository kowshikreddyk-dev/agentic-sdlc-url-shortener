package com.kowshik.agentic.shortener.service;

import com.kowshik.agentic.shortener.model.UrlMapping;
import com.kowshik.agentic.shortener.repo.UrlMappingRepository;
import com.kowshik.agentic.shortener.service.ShortenerExceptions.InvalidUrlException;
import com.kowshik.agentic.shortener.service.ShortenerExceptions.LinkExpiredException;
import com.kowshik.agentic.shortener.service.ShortenerExceptions.LinkNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;

/**
 * Core domain service. Short codes are derived from the DB-generated sequence id via Base62
 * with a fixed offset, guaranteeing uniqueness without collision retries and keeping codes
 * short (offset makes the minimum code length 5 chars so codes don't look enumerable-from-1).
 */
@Service
public class UrlShortenerService {

    /** Offset so codes are always 6 chars and the keyspace does not begin at "1". */
    static final long ID_OFFSET = 916_132_832L; // 62^5

    private static final Set<String> ALLOWED_SCHEMES = Set.of("http", "https");
    private static final int MAX_URL_LENGTH = 2048;

    private final UrlMappingRepository repository;
    private final Clock clock;

    public UrlShortenerService(UrlMappingRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    @Transactional
    public UrlMapping createShortLink(String longUrl, Long ttlSeconds) {
        validateUrl(longUrl);
        Instant now = clock.instant();
        Instant expiresAt = (ttlSeconds == null || ttlSeconds <= 0)
                ? null : now.plus(Duration.ofSeconds(ttlSeconds));
        UrlMapping mapping = repository.save(new UrlMapping(longUrl, now, expiresAt));
        mapping.setShortCode(Base62.encode(mapping.getId() + ID_OFFSET));
        return repository.save(mapping);
    }

    /** Resolve for redirect: registers the click. Expired links are 410 Gone, not 404. */
    @Transactional
    public UrlMapping resolveAndRecordClick(String code) {
        UrlMapping mapping = repository.findByShortCode(code)
                .orElseThrow(() -> new LinkNotFoundException(code));
        Instant now = clock.instant();
        if (mapping.isExpired(now)) throw new LinkExpiredException(code);
        mapping.registerClick(now);
        return repository.save(mapping);
    }

    /** Metadata / analytics lookup: does not count as a click. */
    @Transactional(readOnly = true)
    public UrlMapping lookup(String code) {
        return repository.findByShortCode(code)
                .orElseThrow(() -> new LinkNotFoundException(code));
    }

    private void validateUrl(String url) {
        if (url == null || url.isBlank()) throw new InvalidUrlException("url must not be blank");
        if (url.length() > MAX_URL_LENGTH) throw new InvalidUrlException("url exceeds max length " + MAX_URL_LENGTH);
        final URI uri;
        try {
            uri = URI.create(url.trim());
        } catch (IllegalArgumentException e) {
            throw new InvalidUrlException("url is not a valid URI");
        }
        if (uri.getScheme() == null || !ALLOWED_SCHEMES.contains(uri.getScheme().toLowerCase()))
            throw new InvalidUrlException("only http/https URLs are allowed");
        if (uri.getHost() == null || uri.getHost().isBlank())
            throw new InvalidUrlException("url must include a host");
    }
}
