package com.taef.client;

/**
 * Thrown by {@link TaefMiddlewareClient} when an API call to TAEF recovery middleware fails.
 */
public class TaefClientException extends RuntimeException {

    private final int statusCode;
    private final String responseBody;

    public TaefClientException(int statusCode, String message, String responseBody) {
        super(String.format("TAEF API error (%d): %s", statusCode, message));
        this.statusCode = statusCode;
        this.responseBody = responseBody;
    }

    public TaefClientException(String message, Throwable cause) {
        super(message, cause);
        this.statusCode = 0;
        this.responseBody = null;
    }

    public int getStatusCode() {
        return statusCode;
    }

    public String getResponseBody() {
        return responseBody;
    }
}

