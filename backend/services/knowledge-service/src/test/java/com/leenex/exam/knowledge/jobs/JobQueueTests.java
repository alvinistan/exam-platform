package com.leenex.exam.knowledge.jobs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.leenex.exam.knowledge.KnowledgeTestSupport;
import com.leenex.exam.platform.security.TestTokens;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** The background job queue: idempotency, outcomes, retries, cancellation, lease recovery and the admin API. */
class JobQueueTests extends KnowledgeTestSupport {

    /** A different worker from the runner's own: it can claim jobs but the runner can't finish them for it. */
    private static final String WORKER = "test-worker";

    @Autowired
    JobStore store;

    @Autowired
    JobRunner runner;

    @BeforeEach
    void emptyQueue() {
        jdbc.update("DELETE FROM job");
    }

    private Job enqueue(String type, int maxAttempts) {
        return store.enqueue(type, UUID.randomUUID().toString(), "{\"materialId\": \"m-1\"}", maxAttempts, null);
    }

    /** Claims everything queued and runs it on this thread, the way the worker does. */
    private int runQueued() {
        List<Job> claimed = store.claim(runner.workerId(), 100);
        for (Job job : claimed) {
            runner.execute(job);
        }
        return claimed.size();
    }

    private Job reload(Job job) {
        return store.find(job.id()).orElseThrow();
    }

    @Test
    void askingTwiceForTheSameWorkReturnsTheFirstJob() {
        Job first = store.enqueue("TEST_OK", "material-7:v2", "{}", 3, null);
        Job second = store.enqueue("TEST_OK", "material-7:v2", "{\"other\": 1}", 3, null);
        assertThat(second.id()).isEqualTo(first.id());
        assertThat(second.payload()).isEqualTo(first.payload());
        assertThat(store.count(null, "TEST_OK")).isEqualTo(1);
    }

    @Test
    void aSuccessfulJobKeepsItsResult() {
        Job job = enqueue("TEST_OK", 3);
        runQueued();
        Job done = reload(job);
        assertThat(done.status()).isEqualTo(Job.Status.SUCCEEDED);
        assertThat(done.result()).contains("\"ok\": true");
        assertThat(done.attempts()).isEqualTo(1);
        assertThat(done.finishedAt()).isNotNull();
        assertThat(done.lastError()).isNull();
    }

    @Test
    void aFailedRunIsRetriedAndCanThenSucceed() {
        Job job = enqueue("TEST_FLAKY", 3);
        runQueued();
        Job afterFirst = reload(job);
        assertThat(afterFirst.status()).isEqualTo(Job.Status.QUEUED);
        assertThat(afterFirst.attempts()).isEqualTo(1);
        assertThat(afterFirst.lastError()).isEqualTo("IllegalStateException: provider timed out");

        runQueued();
        Job afterSecond = reload(job);
        assertThat(afterSecond.status()).isEqualTo(Job.Status.SUCCEEDED);
        assertThat(afterSecond.attempts()).isEqualTo(2);
        assertThat(RUNS.get(job.idempotencyKey())).hasValue(2);
    }

    @Test
    void aJobThatWaitsComesBackLaterWithoutUsingAttempts() {
        Job job = enqueue("TEST_WAITS", 2);
        for (int i = 0; i < 3; i++) {
            runQueued();
            Job waiting = reload(job);
            assertThat(waiting.status()).isEqualTo(Job.Status.QUEUED);
            assertThat(waiting.attempts()).isZero();
            assertThat(waiting.lastError()).isNull();
            assertThat(runQueued()).as("not before its time").isZero();
            jdbc.update("UPDATE job SET run_after = now() WHERE id = ?", job.id());
        }
        runQueued();
        assertThat(reload(job).status()).isEqualTo(Job.Status.SUCCEEDED);
        assertThat(RUNS.get(job.idempotencyKey())).hasValue(4);
    }

    @Test
    void aJobFailsWhenItsAttemptsAreUsedUp() {
        Job job = enqueue("TEST_ALWAYS_FAILS", 2);
        runQueued();
        assertThat(reload(job).status()).isEqualTo(Job.Status.QUEUED);
        runQueued();
        Job failed = reload(job);
        assertThat(failed.status()).isEqualTo(Job.Status.FAILED);
        assertThat(failed.attempts()).isEqualTo(2);
        assertThat(failed.lastError()).isEqualTo("IllegalStateException: still broken");
        runQueued();
        assertThat(RUNS.get(job.idempotencyKey())).hasValue(2);
    }

    @Test
    void aPermanentFailureIsNotRetried() {
        Job job = enqueue("TEST_BAD_INPUT", 5);
        runQueued();
        Job failed = reload(job);
        assertThat(failed.status()).isEqualTo(Job.Status.FAILED);
        assertThat(failed.attempts()).isEqualTo(1);
        assertThat(failed.lastError()).isEqualTo("The file is not a PDF.");
    }

    @Test
    void aJobWithoutAHandlerFails() {
        Job job = enqueue("NOT_A_REAL_TYPE", 3);
        runQueued();
        Job failed = reload(job);
        assertThat(failed.status()).isEqualTo(Job.Status.FAILED);
        assertThat(failed.lastError()).isEqualTo("No handler for job type NOT_A_REAL_TYPE.");
    }

