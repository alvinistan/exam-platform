package com.leenex.exam.content.media;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param dir         where lesson media files are stored
 * @param signingKey  base64 HMAC key for media URLs, at least 32 bytes; empty = a key made at start-up (outstanding
 *                    links stop working after a restart, which is harmless because they last minutes)
 * @param urlLifetime how long a signed media URL stays valid
 */
@ConfigurationProperties("content.media")
public record LessonMediaProperties(String dir, String signingKey, Duration urlLifetime) {

    public LessonMediaProperties {
        if (dir == null || dir.isBlank()) {
            dir = "./data/content-media";
        }
        if (urlLifetime == null) {
            urlLifetime = Duration.ofMinutes(10);
        }
    }
}
