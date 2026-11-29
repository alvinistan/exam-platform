package com.leenex.exam.knowledge.ai;

import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Marks calls that were still out when the service stopped as UNKNOWN (their estimated cost still counts). */
@Component
class UsageSweeper {

    private static final Logger log = LoggerFactory.getLogger(UsageSweeper.class);

    /** Call records are kept this long: the budget only needs this month, the overview a year to compare. */
    static final Duration KEEP_USAGE = Duration.ofDays(400);
    /** Cached embeddings nobody has used for this long are dropped. */
    static final Duration KEEP_UNUSED_CACHE = Duration.ofDays(180);

    private final UsageStore usage;
    private final AiProperties props;
    private final EmbeddingCache cache;

    UsageSweeper(UsageStore usage, AiProperties props, EmbeddingCache cache) {
        this.cache = cache;
        this.usage = usage;
        this.props = props;
    }

    @Scheduled(initialDelayString = "PT2M", fixedDelayString = "PT5M")
    void sweep() {
        int n = usage.markAbandoned(Instant.now().minus(props.timeout().multipliedBy(3).plus(Duration.ofMinutes(5))));
        if (n > 0) {
            log.warn("{} AI calls were still marked as in progress after the service stopped; marked UNKNOWN", n);
        }
    }

    /** Once a day: old call records and unused cached embeddings (Phase 13). */
    @Scheduled(initialDelayString = "PT10M", fixedDelayString = "PT24H")
    void cleanUp() {
        int calls = usage.deleteOlderThan(Instant.now().minus(KEEP_USAGE));
        int cached = cache.deleteUnusedSince(Instant.now().minus(KEEP_UNUSED_CACHE));
        if (calls + cached > 0) {
            log.info("Removed {} old AI call records and {} unused cached embeddings", calls, cached);
        }
    }
}
