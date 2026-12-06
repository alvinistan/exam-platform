package com.leenex.exam.content.practice;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/**
 * Keeps linked exams current from catalog-service's event feed (ADR-006, Learning Phase 10): reads events after the
 * stored cursor, applies each once (processed_event) and moves the cursor in the same transaction. Only exams a
 * subtopic links to are kept; an event never overwrites newer data (as_of). ExamDeleted removes the exam and its links.
 */
@Component
public class CatalogFeedPoller {

    static final String SOURCE = "catalog";
    private static final Logger log = LoggerFactory.getLogger(CatalogFeedPoller.class);
    private static final Set<String> EXAM_EVENTS = Set.of("ExamPublished", "ExamUpdated", "ExamArchived", "ExamRestored");

    private final CatalogClient catalog;
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final boolean enabled;
    private final int batch;
    private int failures;

    public CatalogFeedPoller(CatalogClient catalog, JdbcClient jdbc, TransactionTemplate tx,
                             @Value("${content.catalog-feed.enabled:true}") boolean enabled,
                             @Value("${content.catalog-feed.batch-size:100}") int batch) {
        this.catalog = catalog;
        this.jdbc = jdbc;
        this.tx = tx;
        this.enabled = enabled;
        this.batch = batch;
    }

    /** Reads and applies one batch; returns how many events were read (0 when the feed is drained). */
    public int pollOnce() {
        long cursor = jdbc.sql("SELECT last_seq FROM feed_cursor WHERE source = :s").param("s", SOURCE)
                .query(Long.class).optional().orElse(0L);
        List<CatalogClient.FeedEvent> events = catalog.events(cursor, batch);
        if (events.isEmpty()) {
            return 0;
        }
        tx.executeWithoutResult(status -> {
            for (CatalogClient.FeedEvent event : events) {
                boolean fresh = jdbc.sql("""
                        INSERT INTO processed_event (event_id, source) VALUES (:id, :s) ON CONFLICT DO NOTHING""")
                        .param("id", event.id()).param("s", SOURCE).update() == 1;
                if (fresh && EXAM_EVENTS.contains(event.type())) {
                    apply(event);
                } else if (fresh && "ExamDeleted".equals(event.type())) {
                    jdbc.sql("DELETE FROM linked_exam WHERE exam_id = :id")
                            .param("id", UUID.fromString(event.payload().get("examId").asString())).update();
                }
            }
            jdbc.sql("""
                    INSERT INTO feed_cursor (source, last_seq, updated_at) VALUES (:s, :seq, now())
                    ON CONFLICT (source) DO UPDATE SET last_seq = EXCLUDED.last_seq, updated_at = now()""")
                    .param("s", SOURCE).param("seq", events.getLast().seq()).update();
        });
        return events.size();
    }

    private void apply(CatalogClient.FeedEvent event) {
        JsonNode p = event.payload();
        UUID examId = UUID.fromString(p.get("examId").asString());
        UUID categoryId = UUID.fromString(p.get("categoryId").asString());
        // links are kept only within one category; an exam that moved elsewhere takes them with it
        int moved = jdbc.sql("DELETE FROM linked_exam WHERE exam_id = :e AND category_id <> :c AND as_of <= :at")
                .param("e", examId).param("c", categoryId).param("at", event.occurredAt()).update();
        if (moved > 0) {
            log.info("Exam {} moved to another category; its Learning links were removed", examId);
            return;
        }
        List<String> modeList = new java.util.ArrayList<>();
        p.path("modes").forEach(m -> modeList.add(m.asString()));
        String[] modes = modeList.toArray(new String[0]);
        jdbc.sql("""
                UPDATE linked_exam SET title = :title, slug = :slug, status = :status, modes = :modes, as_of = :at
                 WHERE exam_id = :e AND as_of <= :at""")
                .param("title", p.get("title").asString()).param("slug", p.get("slug").asString())
                .param("status", p.get("status").asString()).param("modes", modes).param("at", event.occurredAt())
                .param("e", examId).update();
    }

    /** Polls until the feed is drained; a failure is logged and retried on the next tick. */
    @Scheduled(fixedDelayString = "${content.catalog-feed.interval:5s}", initialDelayString = "10s")
    public void scheduledPoll() {
        if (!enabled) {
            return;
        }
        try {
            while (pollOnce() > 0) {
                // keep going while there is a backlog
            }
            failures = 0;
        } catch (RuntimeException e) {
            if (failures++ % 60 == 0) {
                log.warn("Reading the catalogue feed failed (will retry): {}", e.getMessage());
            }
        }
    }
}
