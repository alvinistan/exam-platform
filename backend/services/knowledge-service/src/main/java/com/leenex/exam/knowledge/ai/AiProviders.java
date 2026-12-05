package com.leenex.exam.knowledge.ai;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/** The provider adapters, built from {@link AiProperties}. Shows admins which are configured, never the keys. */
@Component
public class AiProviders {

    public record Status(Provider provider, String name, boolean configured, String baseUrl) {
    }

    private final Map<Provider, AiProvider> byProvider = new EnumMap<>(Provider.class);
    private final AiProperties props;

    public AiProviders(AiProperties props) {
        byProvider.put(Provider.OPENAI, new OpenAiProvider(Provider.OPENAI, props.openai(), props.timeout()));
        byProvider.put(Provider.GEMINI, new GeminiProvider(props.gemini(), props.timeout()));
        byProvider.put(Provider.COMPATIBLE, new OpenAiProvider(Provider.COMPATIBLE, props.compatible(), props.timeout()));
        this.props = props;
    }

    public AiProvider get(Provider p) {
        return byProvider.get(p);
    }

    public List<Status> statuses() {
        return byProvider.values().stream()
                .map(a -> new Status(a.provider(), a.displayName(), a.configured(),
                        props.connection(a.provider()).baseUrl()))
                .toList();
    }
}
