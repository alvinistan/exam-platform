package com.leenex.exam.knowledge.ai;

/**
 * A provider call that failed. The message is safe to show an admin: it never contains the API key or the text sent.
 * {@link #retryable()} is true for problems that may pass (rate limit or used-up free quota, provider outage, timeout).
 */
public class AiCallException extends Exception {

    public enum Kind {
        RATE_LIMITED, AUTH, BAD_REQUEST, NOT_FOUND, PROVIDER_ERROR, TIMEOUT, BAD_RESPONSE
    }

    private final Kind kind;

    public AiCallException(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }

    public boolean retryable() {
        return kind == Kind.RATE_LIMITED || kind == Kind.PROVIDER_ERROR || kind == Kind.TIMEOUT;
    }
}
