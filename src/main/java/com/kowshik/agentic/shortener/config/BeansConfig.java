package com.kowshik.agentic.shortener.config;

import com.kowshik.agentic.shortener.service.TokenBucketRateLimiter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

@Configuration
public class BeansConfig {

    /** Injectable clock so time-dependent logic (expiry) is deterministic in tests. */
    @Bean
    public Clock clock() { return Clock.systemUTC(); }

    @Bean
    public TokenBucketRateLimiter rateLimiter(AppProperties props) {
        return new TokenBucketRateLimiter(props.rateLimitCapacity(), props.rateLimitRefillPerSecond());
    }
}
