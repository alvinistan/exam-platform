package com.leenex.exam.knowledge.jobs;

/** Lets tests in other packages run the queue step by step, the way the scheduled worker does. */
public final class JobsForTests {

    private JobsForTests() {
    }

    /** Claims everything queued and runs it on this thread. Returns how many jobs ran. */
    public static int runQueued(JobStore store, JobRunner runner) {
        int n = 0;
        for (Job job : store.claim(runner.workerId(), 100)) {
            runner.execute(job);
            n++;
        }
        return n;
    }
}
