package com.kowshik.agentic.shortener.service;

/** Domain exceptions mapped to HTTP semantics by the web layer. */
public final class ShortenerExceptions {

    private ShortenerExceptions() {}

    public static class LinkNotFoundException extends RuntimeException {
        public LinkNotFoundException(String code) { super("no link found for code: " + code); }
    }

    public static class LinkExpiredException extends RuntimeException {
        public LinkExpiredException(String code) { super("link has expired: " + code); }
    }

    public static class InvalidUrlException extends RuntimeException {
        public InvalidUrlException(String reason) { super(reason); }
    }

    public static class RateLimitExceededException extends RuntimeException {
        public RateLimitExceededException() { super("rate limit exceeded — retry later"); }
    }
}
