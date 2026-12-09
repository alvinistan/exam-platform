# ADR-019: Switchable AI providers; paid calls are off until an admin sets a budget

- **Status:** Accepted (AI extension Phase 2, 29 Nov 2026). Implemented in Phase 5 (29 Nov 2026). Where keys are kept
  is amended by ADR-023 (keys may also be saved, encrypted, in AI settings).
- **Deciders:** Product owner (client), development lead

## Context

The client wants to use OpenAI, Gemini and other providers, and to be able to change them later. The specification
asks for:

- a free-first policy;
- no silent switch to a paid model when a free quota runs out;
- budgets per job, per day and per month;
- generation and validation by independent models.

No provider code existed before this extension.

## Decision

1. **One provider layer in knowledge-service.** A small `AiProvider` interface has one adapter per provider: OpenAI,
   Google Gemini, and an OpenAI-compatible adapter for others, such as OpenRouter, FreeLLMAPI or a self-hosted model.
   The admin screen shows which providers are configured and the models each offers.
2. **API keys come only from environment variables** (`.env` on the server), never from the database, the browser,
   logs or Git. The admin screen shows only "key set / not set".
3. **Each task picks a model by setting, not in code.** The tasks are:
   - embedding;
   - generation;
   - validation;
   - extraction;
   - image understanding.

   Changing a provider is a settings change, not a release. A model registry records each model's price per million
   tokens (as providers publish them) and whether it is free.
4. **Validation must use a different provider from generation** by default. An admin can choose to allow a different
   model from the same provider; the validation report records that choice.
5. **Paid calls are blocked unless a budget allows them.**
   - The default monthly budget is 0.
   - Every call is estimated before it is sent, and recorded afterwards (tokens and cost).
   - Per-job, daily and monthly limits are checked before each call.
   - When a free quota runs out, the job pauses and reports why. It never moves to a paid model by itself.
6. **AI is never the source of truth** for answers, scores, access or timing. Questions still need human approval.

## Consequences

- Nothing in the AI layer works until at least one provider key is added. The features show "not configured" rather
  than failing.
- Cost reports are estimates based on the registry prices; the provider's own bill is the final figure.
- Adding a provider that speaks the OpenAI API needs settings only. Other APIs need a small adapter.

## Alternatives considered

- **LangChain4j or Spring AI as the abstraction.** Possible later. A thin interface of our own keeps budgets, usage
  records and prompt-injection rules in one place we control. Either library can sit behind it.
- **Keys stored encrypted in the database** so admins could paste them in the UI. Rejected for now: one more secret to
  manage (the encryption key) and a bigger leak if the database is copied.
