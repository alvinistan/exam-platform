# Exam categories: admin guide

An **exam category** (for example Cambridge, Edexcel, Local Examinations or School Examinations) is the place to
work on everything for that kind of exam: its curricula, books, past papers, images, AI question writing, and the
AI models and instructions used for it.

They are the same categories students browse on the site. Create, rename, order or archive them in
**Admin → Categories**. None are built in: add the ones you need.

## 1. Open a category

**Admin → Categories → Open** (or click the category's name). The workspace has these sections:

| Section | What you do there |
|---|---|
| **Overview** | Counts of what is filed here, the guidance for admins, which AI models write and check questions, and the category's exams |
| **Curricula** | Add a curriculum (exam board, level, subject) to this category, edit one, or **move an existing curriculum here** |
| **Books and notes** | Upload and open textbooks, notes and syllabuses. Only approved ones are used to write questions |
| **Past papers** | Upload papers and mark schemes, and see the papers already read. **Read a past paper** opens the past papers page |
| **Image library** | Upload diagrams and pictures and see small previews. **Label** a diagram's parts with letters to make questions from it (`IMAGE_LABELS_GUIDE.md`) |
| **AI writing** | See the questions written for this category and **Write questions** (only this category's topics are offered) |
| **AI and instructions** | The category's own AI models, notes for the AI, and guidance for admins |

Everything is filed under a **curriculum**, and a curriculum belongs to one category. So start with **Curricula**:
existing curricula from the material library can be moved in, and new ones are created in this category.

## 2. AI models for this category

In **AI and instructions → AI models**:

- **Model for writing questions** and **Model for checking questions**: leave them on **Site default** to use the
  choice in **Admin → AI settings**, or choose a model for this category only (for example a stronger model for
  Cambridge A Level).
- The checking model can't be the writing model, and must come from a **different provider** (for example Gemini
  writes, OpenAI checks). Tick **Allow the same provider** only if you have no other provider.
- Models are added, priced and turned on or off in **AI settings**. Budgets are shared by all categories.

## 3. Instructions for the AI

- **For writing questions:** added to every writing request in this category, for example "use Cambridge command
  words (state, describe, explain); SI units; British spelling".
- **For checking questions:** added to every check, for example "flag anything outside the 2025 syllabus".

They are preferences. The fixed rules (use only the approved pages, one correct answer, no "all of the above",
and so on) always come first, and nothing in a note can turn them off. A note for one request can still be added
when you click **Write questions**.

## 4. Guidance for admins

Free text shown on the category's **Overview**: the steps your team should follow, which syllabus is current, who
to ask. It is never sent to the AI.

Click **Save**. If someone else saved in the meantime, you are asked to reload first.

## 5. Deleting a category

**Admin → Categories → Delete** removes a category with everything in it, **for good**: its exams, the subjects only
those exams use (with their modules, topics, questions in both banks and pictures) and its import files. Use it for
test or mistaken categories (for example the old "G.C.E. Ordinary Level" sample, or a book autopilot test run). For
anything students have seen, use **Archive** instead.

The dialog first shows what would be deleted and what would be kept. It can't be deleted while:

- an exam in it is **published** (archive the exam first);
- an exam in it has **attempts**, by students or guests, or a student used or bought it (nothing a student did or paid
  for is ever deleted, so archive it instead; guest visits are removed after 7 days);
- a **plan or offer** includes its exams or is grouped under it (remove them from the plan first).

Subjects that another exam also uses are kept, with their questions. The category's curricula, books and past papers
stay in the AI library without a category (move them into another one), and its AI settings are deleted. Type the
category's name to confirm. The deletion is recorded in the audit log.

