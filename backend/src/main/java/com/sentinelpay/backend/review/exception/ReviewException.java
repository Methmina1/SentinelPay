package com.sentinelpay.backend.review.exception;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * Review-specific errors. Extends ResponseStatusException so the existing
 * ApiExceptionHandler renders a safe, structured error response without
 * leaking SQL or stack traces.
 */
public class ReviewException extends ResponseStatusException {

    private ReviewException(HttpStatus status, String reason) {
        super(status, reason);
    }

    public static ReviewException notFound(String reason) {
        return new ReviewException(HttpStatus.NOT_FOUND, reason);
    }

    public static ReviewException conflict(String reason) {
        return new ReviewException(HttpStatus.CONFLICT, reason);
    }

    public static ReviewException badRequest(String reason) {
        return new ReviewException(HttpStatus.BAD_REQUEST, reason);
    }
}
