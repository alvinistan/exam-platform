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

    private final UsageStore usage;
    private final AiProperties props;

    UsageSweeper(UsageStore usage, AiProperties props) {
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
}
