package com.leenex.exam.knowledge.ai;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * The provider adapters. Each call uses the key saved in AI settings when there is one, else the environment's
 * ({@link AiProperties}). Shows admins which are configured and where the key comes from, never the keys.
 */
@Component
public class AiProviders {

    /**
     * @param keySource SAVED (in AI settings), ENVIRONMENT (the server's .env) or NONE
     * @param keyHint   the saved key's last four characters
     * @param unreadable a saved key can't be decrypted any more (the encryption key changed); save it again
     */
    public record Status(Provider provider, String name, boolean configured, String baseUrl, String keySource,
                         String keyHint, java.time.OffsetDateTime keyUpdatedAt, boolean unreadable) {
    }

    private final Map<Provider, AiProvider> byProvider = new EnumMap<>(Provider.class);
    private final AiProperties props;
    private final ProviderKeys keys;

    public AiProviders(AiProperties props, ProviderKeys keys) {
        this.props = props;
        this.keys = keys;
        byProvider.put(Provider.OPENAI, new OpenAiProvider(Provider.OPENAI, () -> connection(Provider.OPENAI),
                props.timeout()));
        byProvider.put(Provider.GEMINI, new GeminiProvider(() -> connection(Provider.GEMINI), props.timeout()));
        byProvider.put(Provider.COMPATIBLE, new OpenAiProvider(Provider.COMPATIBLE,
                () -> connection(Provider.COMPATIBLE), props.timeout()));
    }

    /** The connection a call uses now. */
    public AiProperties.Connection connection(Provider p) {
        return keys.connection(p, props.connection(p));
    }

    /** An adapter for a key that isn't saved yet, to check it with the provider before saving. */
    public AiProvider trial(Provider p, String apiKey, String baseUrl) {
        AiProperties.Connection env = props.connection(p);
        AiProperties.Connection c = new AiProperties.Connection(apiKey.strip(),
                baseUrl == null || baseUrl.isBlank() ? env.baseUrl() : baseUrl.strip(), env.name(), env.httpHosts());
        return p == Provider.GEMINI ? new GeminiProvider(c, props.timeout()) : new OpenAiProvider(p, c, props.timeout());
    }

    public AiProvider get(Provider p) {
        return byProvider.get(p);
    }

    public List<Status> statuses() {
        return byProvider.values().stream().map(a -> {
            Provider p = a.provider();
            java.util.Optional<ProviderKeys.Saved> saved = keys.saved(p);
            boolean unreadable = keys.unreadable(p);
            String source = saved.isPresent() && !unreadable ? "SAVED"
                    : props.connection(p).configured() ? "ENVIRONMENT" : "NONE";
            return new Status(p, a.displayName(), a.configured(), connection(p).baseUrl(), source,
                    saved.map(ProviderKeys.Saved::keyHint).orElse(null),
                    saved.map(ProviderKeys.Saved::updatedAt).orElse(null), unreadable);
        }).toList();
    }
}
