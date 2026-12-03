package com.leenex.exam.knowledge.ai;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Embeddings already paid for (Phase 13), keyed by model and the SHA-256 of the exact text. The same text with the same
 * model gives the same vector, so a hit saves a paid call.
 */
@Repository
public class EmbeddingCache {

    private final JdbcClient jdbc;

    public EmbeddingCache(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public static String key(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Cached vectors by key; marks them used. */
    Map<String, float[]> find(UUID modelId, Collection<String> keys) {
        Map<String, float[]> found = new HashMap<>();
        if (keys.isEmpty()) {
            return found;
        }
        List<byte[]> raw = keys.stream().map(k -> HexFormat.of().parseHex(k)).toList();
        jdbc.sql("""
                        UPDATE embedding_cache SET last_used_at = now()
                         WHERE model_id = :m AND text_sha256 IN (:keys)
                     RETURNING text_sha256, embedding::text AS v""")
                .param("m", modelId).param("keys", raw)
                .query((rs, i) -> {
                    found.put(HexFormat.of().formatHex(rs.getBytes("text_sha256")), parse(rs.getString("v")));
                    return null;
                }).list();
        return found;
    }

    void put(UUID modelId, String key, float[] vector) {
        jdbc.sql("""
                        INSERT INTO embedding_cache (model_id, text_sha256, embedding)
                        VALUES (:m, :k, CAST(:v AS vector))
                        ON CONFLICT (model_id, text_sha256) DO UPDATE SET last_used_at = now()""")
                .param("m", modelId).param("k", HexFormat.of().parseHex(key)).param("v", Vectors.literal(vector)).update();
    }

    /** Forgets embeddings not used since the given time. */
    public int deleteUnusedSince(Instant before) {
        return jdbc.sql("DELETE FROM embedding_cache WHERE last_used_at < :before")
                .param("before", Timestamp.from(before)).update();
    }

    public long size() {
        return jdbc.sql("SELECT count(*) FROM embedding_cache").query(Long.class).single();
    }

    static float[] parse(String text) {
        String s = text.strip();
        String[] parts = s.substring(1, s.length() - 1).split(",");
        float[] v = new float[parts.length];
        for (int i = 0; i < parts.length; i++) {
            v[i] = Float.parseFloat(parts[i]);
        }
        return v;
    }
}
