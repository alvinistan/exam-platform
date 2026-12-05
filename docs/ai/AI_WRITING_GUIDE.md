# AI question writing: admin guide

Open **Admin → AI question writing**. AI writes multiple-choice questions for one topic, using only approved
material linked to it on the knowledge map. Every question names the pages it was written from.

> Students never see these questions. They wait as **drafts** in the Temporary AI Bank. The answer is only the
> writer's proposal: a different AI model checks it (section 5) and a person reviews it (Phase 9) before it can go to
> the question bank.

## 1. Before you start

1. **Material:** the curriculum's textbook, notes or syllabus is uploaded, read and **approved** in the material
   library. Past papers and mark schemes are never used for writing.
2. **Knowledge map:** the chapter, topic or concept you want is **approved** on the knowledge map, and has sources.
3. **AI settings:** a model is chosen for **Writing questions**. A paid model also needs a price and a budget above
   $0 (month, day and per job). Free models don't use the budget.

## 2. Write questions

Click **Write questions** and choose:

- **Curriculum** and **Topic** (only approved items of the knowledge map are listed, with their number of sources).
- **What to write:**
  - **New questions about the topic**, or
  - **Variations of one question**: type the question, its options and the correct answer. The AI keeps the idea
    and changes the numbers, wording or context. Copies of your question are dropped.
- **How many** (1–50) and **difficulty** (simple, medium, hard, or mixed).
- **Note for the writer** (optional), for example "use Sri Lankan place names". The safety rules always win over the
  note.

Click **Check the cost**. You see the model, the pages that will be used, the most AI calls it can make, and an
estimate of the cost with what is left of your budget. Nothing is sent or charged yet. If something stops it (no
model, no key on the server, no evidence, not enough budget), the reason is shown and **Start writing** stays off.

Click **Start writing**. The page updates by itself. **Stop** ends a running request; questions already written
are kept.

## 3. What the automatic checks do

Before a question is kept, rules (no AI) drop it if it has:

- no question text, fewer or more than four filled options, or two options the same;
- an answer that isn't one of the options, or no explanation;
- "all of the above" or "none of the above";
- a need for a picture or diagram;
- no page cited, or a cited page it wasn't given;
- the same text as your seed question, or as a question already written for this curriculum.

The page says how many were dropped and why. A question is kept **with a warning** when few of the answer's words
appear in the pages it cites, or when its difficulty isn't the one you asked for. Check those carefully.

## 4. Check the drafts

Each question shows its options with the **proposed answer** highlighted. Open **Explanation and sources** to see
the explanation, key points and the pages it came from (click a book title to open it in the library).

- **Reject** a bad question. Say why: the reasons help improve the writing.
- **Restore** a rejected question if you change your mind.

## 5. Check the answers with a second model

In **AI settings → Model for each task**, choose a model for **Checking questions**. It can't be the writing model,
and it must come from a different provider (for example Gemini writes, OpenAI checks) unless you allow the same
provider there.

On a request's page, **Independent answer check → Check answers** shows the model, how many questions and the cost.
Nothing is sent until you click **Start checking**. The checking model answers each question **without seeing the
proposed answer**, using only the pages the question cites, and quotes the words that prove its answer.

Fixed rules, not the AI, give each question a result:

| Result | Meaning | What to do |
|---|---|---|
| **Checked: agrees** | Same answer, and its proof is word for word in the pages | Still read it before approving |
| **Agrees, with remarks** | Same answer, with a remark (proof not found word for word, unsure, wording, weak options…) | Read the remarks |
| **Answers differ** | The checker chose another option (shown with a dashed red border) | **Decide the answer** after reading the pages |
| **Failed the check** | More than one correct option, no correct option, or something wrong | Usually **Reject** |
| **Not enough evidence** | The pages don't prove the answer, or were removed | Reject, or check the book yourself |

**Decide the answer** lets you keep the writer's answer, take the checker's, or choose another option, with a note.
The question then shows "Answer decided by an admin". **Check again** checks one question again (for example after
the material changed); **Check all again** checks every draft. Earlier checks are kept.

Two AI models agreeing is not proof. A person still reviews every question before students see it.

## 5a. Send questions to the question bank

A draft is **ready** when the check agreed (with or without remarks), or when you decided its answer. Other drafts
show **Not ready** and why.

1. On the request's page, **Question bank → Send ready questions**.
2. Choose the **exam topic** the questions belong to (the one with the same name is suggested) and the bank:
   **Main** (paid exams) or **Free Public** (the free bank).
3. **Send**. Each question becomes a **draft** in that bank, marked "ai written", with where it came from. Here it
   shows **In the question bank** and can't be changed any more; change it in the question bank instead.

Nothing is published yet. The questions wait in **Review AI questions** until a person approves them (see
`REVIEW_GUIDE.md`). If the page says "Sending isn't set up on this server", the server needs
`KNOWLEDGE_SERVICE_CLIENT_SECRET` (see `DEPLOYMENT_PHASE_9.md`). If sending stops part-way, send again: questions
already sent are never made twice.

## 6. If it goes wrong

| What you see | What to do |
|---|---|
| "No model is chosen for writing questions" | AI settings → Model for each task → Writing questions |
| "The … key isn't set on the server" | The server's `.env` needs the provider key; ask whoever runs the server |
| "Paid AI calls are blocked: the monthly budget is $0" | AI settings → Budgets, or choose a free model |
| "No approved textbook, notes or syllabus is linked to this topic yet" | Approve the material, then **Index again**, and approve the topic on the knowledge map |
| "Stopped early" | The budget ran out or the provider refused. The questions written are kept |
| Few questions passed the checks | Choose a narrower topic with more pages, or ask for fewer questions |
| "No model is chosen for checking questions" | AI settings → Model for each task → Checking questions |
| "The checking model is the model that wrote these questions" | Choose a different checking model |
| "Sending isn't set up on this server" | Ask whoever runs the server to set `KNOWLEDGE_SERVICE_CLIENT_SECRET` |
| "The question bank isn't answering" | Try again later; nothing is lost |
| "Not checked (n): the checker's reply wasn't usable" | **Check again** on those questions; if it keeps happening, try another checking model |
