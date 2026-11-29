package com.leenex.exam.knowledge.ai;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * AI provider connections ({@code knowledge.ai.*}). API keys come only from environment variables (ADR-019); they are
 * never stored in the database, sent to the browser or written to logs.
 *
 * @param timeout    longest wait for one provider call
 * @param openai     OpenAI
 * @param gemini     Google Gemini
 * @param compatible any other service that speaks the OpenAI API
 */
@ConfigurationProperties("knowledge.ai")
public record AiProperties(Duration timeout, Connection openai, Connection gemini, Connection compatible) {

    /** Every embedding is asked for in this many numbers; the chunk table stores vector(768). */
    public static final int EMBEDDING_DIMENSIONS = 768;

    /**
     * @param apiKey  the key; empty means not configured
     * @param baseUrl the API's base URL
     * @param name    the name shown to admins (for COMPATIBLE, e.g. "OpenRouter")
     */
    public record Connection(String apiKey, String baseUrl, String name) {

        public boolean configured() {
            return apiKey != null && !apiKey.isBlank() && baseUrl != null && !baseUrl.isBlank();
        }

        /** The base URL without a trailing slash. Only https is allowed, except for local addresses (tests, self-hosted). */
        public String base() {
            String b = baseUrl.strip();
            while (b.endsWith("/")) {
                b = b.substring(0, b.length() - 1);
            }
            URI u = URI.create(b);
            boolean local = "localhost".equals(u.getHost()) || "127.0.0.1".equals(u.getHost());
            if (!"https".equals(u.getScheme()) && !("http".equals(u.getScheme()) && local)) {
                throw new IllegalStateException("AI provider URLs must use https: " + u.getHost());
            }
            return b;
        }

        @Override
        public String toString() {
            return "Connection[apiKey=" + (configured() ? "(set)" : "(not set)") + ", baseUrl=" + baseUrl + ", name=" + name
                    + "]";
        }
    }

    public AiProperties {
        timeout = timeout == null ? Duration.ofSeconds(60) : timeout;
        openai = withDefaults(openai, "https://api.openai.com/v1", "OpenAI");
        gemini = withDefaults(gemini, "https://generativelanguage.googleapis.com/v1beta", "Google Gemini");
        compatible = withDefaults(compatible, "", "Other (OpenAI-compatible)");
    }

    private static Connection withDefaults(Connection c, String url, String name) {
        if (c == null) {
            return new Connection("", url, name);
        }
        return new Connection(c.apiKey() == null ? "" : c.apiKey().strip(),
                c.baseUrl() == null || c.baseUrl().isBlank() ? url : c.baseUrl(),
                c.name() == null || c.name().isBlank() ? name : c.name());
    }

    public Connection connection(Provider p) {
        return switch (p) {
            case OPENAI -> openai;
            case GEMINI -> gemini;
            case COMPATIBLE -> compatible;
        };
    }
}
