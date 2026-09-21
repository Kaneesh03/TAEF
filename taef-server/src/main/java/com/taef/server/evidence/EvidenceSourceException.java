package com.taef.server.evidence;

public class EvidenceSourceException extends RuntimeException {

    public EvidenceSourceException(String message) {
        super(message);
    }

    public EvidenceSourceException(String message, Throwable cause) {
        super(message, cause);
    }
}
