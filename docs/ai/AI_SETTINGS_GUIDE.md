# AI settings and material search: admin guide

Open **Admin → AI settings** and **Admin → Material search**.

> Nothing here costs money until you allow it. Paid models are blocked while the monthly budget is $0, which is how
> a new server starts.

## 1. Add the provider keys (on the server)

Keys are never typed into the website. Put them in the server's `.env` file and restart knowledge-service:

```bash
OPENAI_API_KEY=...        # https://platform.openai.com/api-keys
GEMINI_API_KEY=...        # https://aistudio.google.com/apikey
# any service that speaks the OpenAI API, for example OpenRouter:
AI_COMPATIBLE_API_KEY=...
AI_COMPATIBLE_BASE_URL=https://openrouter.ai/api/v1
AI_COMPATIBLE_NAME=OpenRouter
```

```bash
docker compose -f infra/compose/docker-compose.yml --env-file .env up -d knowledge-service
```

The **Providers** card then shows **Key set**.

Provider addresses must use https. The one exception is a model you run yourself in a container on the same server
(for example Ollama): set `AI_COMPATIBLE_BASE_URL=http://ollama:11434/v1` and `KNOWLEDGE_AI_ALLOW_HTTP_HOSTS=ollama`.
Never list a host on the internet there: the key would travel unencrypted.

## 2. Add the models you want to use

1. Click **Add a model** and choose the provider.
2. Click **Show this provider’s models** and start typing to pick the model ID (or type it exactly as the provider
   shows it).
3. Tick what it is for:
   - **Embeddings**: for meaning search. It must support 768 numbers per text (OpenAI `text-embedding-3-*` and
     Gemini `gemini-embedding-001` do).
   - **Text**: for reading past papers, writing and checking questions (later phases).
4. Either tick **Free model** (for a free tier), or enter the prices from the provider’s price page, in US dollars
   per million tokens.

Prices change. Check them now and then: costs shown on this page are worked out from these numbers. The provider’s
own bill is the final figure.

## 3. Choose a model for each task

Under **Model for each task**, pick a model and click **Save**.

- **Checking questions** must use a different provider from **Writing questions**, so one model never checks its own
  work. Tick **Allow the same provider** only if you have no choice.
- Changing the **Embeddings** model means approved materials need new embeddings. Open each material and click
  **Make embeddings**, or ask for all of them at once (API: `POST /api/admin/ai/retrieval/embed-all`).

## 4. Set the budget

| Limit | What it means |
|---|---|
| Each month | Most spent in a calendar month (UTC) |
| Each day | Most spent in a calendar day (UTC, starting 5:30 am in Sri Lanka) |
| Each job | Most one background job may spend, for example embedding one book |

Before every paid call the cost is estimated. If it would pass any limit, the call is not sent and shows as
**Blocked** under **Usage**, with the reason. The job that needed it stops with the same reason: raise the limit, then
retry it. **Free models are never blocked by the budget.** If a free quota runs out, the job waits and tries again
later; it never moves to a paid model by itself.

## 5. Search

Approving a material (see the material library guide) makes it searchable within a minute or so:

- it is split into pieces of about 1,200 characters, each inside one approved chapter or topic;
- with an embedding model chosen, each piece also gets an embedding, for meaning search.

The **Search index** card on each approved material shows how many pieces it has and how many have embeddings.
**Index again** rebuilds the pieces; pieces that didn’t change keep their embeddings, so nothing is paid twice.

**Material search** shows what the AI will be given as evidence: the material, chapter, pages and text of each
piece, and whether it was found by keyword, by meaning or both. Without an embedding model it searches by keyword
only and says so.

Only approved materials are searched, and only their current file. Rejecting a material, or uploading a new
version, removes it from search until it is approved again.
