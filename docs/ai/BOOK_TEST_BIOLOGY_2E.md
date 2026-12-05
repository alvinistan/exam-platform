# Test: a whole textbook through the AI layer (Biology 2e)

**Date:** 30 Nov 2026. **Book:** OpenStax *Biology 2e* (Rice University), 1,475 pages, 401 MB, licence CC BY-NC-SA
4.0. That licence is **non-commercial**, so the book was used for testing only and must not be sold on the paid site.

**Set-up:** the whole platform running from the built services on one machine (PostgreSQL 16 + pgvector, all six
services, the gateway, the web app), with knowledge-service limited to a 512 MB heap. The AI was the free fake
provider used by the end-to-end tests (`e2e/fake-ai`): reading, splitting, indexing, search and the platform's rules
are real; the fake's embeddings are simple word counts and its questions are fill-in-the-word ones, so **AI quality
was not tested**. That needs real keys.

## Results

| Step | Before the fixes | After the fixes |
| --- | --- | --- |
| Upload (401 MB) | Refused: the limit was 200 MB | Accepted in 12–19 s; limit now 500 MB |
| Reading | 1,475 pages in about 20–30 s; 1,473 with text, 2 blank, none needed OCR; 591 chapters and parts found from the bookmarks | Same |
| Left for the admin to review | 591 | 302 (289 left out automatically, each with its reason) |
| Search pieces (chunks) | 3,329 (4.5 million characters) | 2,581 (3.5 million characters), so 22% fewer embeddings to pay for |
| Knowledge map | 53 chapters, 216 topics (including Preface, Index, "Review Questions" …) | 47 chapters, 209 topics |
| Embeddings | All pieces in under a minute with the fake | Same |
| Search: 10 biology questions, right section first | 4 of 10 | 6 of 10 |
| Search: right section in the top 3 | 9 of 10 | **10 of 10** |
| Search time | 80–270 ms | 80–150 ms |
| Writing: 3 topics × 10 questions (Simple, Medium, Hard) | 6, 9 and 7 kept | Same |
| Why some were dropped | 25 drafts referred to a figure ("needs a picture"), 1 repeated an existing question | Same |
| Independent answer check (another provider, blind) | — | 22 of 22 passed |
| knowledge-service memory, highest | about 460 MB | about 450 MB |

Estimated cost of indexing this whole book with a real provider: about 0.9 million tokens of embeddings, so about
**$0.02** with OpenAI text-embedding-3-small or about $0.13 with Gemini embedding-001 (prices of late Nov 2026).

## Problems found and fixed

| Problem | Fix |
| --- | --- |
| The book was over the 200 MB upload limit | Limit raised to 500 MB (`KNOWLEDGE_MAX_UPLOAD`, `KNOWLEDGE_MAX_REQUEST`). The gateway streams uploads, so its memory doesn't grow |
| Each chapter's extras (Chapter Outline, Key Terms, Chapter Summary, the book's own Review / Critical Thinking / Visual Connection questions) and the front and back of the book (Contents, Preface, Index, Appendix, Answer Key) were approved as topics with everything else. They then came first in search, became evidence for writing (copying the book's own questions), and filled the knowledge map | Reading now leaves them out with a reason ("left out automatically: chapter extras" or "front or back of the book"). Their pages are not indexed even inside an approved chapter. An admin can still approve any of them (knowledge migration V14) |
| When a service was down or restarting, the gateway answered **500 "Something went wrong"** | Now **503 "Service unavailable"** with `Retry-After: 10`, and no internal address in the answer (all services, through the shared error handler) |

## Not tested here

- Real AI writing and checking quality (needs keys and a budget).
- Scanned books (this book is digital, so OCR never ran).
- Picture questions made automatically from the book's figures (planned: book autopilot).
- The book's own Review Questions could be read like a past paper (with the Answer Key at the back). Not tried.

## How to repeat it

1. **Material library → Upload**, type Textbook, the PDF, its source and licence.
2. Wait for **Read** to finish (under a minute for this book), then **Approve all to review** and **Approve**.
3. **Material search**: ask a few questions you know the answers to.
4. **AI question writing**: pick a topic from the knowledge map and a difficulty, then **Check answers**.
