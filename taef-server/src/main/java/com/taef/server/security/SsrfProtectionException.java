package com.taef.server.security;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * Thrown when a participant URL violates SSRF security policies.
 * Automatically maps to HTTP 400 Bad Request.
 */
@ResponseStatus(HttpStatus.BAD_REQUEST)
public class SsrfProtectionException extends RuntimeException {

    public SsrfProtectionException(String message) {
        super(message);
    }

    public SsrfProtectionException(String message, Throwable cause) {
        super(message, cause);
    }
}
