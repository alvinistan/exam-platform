# Chapters, subtopics and lessons from the syllabus

Added 9 December 2026. The tree and every section's lessons can come from prompts instead of being typed by hand.
Everything the AI makes is a **draft**. Nothing is published until an admin reviews it, as before.

## Before you start

1. **AI key.** In Admin → AI settings → Providers, choose **Add the key** for OpenAI (or Gemini) and paste it. It is
   checked with the provider and stored encrypted. (A key in the server's `.env` also works.) Never paste a key into a
   chat, ticket or commit.
2. **Model and budget.** In Admin → AI settings, add the model, choose it for **Writing**, and set a monthly budget.
   Paid calls stay off until a budget exists.
3. **Syllabus.** In Admin → Material Library, upload the syllabus PDF with type **Syllabus**, in a curriculum linked to
   the category. Approve it once the library has read it.
4. **Books (optional, recommended).** Upload the approved textbooks and notes to the same curriculum and approve them.
   The AI quotes their best passages for each subtopic.

## 1. Chapters and subtopics

Admin → Learning → the category → **Chapters and subtopics from the syllabus**.

1. Choose the syllabus and the level the chapters go in (for example AS Level).
2. Optionally give a page range (the subject content pages) and instructions (for example "AS Level chapters 1–11
   only"). At most about 120,000 characters are read at once.
3. **Check what it will cost**, then **Read the syllabus**. It takes about a minute.
4. Check the list:
   - **In the tree:** an item with that number exists already.
   - **Matches yours:** an item you made by hand in the same place has the same number or title. It takes the
     number, keeps its place, children and content, and keeps its title when **Keep my titles** is ticked.
   - **New:** the item will be added as a draft.
   - **Not found in the syllabus:** the title isn't in the pages word for word. These start unticked. Check them
     before adding.
   Open a subtopic's outcomes to read them.
5. **Add to the tree.** Each subtopic's learning outcomes are saved. They become its description and the ground the AI
   writes from. Running it again adds only what is missing and never deletes anything.

The prompt used is **Prompts → Syllabus → tree**. Edit it there (each save is a new version), or customise it for one
category. It can use `{{syllabus}}`, `{{material_title}}` and `{{instructions}}`. The platform adds the output format
itself and checks every title against the pages, so an edit can't make the tree accept invented chapters unnoticed.

## 2. The sections of each subtopic

In the tree, **Write with AI** on a subtopic, a chapter or a level writes every section of every subtopic in it.

- Each section uses its own prompt, and the most specific one that is on wins: subtopic, then chapter, subject,
  qualification, package, category, then every category. Write and improve them in **Prompts**, section by section.
- A section with no topic gets one, named after the subtopic.
- Topics that already have a lesson are left alone unless **Write again what is written already** is ticked.
- Sections that can't be written are listed with the reason: no prompt is on, or there is nothing to ground the
  lesson in.
- The dialog shows the number of lessons and the cost before anything runs. One click writes at most 300 lessons, so
  do a large subject a chapter at a time.
- While the dialog is open, each lesson that passes its checks is saved as a **draft** of its topic. If you close it,
  the writing goes on; add each finished lesson from its topic in the Content Studio.

**What the AI writes from.** With a knowledge package, the package, as before. Without one, it uses:

- the subtopic's learning outcomes from the syllabus (ids like `1.1.2`, which the lesson must cite);
- up to four passages from the category's approved textbooks and notes.

Past papers and mark schemes are never used. No other category's material is ever used.

## Review and publish

Open the topics (Topics, or the Content Studio), read each draft, edit it, and send it for review and publication as
usual.
