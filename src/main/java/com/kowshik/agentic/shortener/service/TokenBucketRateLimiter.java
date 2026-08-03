package com.kowshik.agentic.shortener.service;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Per-client token-bucket rate limiter for the write path. Chosen over a fixed window
 * because it allows short bursts up to capacity while enforcing a sustained rate,
 * which matches how API clients actually behave.
 */
public class TokenBucketRateLimiter {

    private static final class Bucket {
        double tokens;
        long lastRefillNanos;
    }

    private final int capacity;
    private final double refillPerSecond;
    private final Map<String, Bucket> buckets = new ConcurrentHashMap<>();

    public TokenBucketRateLimiter(int capacity, double refillPerSecond) {
        this.capacity = capacity;
        this.refillPerSecond = refillPerSecond;
    }

    /** @return true if the request is admitted for the given client key. */
    public boolean tryAcquire(String clientKey) {
        Bucket b = buckets.computeIfAbsent(clientKey, k -> {
            Bucket nb = new Bucket();
            nb.tokens = capacity;
            nb.lastRefillNanos = System.nanoTime();
            return nb;
        });
        synchronized (b) {
            long now = System.nanoTime();
            double elapsedSec = (now - b.lastRefillNanos) / 1_000_000_000.0;
            b.tokens = Math.min(capacity, b.tokens + elapsedSec * refillPerSecond);
            b.lastRefillNanos = now;
            if (b.tokens >= 1.0) {
                b.tokens -= 1.0;
                return true;
            }
            return false;
        }
    }
}
