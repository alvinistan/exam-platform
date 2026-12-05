package com.leenex.exam.knowledge.ai;

import java.util.List;

/**
 * One AI provider's API. Adapters only translate requests and responses; budgets, usage records and model choice
 * are handled once, in {@link AiGateway}. Text sent here is never logged.
 */
public interface AiProvider {

    Provider provider();

    /** Whether a key and base URL are set. */
    boolean configured();

    /** The name shown to admins. */
    String displayName();

    /** The provider's model IDs, for the admin's "add a model" list. */
    List<String> listModels() throws AiCallException;

    /** One vector per text, each {@code dimensions} numbers long. */
    Embeddings embed(String model, List<String> texts, int dimensions) throws AiCallException;

    /** One text completion (JSON when asked). */
    Completion complete(String model, CompletionRequest request) throws AiCallException;

    /** @param tokensIn input tokens as reported by the provider, or null when it doesn't report them */
    record Embeddings(List<float[]> vectors, Integer tokensIn) {
    }

    /** @param tokensIn and tokensOut as reported by the provider, or null when not reported */
    record Completion(String text, Integer tokensIn, Integer tokensOut) {
    }

    /**
     * @param system          fixed instructions (documents are never put here, only in {@code user} as quoted evidence)
     * @param user            the request, with any evidence
     * @param maxOutputTokens most tokens the reply may use
     * @param json            ask for a JSON reply
     * @param temperature     null for the model's default
     */
    record CompletionRequest(String system, String user, int maxOutputTokens, boolean json, Double temperature) {
    }
}
