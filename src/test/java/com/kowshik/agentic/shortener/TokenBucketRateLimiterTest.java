package com.kowshik.agentic.shortener;

import com.kowshik.agentic.shortener.service.TokenBucketRateLimiter;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TokenBucketRateLimiterTest {

    @Test
    void admitsBurstUpToCapacityThenRejects() {
        TokenBucketRateLimiter rl = new TokenBucketRateLimiter(3, 0.0001); // effectively no refill
        int admitted = 0;
        for (int i = 0; i < 10; i++) if (rl.tryAcquire("client-a")) admitted++;
        assertEquals(3, admitted);
    }

    @Test
    void refillsOverTime() throws InterruptedException {
        TokenBucketRateLimiter rl = new TokenBucketRateLimiter(1, 10.0); // 10 tokens/sec
        assertTrue(rl.tryAcquire("c"));
        Thread.sleep(200); // ~2 tokens refilled, capped at capacity 1
        assertTrue(rl.tryAcquire("c"));
    }

    @Test
    void clientsHaveIndependentBuckets() {
        TokenBucketRateLimiter rl = new TokenBucketRateLimiter(1, 0.0001);
        assertTrue(rl.tryAcquire("a"));
        assertTrue(rl.tryAcquire("b"));
    }
}
