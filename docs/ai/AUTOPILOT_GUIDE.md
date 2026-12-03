# Book autopilot guide

The book autopilot makes a whole exam from one approved book with a single start. It creates the exam and its topics,
writes questions for every topic at a mix of difficulties, has the second AI model check every answer, and puts the
ready questions in the Free Public and Main banks. **Nothing reaches students without a person:** the exam stays a
draft, and every question waits in the review queue.

## Before you start

1. The book is in the **Material library**, read, its chapters and topics approved, and the material approved. It is
   indexed right after approval (a minute or two for a 1,500-page book).
2. **AI settings:** a model for writing questions, a different provider's model for checking answers, and a budget
   for paid models.
3. Sending to the question bank is set up on the server (`KNOWLEDGE_SERVICE_CLIENT_SECRET`).

## Start a run

1. Open the book in the **Material library** and choose **Make an exam from this book**.
2. Give the exam a title, and choose a category or type a new one.
3. **Questions per topic** (1–30) and the **mix**: Simple, Medium and Hard, adding up to 100%.
4. **To the Free Public bank:** the share of ready questions for guests; the rest go to the Main bank.
5. **Picture questions per topic** (0–5, default 2): questions that show one of the book's own figures. See below.
6. **Preview:** shows the chapters and topics it will make, how many questions, the estimated writing cost, and
   anything that stops it. Nothing is created or called yet.
7. **Start.** The exam, its subject, a module for each chapter and a topic for each chapter part are created now, as
   you. Then the run page opens.

## What it makes

| Book | Exam |
| --- | --- |
| The book's subject | One subject |
| Each approved chapter | A module |
| Each approved part of a chapter (1.1, 1.2 …) | A topic. A chapter without approved parts becomes one topic. "Introduction" isn't a topic of its own |
| Parts left out when reading (Key Terms, Review Questions, Index …) | Nothing |

## Picture questions

For a PDF book, the run first looks for the book's figures (a few minutes for a big book, once per file):

- A figure is the largest picture on a page that has **exactly one** caption starting a line, like
  "Figure 4.7 A plant cell …". Pages with two or more captions are left out, because which picture goes with which
  caption can't be told for sure. Small pictures (icons, logos) are left out too.
- Each topic gets up to your number of picture questions from figures on its own pages: *"Look at Figure 4.7 from the
  book. Which description matches it?"*, with the figure shown. The right option is the first sentence of its
  caption; the other options are captions of nearby figures.
- No AI writes them, so they cost nothing. The second model still checks each answer against the page, and a person
  reviews it with the picture before students see it.
- In the writing request they show with their picture, and the bank question carries the picture and its tag
  "book figures".
- Books where figures are drawn as vector art (not pictures), or captions aren't at the start of a line, give fewer
  or no picture questions. Labelled diagrams from the image library still work for those.

## The run page

- Progress, and per topic: **Waiting → Writing → Checking answers → Sending → Done** (or Skipped / Failed, with the
  reason).
- Totals: written, sent to the Free Public bank, sent to the Main bank, and **waiting for you to decide** (the checker
  didn't confirm the answer: open the topic's writing request to decide).
- **Stop** ends the run; questions already sent stay in the banks.
- Three topics are worked on at a time, so a big book takes a while (most of it is waiting for the AI provider).

## After the run

1. **Review AI-written questions** (reviewers or admins): approve or send back each one.
2. An admin publishes them.
3. Open the exam (it's a draft): check its modes and settings, and publish it when ready.

## Good to know

- Budgets still apply: when a limit is reached, writing stops and the affected topics fail with the reason.
- With a $0 budget only free models run.
- Running it twice on the same book makes a second exam, and repeated questions are refused as duplicates.
- Picture questions come on top of "questions per topic"; a topic without a figure on its pages simply gets none.