    @Test
    void progressIsRecorded() {
        Job job = enqueue("TEST_STEPS", 3);
        runQueued();
        Job done = reload(job);
        assertThat(done.status()).isEqualTo(Job.Status.SUCCEEDED);
        assertThat(done.progressDone()).isEqualTo(5);
        assertThat(done.progressTotal()).isEqualTo(5);
    }

    @Test
    void cancellingAQueuedJobEndsItAtOnce() {
        Job job = enqueue("TEST_OK", 3);
        assertThat(store.cancel(job.id())).get().extracting(Job::status).isEqualTo(Job.Status.CANCELLED);
        runQueued();
        assertThat(RUNS.get(job.idempotencyKey())).isNull();
        assertThat(store.cancel(job.id())).as("already finished").isEmpty();
    }

    @Test
    void cancellingARunningJobStopsItAtItsNextProgressReport() {
        Job job = enqueue("TEST_STEPS", 3);
        List<Job> claimed = store.claim(runner.workerId(), 10);
        assertThat(store.cancel(job.id())).get().extracting(Job::status).isEqualTo(Job.Status.RUNNING);
        runner.execute(claimed.getFirst());
        Job cancelled = reload(job);
        assertThat(cancelled.status()).isEqualTo(Job.Status.CANCELLED);
        assertThat(cancelled.progressDone()).isEqualTo(1);
        assertThat(cancelled.result()).isNull();
    }

    @Test
    void aJobWhoseWorkerStoppedIsQueuedAgainAndTheOldWorkerCanNotFinishIt() {
        Job job = enqueue("TEST_OK", 3);
        store.claim(WORKER, 10);
        jdbc.update("UPDATE job SET locked_until = now() - interval '1 minute' WHERE id = ?", job.id());

        assertThat(store.recoverExpiredLeases()).hasSize(1);
        Job recovered = reload(job);
        assertThat(recovered.status()).isEqualTo(Job.Status.QUEUED);
        assertThat(recovered.lastError()).isEqualTo("The worker stopped before the job finished.");
        assertThat(store.finish(job.id(), WORKER, Job.Status.SUCCEEDED, null, null))
                .as("the old worker no longer holds it").isFalse();

        runQueued();
        assertThat(reload(job).status()).isEqualTo(Job.Status.SUCCEEDED);
        assertThat(reload(job).attempts()).isEqualTo(2);
    }

    @Test
    void anExpiredJobWithNoAttemptsLeftFails() {
        Job job = enqueue("TEST_OK", 1);
        store.claim(WORKER, 10);
        jdbc.update("UPDATE job SET locked_until = now() - interval '1 minute' WHERE id = ?", job.id());
        store.recoverExpiredLeases();
        assertThat(reload(job).status()).isEqualTo(Job.Status.FAILED);
    }

    @Test
    void twoWorkersNeverClaimTheSameJob() throws Exception {
        for (int i = 0; i < 40; i++) {
            enqueue("TEST_OK", 3);
        }
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            List<Callable<List<Job>>> claims = new ArrayList<>();
            for (int w = 0; w < 4; w++) {
                String worker = "worker-" + w;
                claims.add(() -> {
                    List<Job> mine = new ArrayList<>();
                    for (int round = 0; round < 10; round++) {
                        mine.addAll(store.claim(worker, 3));
                    }
                    return mine;
                });
            }
            Set<UUID> seen = new HashSet<>();
            int total = 0;
            for (Future<List<Job>> f : pool.invokeAll(claims)) {
                for (Job j : f.get()) {
                    seen.add(j.id());
                    total++;
                }
            }
            assertThat(total).isEqualTo(40);
            assertThat(seen).hasSize(40);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void adminsCanListInspectRetryAndCancelJobs() throws Exception {
        String admin = "Bearer " + TestTokens.admin(UUID.randomUUID());
        Job failed = enqueue("TEST_BAD_INPUT", 3);
        Job succeeded = enqueue("TEST_OK", 3);
        runQueued();

        mvc.perform(get("/api/admin/ai/jobs").param("status", "FAILED").header("Authorization", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(failed.id().toString()))
                .andExpect(jsonPath("$.page.totalElements").value(1));
        mvc.perform(get("/api/admin/ai/jobs/{id}", failed.id()).header("Authorization", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lastError").value("The file is not a PDF."));

        mvc.perform(post("/api/admin/ai/jobs/{id}/retry", failed.id()).header("Authorization", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("QUEUED"))
                .andExpect(jsonPath("$.attempts").value(0));
        mvc.perform(post("/api/admin/ai/jobs/{id}/retry", succeeded.id()).header("Authorization", admin))
                .andExpect(status().isConflict());
        mvc.perform(post("/api/admin/ai/jobs/{id}/cancel", succeeded.id()).header("Authorization", admin))
                .andExpect(status().isConflict());
        mvc.perform(post("/api/admin/ai/jobs/{id}/cancel", failed.id()).header("Authorization", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        mvc.perform(get("/api/admin/ai/jobs/{id}", UUID.randomUUID()).header("Authorization", admin))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/admin/ai/jobs").param("status", "DONE").header("Authorization", admin))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/admin/ai/jobs").param("size", "7").header("Authorization", admin))
                .andExpect(status().isBadRequest());
    }
}
