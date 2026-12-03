package com.leenex.exam.knowledge.jobs;

/**
 * A job failure that retrying won't fix, such as an unreadable file. The job goes straight to FAILED. The message is
 * shown to administrators, so it must be plain and must not contain secrets.
 */
public class PermanentJobFailure extends RuntimeException {

    public PermanentJobFailure(String message) {
        super(message);
    }
}
