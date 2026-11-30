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
5. **Preview:** shows the chapters and topics it will make, how many questions, the estimated writing cost, and
   anything that stops it. Nothing is created or called yet.
6. **Start.** The exam, its subject, a module for each chapter and a topic for each chapter part are created now, as
   you. Then the run page opens.

## What it makes

| Book | Exam |
| --- | --- |
| The book's subject | One subject |
| Each approved chapter | A module |
| Each approved part of a chapter (1.1, 1.2 …) | A topic. A chapter without approved parts becomes one topic. "Introduction" isn't a topic of its own |
| Parts left out when reading (Key Terms, Review Questions, Index …) | Nothing |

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
- Picture questions from the book's figures aren't made yet. Labelled diagrams from the image library still work as
  before.
