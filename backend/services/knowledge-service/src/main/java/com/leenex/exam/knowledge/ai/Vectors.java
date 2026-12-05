package com.leenex.exam.knowledge.ai;

import tools.jackson.databind.JsonNode;

/** Embedding vectors: reading them from provider replies, and writing them in pgvector's text form. */
public final class Vectors {

    private Vectors() {
    }

    static float[] read(JsonNode array, int dimensions, String providerName) throws AiCallException {
        if (!array.isArray() || array.size() != dimensions) {
            throw new AiCallException(AiCallException.Kind.BAD_RESPONSE, providerName + " returned embeddings of "
                    + array.size() + " numbers; " + dimensions + " are needed. Choose a model that supports "
                    + dimensions + " dimensions.");
        }
        float[] v = new float[dimensions];
        for (int i = 0; i < dimensions; i++) {
            JsonNode x = array.get(i);
            if (!x.isNumber()) {
                throw new AiCallException(AiCallException.Kind.BAD_RESPONSE, providerName + " sent an embedding that isn't numbers.");
            }
            v[i] = x.floatValue();
        }
        return v;
    }

    /** pgvector's text form, e.g. {@code [0.1,0.2]}; use with {@code CAST(:v AS vector)}. */
    public static String literal(float[] v) {
        StringBuilder b = new StringBuilder(v.length * 10).append('[');
        for (int i = 0; i < v.length; i++) {
            if (i > 0) {
                b.append(',');
            }
            if (!Float.isFinite(v[i])) {
                throw new IllegalArgumentException("Embedding contains a non-finite number");
            }
            b.append(v[i]);
        }
        return b.append(']').toString();
    }
}
