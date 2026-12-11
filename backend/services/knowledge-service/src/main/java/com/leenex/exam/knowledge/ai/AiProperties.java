package com.leenex.exam.knowledge.ai;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

/**
 * AI provider connections from the environment ({@code knowledge.ai.*}). A key saved in AI settings
 * ({@link ProviderKeys}, encrypted) is used instead when there is one (ADR-023). Keys are never sent to the browser or
 * written to logs.
 *
 * @param timeout        longest wait for one provider call
 * @param allowHttpHosts host names that may be called over plain http, for a self-hosted model on the server's own
 *                       private network (for example a container named {@code ollama}). Empty by default: every
 *                       other address must use https. Never list a host on the internet: the key would travel unencrypted.
 * @param openai     OpenAI
 * @param gemini     Google Gemini
 * @param compatible any other service that speaks the OpenAI API
 */
@ConfigurationProperties("knowledge.ai")
public record AiProperties(Duration timeout, List<String> allowHttpHosts, Connection openai, Connection gemini,
        Connection compatible) {

    /** Every embedding is asked for in this many numbers; the chunk table stores vector(768). */
    public static final int EMBEDDING_DIMENSIONS = 768;

    /**
     * @param apiKey  the key; empty means not configured
     * @param baseUrl the API's base URL
     * @param name    the name shown to admins (for COMPATIBLE, e.g. "OpenRouter")
     * @param httpHosts hosts besides this machine that may be called over plain http ({@link AiProperties#allowHttpHosts})
     */
    public record Connection(String apiKey, String baseUrl, String name, List<String> httpHosts) {

        public Connection {
            httpHosts = httpHosts == null ? List.of() : List.copyOf(httpHosts);
        }

        /** What the settings bind to; the server's list of http hosts is added by {@link AiProperties}. */
        @ConstructorBinding
        public Connection(String apiKey, String baseUrl, String name) {
            this(apiKey, baseUrl, name, List.of());
        }

        public boolean configured() {
            return apiKey != null && !apiKey.isBlank() && baseUrl != null && !baseUrl.isBlank();
        }

        /**
         * The base URL without a trailing slash. Only https is allowed, except for this machine and the hosts an
         * administrator of the server listed in {@code KNOWLEDGE_AI_ALLOW_HTTP_HOSTS}.
         */
        public String base() {
            String b = baseUrl.strip();
            while (b.endsWith("/")) {
                b = b.substring(0, b.length() - 1);
            }
            URI u = URI.create(b);
            String host = u.getHost() == null ? "" : u.getHost().toLowerCase(Locale.ROOT);
            boolean local = "localhost".equals(host) || "127.0.0.1".equals(host) || httpHosts.contains(host);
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
        allowHttpHosts = allowHttpHosts == null ? List.of() : allowHttpHosts.stream()
                .filter(h -> h != null && !h.isBlank()).map(h -> h.strip().toLowerCase(Locale.ROOT)).distinct().toList();
        openai = withDefaults(openai, "https://api.openai.com/v1", "OpenAI", allowHttpHosts);
        gemini = withDefaults(gemini, "https://generativelanguage.googleapis.com/v1beta", "Google Gemini", allowHttpHosts);
        compatible = withDefaults(compatible, "", "Other (OpenAI-compatible)", allowHttpHosts);
    }

    private static Connection withDefaults(Connection c, String url, String name, List<String> httpHosts) {
        if (c == null) {
            return new Connection("", url, name, httpHosts);
        }
        return new Connection(c.apiKey() == null ? "" : c.apiKey().strip(),
                c.baseUrl() == null || c.baseUrl().isBlank() ? url : c.baseUrl(),
                c.name() == null || c.name().isBlank() ? name : c.name(), httpHosts);
    }

    public Connection connection(Provider p) {
        return switch (p) {
            case OPENAI -> openai;
            case GEMINI -> gemini;
            case COMPATIBLE -> compatible;
        };
    }
}
