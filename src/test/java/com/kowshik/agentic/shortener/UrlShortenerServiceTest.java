package com.kowshik.agentic.shortener;

import com.kowshik.agentic.shortener.model.UrlMapping;
import com.kowshik.agentic.shortener.repo.UrlMappingRepository;
import com.kowshik.agentic.shortener.service.ShortenerExceptions.InvalidUrlException;
import com.kowshik.agentic.shortener.service.ShortenerExceptions.LinkExpiredException;
import com.kowshik.agentic.shortener.service.ShortenerExceptions.LinkNotFoundException;
import com.kowshik.agentic.shortener.service.UrlShortenerService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class UrlShortenerServiceTest {

    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    private UrlMappingRepository repo;
    private UrlShortenerService service;
    private final AtomicLong idSeq = new AtomicLong(1);

    @BeforeEach
    void setUp() {
        repo = mock(UrlMappingRepository.class);
        // Simulate JPA identity assignment on first save.
        when(repo.save(any(UrlMapping.class))).thenAnswer(inv -> {
            UrlMapping m = inv.getArgument(0);
            if (m.getId() == null) setId(m, idSeq.getAndIncrement());
            return m;
        });
        service = new UrlShortenerService(repo, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void createsLinkWithDeterministicBase62Code() {
        UrlMapping m = service.createShortLink("https://example.com/a", null);
        assertNotNull(m.getShortCode());
        assertEquals(6, m.getShortCode().length());
        assertNull(m.getExpiresAt());
        assertEquals(NOW, m.getCreatedAt());
    }

    @Test
    void appliesTtlWhenProvided() {
        UrlMapping m = service.createShortLink("https://example.com/a", 3600L);
        assertEquals(NOW.plusSeconds(3600), m.getExpiresAt());
    }

    @Test
    void rejectsInvalidUrls() {
        assertThrows(InvalidUrlException.class, () -> service.createShortLink("   ", null));
        assertThrows(InvalidUrlException.class, () -> service.createShortLink("ftp://example.com", null));
        assertThrows(InvalidUrlException.class, () -> service.createShortLink("not a url", null));
        assertThrows(InvalidUrlException.class, () -> service.createShortLink("https://", null));
        assertThrows(InvalidUrlException.class, () -> service.createShortLink("https://x/" + "a".repeat(2100), null));
    }

    @Test
    void resolveRecordsClickAndReturnsMapping() {
        UrlMapping m = new UrlMapping("https://example.com/a", NOW, null);
        when(repo.findByShortCode(eq("abc123"))).thenReturn(Optional.of(m));
        UrlMapping resolved = service.resolveAndRecordClick("abc123");
        assertEquals(1, resolved.getClickCount());
        assertEquals(NOW, resolved.getLastClickAt());
    }

    @Test
    void resolveUnknownCodeThrowsNotFound() {
        when(repo.findByShortCode(any())).thenReturn(Optional.empty());
        assertThrows(LinkNotFoundException.class, () -> service.resolveAndRecordClick("nope"));
    }

    @Test
    void resolveExpiredLinkThrowsGoneAndDoesNotCount() {
        UrlMapping m = new UrlMapping("https://example.com/a", NOW.minusSeconds(100), NOW.minusSeconds(1));
        when(repo.findByShortCode(eq("old"))).thenReturn(Optional.of(m));
        assertThrows(LinkExpiredException.class, () -> service.resolveAndRecordClick("old"));
        assertEquals(0, m.getClickCount());
    }

    private static void setId(UrlMapping m, long id) {
        try {
            Field f = UrlMapping.class.getDeclaredField("id");
            f.setAccessible(true);
            f.set(m, id);
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(e);
        }
    }
}
