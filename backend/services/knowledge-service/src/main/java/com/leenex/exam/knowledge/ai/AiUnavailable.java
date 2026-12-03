package com.leenex.exam.knowledge.ai;

/**
 * An AI call that wasn't made: no model is chosen for the task, the provider's key isn't set, the model has no
 * price, or the budget doesn't allow it. The message says what to change. A job that gets this stops and waits
 * for an admin; it never switches to another (possibly paid) model by itself.
 */
public class AiUnavailable extends Exception {

    public enum Reason {
        NOT_CONFIGURED, BUDGET
    }

    private final Reason reason;

    public AiUnavailable(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
