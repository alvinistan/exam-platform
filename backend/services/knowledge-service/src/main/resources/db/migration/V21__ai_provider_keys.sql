-- AI provider keys entered in Admin → AI settings (9 Dec 2026), instead of only in the server's .env. Each key is
-- encrypted with AES-256-GCM before it is stored (KeyVault: the encryption key comes from KNOWLEDGE_AI_SECRET_KEY or a
-- file in the materials volume, never from this database), so a copy of the database alone doesn't reveal it. The key
-- is never sent back to the browser: only its last four characters. A key here is used instead of the environment's.

CREATE TABLE ai_provider_key (
    provider    text        PRIMARY KEY CHECK (provider IN ('OPENAI', 'GEMINI', 'COMPATIBLE')),
    ciphertext  bytea       NOT NULL CHECK (length(ciphertext) BETWEEN 17 AND 4096),
    nonce       bytea       NOT NULL CHECK (length(nonce) = 12),
    key_hint    text        NOT NULL CHECK (length(key_hint) BETWEEN 1 AND 8),
    -- for COMPATIBLE: the service's API address and the name shown to admins
    base_url    text        CHECK (base_url IS NULL OR (length(base_url) <= 500 AND base_url ~ '^https?://')),
    name        text        CHECK (name IS NULL OR length(name) BETWEEN 1 AND 80),
    updated_by  uuid        NOT NULL,
    updated_at  timestamptz NOT NULL DEFAULT now(),
    version     integer     NOT NULL DEFAULT 0 CHECK (version >= 0)
);

-- Who set or removed which provider's key, and when (never the key).
CREATE TABLE ai_provider_key_event (
    id          bigserial   PRIMARY KEY,
    provider    text        NOT NULL CHECK (provider IN ('OPENAI', 'GEMINI', 'COMPATIBLE')),
    action      text        NOT NULL CHECK (action IN ('SET', 'REMOVED')),
    key_hint    text,
    actor       uuid        NOT NULL,
    at          timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ai_provider_key_event_provider ON ai_provider_key_event (provider, at DESC);
