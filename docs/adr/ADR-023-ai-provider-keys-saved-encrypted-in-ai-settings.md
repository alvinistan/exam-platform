# ADR-023: AI provider keys can be saved, encrypted, in AI settings

- **Status:** Accepted (owner asked for it, 9 Dec 2026). Amends ADR-019, which kept keys in `.env` only.
- **Deciders:** Product owner (client), development lead

## Context

ADR-019 kept provider API keys in the server's `.env` only. Changing a key meant SSH access to the server, editing a
file and redeploying. The owner wants to add and change the OpenAI key from Admin → AI settings.

## Decision

1. An admin can save a key for each provider (OpenAI, Gemini, OpenAI-compatible) in AI settings → Providers. For an
   OpenAI-compatible service, the API address (https only) and a display name are saved with it.
2. Unless the admin turns the check off, the key is first used to list the provider's models. A key the provider
   refuses is not saved, and the error never contains the key.
3. The key is encrypted with AES-256-GCM, with the provider's name as associated data (a key can't be moved to another
   provider's row), and a fresh 12-byte nonce each time. The encryption key comes from `KNOWLEDGE_AI_SECRET_KEY` when the
   server sets it. Otherwise it is generated once and kept in `<materials dir>/.keys/ai-provider.key` (owner-only), so a
   copy of the database alone doesn't reveal provider keys.
4. A saved key is used instead of the `.env` key, read for every call, so a change applies at once. Removing it goes back
   to the `.env` key. If a saved key can't be decrypted (the encryption key changed), it is ignored and the settings
   page asks for it again.
5. The key is never returned to the browser or written to logs; the settings page shows only its last four characters,
   when it was saved, and where the key in use comes from (saved, `.env` or none). Each save and removal is recorded
   (`ai_provider_key_event`: provider, action, last four characters, who, when).
6. Only ADMIN can save or remove keys (the `/api/admin/**` rule, checked in knowledge-service).

## Consequences

- No server access is needed to add or rotate a key.
- A backup that holds both the database and the materials volume can reveal the keys; keep backups private, or set
  `KNOWLEDGE_AI_SECRET_KEY` from a secret store so that it is in neither.
- Anyone with an admin account can replace the key (not read it). Admin accounts were already able to spend the AI
  budget; this keeps the same trust boundary.
- Losing the encryption key (a new volume without `KNOWLEDGE_AI_SECRET_KEY`) only means saving the keys again.
