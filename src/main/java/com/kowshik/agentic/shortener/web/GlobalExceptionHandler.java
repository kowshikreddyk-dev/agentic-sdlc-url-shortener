package com.kowshik.agentic.shortener.web;

import com.kowshik.agentic.shortener.dto.Dtos.ErrorResponse;
import com.kowshik.agentic.shortener.service.ShortenerExceptions.InvalidUrlException;
import com.kowshik.agentic.shortener.service.ShortenerExceptions.LinkExpiredException;
import com.kowshik.agentic.shortener.service.ShortenerExceptions.LinkNotFoundException;
import com.kowshik.agentic.shortener.service.ShortenerExceptions.RateLimitExceededException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.time.Instant;

/** Maps domain exceptions to consistent HTTP error contracts. */
@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(LinkNotFoundException.class)
    public ResponseEntity<ErrorResponse> notFound(LinkNotFoundException e) {
        return build(HttpStatus.NOT_FOUND, e.getMessage());
    }

    @ExceptionHandler(LinkExpiredException.class)
    public ResponseEntity<ErrorResponse> gone(LinkExpiredException e) {
        return build(HttpStatus.GONE, e.getMessage());
    }

    @ExceptionHandler({InvalidUrlException.class})
    public ResponseEntity<ErrorResponse> badRequest(RuntimeException e) {
        return build(HttpStatus.BAD_REQUEST, e.getMessage());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ErrorResponse> validation(MethodArgumentNotValidException e) {
        String msg = e.getBindingResult().getFieldErrors().stream()
                .map(f -> f.getField() + ": " + f.getDefaultMessage())
                .findFirst().orElse("validation failed");
        return build(HttpStatus.BAD_REQUEST, msg);
    }

    @ExceptionHandler(RateLimitExceededException.class)
    public ResponseEntity<ErrorResponse> rateLimited(RateLimitExceededException e) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header("Retry-After", "1")
                .body(new ErrorResponse(429, "Too Many Requests", e.getMessage(), Instant.now()));
    }

    private ResponseEntity<ErrorResponse> build(HttpStatus status, String message) {
        return ResponseEntity.status(status)
                .body(new ErrorResponse(status.value(), status.getReasonPhrase(), message, Instant.now()));
    }
}
