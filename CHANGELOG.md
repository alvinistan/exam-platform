# Changelog

## AS and A Level under one subject (30 Dec 2026)

New database migration: content `V8` (it only adds a column). Nothing changes on a site until an administrator splits a
subject.

- **Administration → Learning → Split into AS and A Level.** Puts a level between a subject and its chapters. Chapters keep
  their links, lessons and numbers, students keep their progress, and the free chapters are still counted once for the
  whole subject.
- **Two cards, one subject.** On the home page, the course list, the course page, the dashboard and My progress.
- **Progress for each course.** Lessons completed out of all published ones (`GET /api/lessons/categories/{id}/progress`).
- **Chapter numbers** are no longer shown twice ("1. 1. Cell Structure").

## Home page: exam types, categories and gradients (30 Dec 2026)

New database migration: catalog `V12` (it only adds).

- **Three types of exam.** Always explained; a type that no published exam offers is marked "Not open yet".
- **Learning topics.** Choose a category, then a course, to see its chapters. It all comes from Administration → Learning.
- **Administration → Appearance.** A gradient for the home page (ready-made or two colours of your own, with a
  direction), how dark it is, and how strong a tint of it lies behind the rest of the page.
- **Green.** The site starts in emerald green. A look saved by an administrator stays as it is.

## New home page, student reviews and student count (29 Dec 2026)

New database migrations: catalog `V10`, `V11` (they only add).

- **Home page.** What a topic can include, the chapters of the first course, the five exams published last, the plans on
  sale, reviews and common questions, with parts sliding in as they are scrolled to. Only published things are shown, and
  nothing moves for people who asked their device for less motion.
- **Administration → Student reviews.** An administrator adds what a real person wrote after confirming their permission.
  The section is hidden while there are none.
- **Student count.** Active students with an account plus the students taught before the site, a number administrators
  enter in Appearance. Shown from 67 upwards.
- **Administration → Appearance.** The home page can have its own colour.
- **API.** `GET /api/reviews`, `GET /api/users/total`, `GET /api/exams?newest=true`, `/api/admin/catalog/reviews`.

## Longer exams and a Biology sample exam (29 Dec 2026)

- Students can choose 40, 50 or 60 questions when an exam type allows that many. The list used to stop at 30.
- `content/biology-9700-sample-exam`: 40 original AS Biology questions, ready to import.

## Production branch for edubito.com (29 Dec 2026)

- After a release passes on the test site, the `production` branch moves to the same commit and https://edubito.com gets the
  same images by itself. The server's identity is checked and its databases are saved first. Setup:
  `docs/operations/PRODUCTION.md`.
- A deploy under way is finished instead of being cut off by the next push.

## Enlarged text on phones (29 Dec 2026)

- The exam start page, dashboard and results no longer scroll sideways on a narrow phone with text at 200%. The browser
  test now waits until a page has settled before measuring it; it used to miss these.

## Apple and email sign-in, keys in the admin area (29 Dec 2026)

ADR-024. New database migrations: identity `V4`, billing `V9` (they only add). Nothing changes for students until an
administrator saves and switches on the new details.

- **Sign in with Apple** and **registration by email** beside Google, with "Forgot your password?". One person keeps one
  account whichever way they sign in. Administrators and reviewers use Google or Apple only.
- **Administration → Sign-in & payment keys.** Google, Apple, the mail account and PayHere, with the addresses to copy into
  each provider's own pages. Secrets are encrypted and never shown again.
- **Account page.** Shows how the account signs in, and lets a student add or change a password.
- **Server settings (optional).** `SETTINGS_SECRET_KEY`, `IDENTITY_IGNORE_SAVED_SETTINGS`, `PAYMENTS_IGNORE_SAVED_SETTINGS`.

## Weak connections, enlarged text and end-to-end checks (29 Dec 2026)

Design review batch 6 (web and tests only). Full record: `docs/testing/design-review-acceptance.md`.

- **Weak connections.** Something shows on screen in about half the time; course pages download about 110 KB less, because
  the formula engine loads only with a formula. Pages move less while loading.
- **Failures.** An offline bar; "This page didn't load" with a retry in place of a developer error; missing question
  pictures are announced and can be loaded again.
- **Enlarged text.** The exam setup page no longer scrolls sideways with text at 200%.
- **Tests.** Seven new browser journeys in `e2e/tests/07-redesign.spec.ts`.

## Dashboard, progress, saved lessons, pricing, sign-in and account (29 Dec 2026)

Design review batch 5 (web only: sign-in, access rules, checkout, payments and the API are unchanged).

- **Dashboard.** Unfinished sessions come first and stay in reach when the figures fail to load; then the courses,
  recommended practice, saved lessons and recent results. Accuracy shows its counts, and nothing marked shows as "–".
- **Progress.** Every figure says how many answers it rests on. Sessions are a list with date, kind and size; a chart
  appears only from three sessions of the same kind. Lesson completion is kept apart from practice.
- **Pricing.** Each plan names the lessons it opens, or says paid lessons are not included. Plans can be compared but not
  chosen while payments are off. Checkout repeats what the plan includes and that nothing renews.
- **Sign-in and account.** Clearer purpose and errors; account settings split into profile, access, plan, billing and
  privacy; the last plan's end date; deleting an account says what is lost.

## Practice, mock exams and results (29 Dec 2026)

Design review batch 4 (web only: scoring, timing, question selection, access and the API are unchanged).

- **Check answer.** A tap no longer answers a one-answer question; the student presses "Check answer" (owner decision).
  Choices are kept while moving between questions, a failed check keeps the choice, and an unchecked choice is sent when
  time runs out. The result shows straight under the options, then why it is correct, and stays until "Next question".
- **Setup.** Topics follow the exam's own structure, and "Your session" sums up topics, length, when answers are shown and
  the clock. New names: Topic Practice, Timed Mock Exam (a custom format, not an official paper), Adaptive Practice.
- **Mock.** "Review and submit", unanswered counts, a tick as well as a colour in the question map, and "Saved".
- **Results.** "3 of 5 correct"; marks only when they differ from the count. A topic is called one to revisit only after
  three answers on it, with the counts, and a button to practise just those topics.

## Lesson pages (29 Dec 2026)

Design review batch 3 (web only: no API, database, access or content change).

- **Resources in three groups.** Learn, Revise and Practise, with everyday names: Concept Notes, Visual Learning, Worked
  Calculations, Practical Skills, Memory Boosters, Common Confusions, Recall Check, Exam-style Practice, Common Mistakes.
  A section renamed in Admin → Learning keeps its own name; keys, addresses and chapter layouts are unchanged.
- **Only what is there.** A page opens on Concept Notes, or the first resource with a topic. Empty ones are named in one
  line; an address that asks for one still opens it. Administrators' preview shows all of them. Phones get one list.
- **Reading.** One column up to 720 px, larger text, "In this lesson" for long lessons, tables that scroll inside
  themselves with named headers, and pictures that open larger or say what they show if they don't load.

## Admin → Appearance (29 Dec 2026)

- **Colours, layout and logo without a developer.** Six ready colours (two blues, navy, violet, plum, teal) or your own;
  button shape; page width; home page and chapter list layout; logo upload, with or without the name. Tried in a preview,
  then saved for everyone. A colour that white button text can't be read on is refused, by the page and by the server.
  Green, red and amber never change: they mean right, wrong and careful.
- catalog-service: `GET /api/appearance` (public), `PUT /api/admin/catalog/appearance` (ADMIN, If-Match, audited),
  migration V9 (`catalog.site_appearance`, one row). The gateway has a new route, so deploy catalog, gateway and web
  together. Nothing to configure; the site starts in the earlier blue (#0b3efb, owner decision).

## Course-led home, catalogue and chapter pages (29 Dec 2026)

Design review batch 2 (web only: no API, database, scoring, access or payment change).

- **Home.** "Learn the concepts. Build your exam confidence.", then the published course or courses. Exams, exam types and
  the steps about practice appear only once an exam is published. New: How it works, and common questions.
- **Courses.** /learn lists courses, not exam boards. A course is the item that holds chapters (a subject) inside its
  category; nothing is stored for it. To show a full name, name the subject in full in Admin → Learning: "Cambridge
  International AS & A Level Biology (9700)". Several subjects in a category each get `?course=`; old addresses work.
- **Chapters.** A compact chapter list, and topics first on the chapter page. The resource cards that always opened the
  first topic are gone; resources are on each topic. Codes such as "C01 -" are hidden from students, not removed.

## Edubito look, navigation and honest empty pages (29 Dec 2026)

Design review batch 1 (web only: no API, database, scoring, access or payment change).

- **Name and look.** Students see Edubito with the owner's symbol, page titles and favicon to match, and the "Academic
  Clarity" colours. The footer copyright and payment receipts keep Leenex Labs (owner decision).
- **Navigation.** Signed in: Dashboard, Courses, Practice, Progress, as a bottom bar on phones except during a question
  set. Visitors see Courses, plus Practice once an exam is published and Pricing once a plan can be bought. Saved lessons
  and Pricing are in the account menu. Every address works as before.
- **Nothing leads to an empty page.** Home, the dashboard, progress, pricing and the exam list link only to what is
  published, and say plainly what isn't available yet.


## Paid checkout off instead of a stopped service (27 Dec 2026)

- **Cause of the failed deploys since 18 Dec:** the new server runs the `prod` profile with `PAYMENT_PROVIDER=TEST`, which
  subscription-service refused to start with. That also stopped the gateway from starting.
- It now starts with paid checkout off: plans are shown, checkout answers 503, the checkout page says paid plans aren't
  open yet, and test payments stay impossible in production. Setting up PayHere turns selling on.
- A failed deploy no longer leaves the gateway and web app stopped.

## A failed deploy says why (27 Dec 2026)

- When a service doesn't become healthy, the deploy log now shows its error lines and, for subscription-service, which
  payment settings it was given (secrets hidden). `infra/scripts/explain-unhealthy.sh` does the same by hand.
- main now has the production server's deploy files, which were only on `deploy`.


## AI keys in AI settings (9 Dec 2026)

- **Admin → AI settings → Providers → Add the key.** Paste an OpenAI, Gemini or OpenAI-compatible key. It is checked
  with the provider, then stored encrypted (AES-256-GCM) and never shown again: only its last four characters. It is
  used instead of the `.env` key at once; removing it goes back to `.env`. Every change is recorded. ADR-023,
  knowledge V21.


## Chapters, subtopics and lessons from the syllabus (9 Dec 2026)

- **Tree from the syllabus.** Admin → Learning → category: the AI reads an approved syllabus from the Material Library
  (with an editable "Syllabus → tree" prompt) and lists its chapters, subtopics and learning outcomes. Every title is
  checked against the pages, and ones that aren't found start unticked. Items made by hand are matched by number or
  title and keep their place (and their titles, if chosen). Only what the admin ticks is added, as drafts.
- **Write with AI.** On a subtopic, chapter or level: every section of every subtopic in it is written with its own
  prompt. Missing topics are added, written ones are skipped, and the cost is shown first. Each lesson is saved as a
  draft as it passes its checks. Without a knowledge package, the AI writes from the subtopic's syllabus outcomes and
  the category's approved books.
- Prompts can use `{{objectives}}` for the syllabus outcomes. "Add AS Level" is no longer shown as "Add as level".
- `docs/learning/SYLLABUS_AND_AI_WRITING.md` explains it.

## Learning and AI start on the live server (8 Dec 2026)

- **Deploy adds Learning and AI itself.** A second compose file, `infra/compose/docker-compose.learning.yml`, is copied
  to the server and merged with the server's own file, which isn't changed. It adds knowledge-service, content-service
  and the pgvector database image. The deploy adds any missing settings to `.env` with random values (after a backup),
  creates the two databases if needed, starts all ten services, and fails if one isn't running.
  `docs/learning/SERVER_SETUP.md` explains it.
 

## Navbar Learning menu, Tabs layout and live-site fixes (7 Dec 2026)

- **Navbar:** Dashboard, Exams, Learning, Pricing. Learning is a menu: All lessons, Saved lessons, and each section of
  every category with lessons (Learn, Memory Booster, Don't Confuse, …), from the server, in the admin's order.
- **One section at a time:** a new **Tabs** page layout, now the default (categories on Scroll moved to Tabs; chapters
  with their own layout keep it). A section from the menu opens on its tab, and Previous and Next stay on it.
- **Live site:** Learning answered 503 because the server's compose file has no content-service or knowledge-service.
  `docs/learning/SERVER_SETUP.md` gives the exact additions; the deploy job now fails with a clear message when a
  service isn't running. The Learning request is retried once instead of three times.
- From #82: phone header row, formulas shown once, long words wrap in lesson tables.

## Learning area — Phase 12 (production readiness)

- **Categories stay apart.** New tests run a second category with its own levels and sections beside the Cambridge
  one and check that nothing crosses between them: sections, topics, pictures, review, student pages, saved lessons
  and deleting a category.
- **Rate limit** on students' lesson writes (Mark as done, Save): 60 a minute.
- **Accessibility checks** (axe, WCAG 2.2 A/AA) now cover the Learn pages, the Learning admin screens, the Content
  Studio and lesson review.
- **Security review** (`docs/learning/SECURITY_REVIEW.md`) and **release checklist** (`docs/learning/RELEASE.md`).

## Learning area — Phase 11 (pilot: Cambridge Biology chapter 1)

- **Pilot tool** (`tools/learning-pilot`): takes C01-S01 to C01-S04 from the knowledge package to lessons waiting for
  review, then checks them as a student once people have published them. It never approves or publishes, and running
  it again is safe. A local dry run with stand-ins passed end to end; results in `docs/learning/PILOT_C01.md`.
- **AI writing follows the platform's format.** The shared Learn prompt asks the model for files it doesn't have and
  for a preview, a JSON copy and a note; the platform's output rules now take precedence, so a real model replies in
  the shape the site can use.
- **The AI's note to the reviewer.** The model can add a note on coverage, open questions and missing figures. Admins
  see it in Write with AI and reviewers in Review lessons; students never see it.

## Learning area — Phase 10 (progress, saved lessons and exam practice)

- **Mark as done.** Each published topic has **Mark as done**. The page shows how many of its topics are done, and the
  chapter page shows it for every subtopic. When a lesson is published again after a student finished it, the topic
  says **Updated since you read it**.
- **Save.** Students can save a page or a single topic and find them under **Learn → Saved lessons**.
- **Practise with exam questions.** Admins link a subtopic to exam topics (Topics page → **Exam practice**). Students
  get a link that starts Practice mode with those topics already chosen. Only published exams of the same category
  are shown, and renamed or deleted exams are kept in step automatically.
- **Media.** A picture or PDF that students can see in a published lesson can't lose its known rights or its check.
- content-service V6 (progress, bookmarks, exam links, its own event feed with LessonTopicCompleted); identity client
  `content-service` gets scope `catalog.internal`; 16 schema checks, contract updates, tests.
- **Existing servers:** see `docs/learning/DEPLOYMENT_PHASE_10.md` (no new secrets).

## Learning area — Phase 9 (review and publication)

- **Send for review.** A saved draft goes to review from the Content Studio. It is checked again first; a draft with
  problems, or an empty one, stays a draft.
- **Review lessons.** Reviewers and admins have **Review lessons** in the account menu.
  - Read the lesson as students will, see what changed since the published version, and where any AI output came
    from.
  - **Approve**, **Send back** with a note (it becomes a draft again, with the note shown to the author), or
    **Reject** with a reason (final).
- **Publish.** Admins publish approved versions from the studio or the review screen. Publishing waits until every
  file the lesson uses has known rights and is checked, and lists the ones that aren't.
- **Put back and unpublish.** A replaced or archived version can be put back in front of students; a published lesson
  can be unpublished with a reason.
- **Students read lessons.** Published lessons now appear under their topics, with equations, pictures, downloads
  and practice questions to try. Paid chapters stay locked; nothing of their lessons is sent. The admin preview shows
  the newest version of each topic, labelled.
- One version at a time: while a version is in review or approved, a new draft waits.
- content-service V5 (allowed moves, one version in progress); gateway route for `/api/review/lessons/**`; 9 schema
  checks, contract updates, tests.
- **Existing servers:** see `docs/learning/DEPLOYMENT_PHASE_9.md` (no new secrets).

## Learning area — Phase 8 (writing lessons with AI)

- **Write with AI** in the Content Studio, for the topic that is open.
  - It shows which prompt applies, the approved knowledge records it will quote (only the category's own package;
    AS leaves out A Level), the model and the estimated cost, and anything in the way.
  - **Generate** queues the request and shows it while it is written.
  - If a published or approved version already came from the same prompt, it asks before writing again.
- **Checked output.** The reply must use only blocks the section allows, cite only the records it was given (never
  A Level ones for AS), and stay within the prompt's length. Output that fails is kept to inspect but can't be used.
- **Drafts only.** Ready output can be inserted at the cursor, put in place of the selection, added to the end of the
  draft, or used to start a draft. It always stays a draft until review and publishing (next phase).
- **Traceable.** Each draft records which prompts and models wrote parts of it, the knowledge records cited, the
  package version and the AI cost. The exact texts the model saw can be read back.
- Prompts that have been used can no longer be deleted (archive them instead).
- knowledge-service V19 (`lesson_generation_request`); content-service records AI provenance on drafts. 11 schema
  checks, contract updates, tests (including evidence from the real Cambridge package).
- **Existing servers:** see `docs/learning/DEPLOYMENT_PHASE_8.md` (no new secrets).

## Learning area — Phase 7 (the Content Studio and lesson media)

- **Write lessons.** Admin → Learning → *category* → **Content Studio**, or **Write** on any topic.
  - Pick a subtopic and one of its topics; the editor offers only the blocks that topic's section allows: headings,
    text with links, lists, tables, images, equations, callouts, summaries, dividers, practice questions and PDF
    downloads.
  - Drafts save themselves a few seconds after each change. Two people editing the same draft can't overwrite each
    other unknowingly: the second is asked whose version to keep. Nothing typed is lost when the connection drops.
  - The side panel shows the draft's checks, its versions and history, and the subtopic's approved knowledge records.
- **Lesson rules on the server.** Every save is checked against the block list and the section, and anything else
  (scripts, unknown formatting, unsafe links) is refused or dropped. A version that has left draft can never change.
- **Media library.** Admin → Learning → *category* → **Media**.
  - Upload images (PNG, JPEG, WebP) and PDFs. Images are cleaned on upload; PDFs with scripts or attachments are
    refused.
  - Record each file's alt text, caption, rights, licence and knowledge records, and mark it checked. A lesson can be
    published (next phases) only with files whose rights are known and that are checked.
  - Files in use can't be deleted.
- content-service V4 (`content_document`, `document_version`, `version_event`, `media_asset`) and a `contentmedia`
  volume; 29 schema checks, contract updates, tests.
- **Existing servers:** see `docs/learning/DEPLOYMENT_PHASE_7.md` (no required secrets; one optional).

## Learning area — Phase 6 (the prompt store)

- **Prompts for each section.** Admin → Learning → *category* → **Prompts** (or **Prompts** on a section).
  - Each section has its own prompts, grouped by key.
  - A prompt applies to every category, the category, the knowledge package, a qualification (AS or A Level), a
    subject, a chapter or a subtopic. For each key, the most specific prompt that is on applies.
  - "Which prompt applies" shows the result for any subtopic, and the prompts it replaces.
- **Versions.** Each save makes a new version that never changes afterwards. "Use version n" goes back to an older one.
- **Safe templates.** Only whitelisted `{{variables}}` are allowed (shown beside the editor). Unknown ones are refused
  before saving. Values are filled in as plain text.
- **Settings per version.** Output format (lesson blocks, or JSON with a schema), knowledge used, qualification,
  temperature, output limits.
- **Briefs and preview.** Per-subtopic briefs fill `{{brief}}`. Preview renders a prompt for any subtopic.
- **Customise.** Copies a prompt to a narrower scope without changing the original. Prompts can also be archived,
  restored and deleted.
- **Import prompts from the package.**
  - The Cambridge P01 Learn prompt arrives with its 67 subtopic briefs.
  - The 27 P02 Memory Booster prompts arrive turned off until their master framework is supplied.
  - Repeating the import only adds versions where the package text changed.
- knowledge-service V18 (`prompt`, `prompt_version`, `prompt_brief`); 26 schema checks, contract updates, tests
  against the real package.
- **Existing servers:** see `docs/learning/DEPLOYMENT_PHASE_6.md` (no new secrets).

## Learning area — Phase 5 (page layouts, lesson pages and paid chapters)

- **Lesson pages for students.** A subtopic opens from its chapter page and shows its sections and topics. Signed-in
  students read the first chapter of every subject for free; visitors are asked to sign in.
- **Scroll or Accordion, per chapter.** Admin → Learning → *category* → **Layout** on a chapter:
  - choose the category default, Scroll or Accordion;
  - for Accordion, choose one or several sections open at a time, and which section opens first;
  - also on this page: the chapter's section order and visibility, Reset, a warning before leaving unsaved, and
    Preview as a student.
  - Changing the category's default layout says how many chapters follow it before saving.
- **How each layout works.**
  - Scroll: the sections run one after another, with a section index (sticky on wide screens, chips on phones).
  - Accordion: the section headings are buttons, and the arrow keys, Home and End move between them.
  - Previous and next links run through the subtopics in reading order.
- **Paid chapters.**
  - Plans gain **Learning (lessons)**: none (the default, so existing plans don't change), every category, or chosen
    categories. Pricing shows it.
  - What a student buys is copied onto their access, so later plan changes don't alter it. Manual grants can include
    every lesson.
  - A paid chapter is checked with the student's plan on every page. Without a plan, or when the plan can't be
    checked, it shows its titles locked with a link to Plans, never its content.
- subscription-service V8 (`learning_scope` on plans and entitlements, `plan_learning_category`,
  `entitlement_learning_category`) and `POST /internal/learning-access-decisions`.
- content-service V3 (`display_setting`, linked only to its chapter and section).
- New identity client `content-service` (scope `billing.learning-access`).
- 15 schema checks, contract updates, a browser test, a smoke check.
- **Existing servers:** see `docs/learning/DEPLOYMENT_PHASE_5.md` (one new secret, `CONTENT_SERVICE_CLIENT_SECRET`).

## Learning area — Phase 4 (sections and topics)

- **Sections are data.** Every category with Learning starts with its own copy of nine sections: Learn, Memory
  Booster, Don't Confuse, Image Challenge, Calculation Master, Practical Master, Active Recall, Exam Practice and
  Mistake Revision.
  - In Admin → Learning → *category* → **Sections**, the admin renames, reorders, turns off, hides from students,
    deletes or adds sections.
  - Each section has an icon and the kinds of blocks its pages may use.
  - Missing defaults can be added back.
  - Another category can have a completely different set.
- **Overrides in the tree.** **Sections** on any subject, chapter or subtopic changes the order, names and visibility
  for it and everything inside it, for example hiding Calculation Master in a chapter with no calculations. Anything
  left on "Same as above" keeps following the category.
- **Topics.** **Topics** on a subtopic opens its sections with their topics (for example Learn → Core Explanation, Key
  Concepts, Worked Example). Topics can be added, edited, reordered and deleted, and copied to the rest of the chapter
  or subject in one step. Duplicate titles are skipped.
- content-service migration V2 (`section_definition` with the nine templates, `section_override`, `section_topic`),
  17 schema checks, `contracts/lesson-blocks.json`, contract updates, a browser test.
- **Existing servers:** see `docs/learning/DEPLOYMENT_PHASE_4.md` (no new secrets or containers).

## Learning area — Phase 3 (knowledge packages)

- **Knowledge packages, in Admin → Learning → *category*.**
  - Upload a package zip (such as the Cambridge Biology 9700 developer handover).
  - It is read safely and checked in full before anything is saved: files, JSON schemas, counts, hashes, manifest
    hashes, allowed statuses, source lines and references (the same checks as the package's `verify_handover.py`).
  - If any check fails, nothing is stored and the screen lists what failed.
  - Canonical ids (`C01`, `C01-S02`, `C01-S02-K003`) are kept unchanged.
  - History, QA and developer files are recorded by hash only and never used as knowledge.
- **Versions.** A new version becomes the active one and older versions are kept. Any version can be made active
  again. Importing the same version twice changes nothing.
- **Browse the package.** Chapters, subtopics and records; each record shows the line of the approved chapter file it
  comes from, with its links and mandatory prerequisites.
- **Create chapters and subtopics** from the package in the lesson tree, as drafts, under the subject the admin
  chooses. Running it again only updates titles; nothing is moved or deleted.
- **Category isolation.** A category only ever sees its own packages; records are never looked up in another
  category's package.
- knowledge-service migration V17 (seven tables), 20 schema checks, contract updates for knowledge-service and
  content-service. The real Cambridge package imports with 19 chapters, 67 subtopics and 391 records.
- **Existing servers:** see `docs/learning/DEPLOYMENT_PHASE_3.md` (no new passwords or containers).

## Learning area — Phase 2 (content-service)

- **New Learn area, managed in Admin → Learning.** Per category, the admin sets:
  - whether it shows under Learn;
  - how many chapters per subject are free (default 1, the owner's decision);
  - the default page layout (Scroll or Accordion; chapter pages arrive in Phase 5).
- **Levels are data.** Each category chooses its own (Subject → Chapter → Subtopic, Grade → Unit, …), up to six, and
  which one is the chapter level. Once the tree has items, only the names can change.
- **Tree builder.**
  - Add, edit, reorder and move items, and give each item a canonical id (for example `C01-S02`, used for knowledge
    packages in Phase 3).
  - Items move through Draft, Published, Hidden and Archived; publishing needs a published parent.
  - A chapter can be marked always free or always paid.
- **Learn for students and visitors.** The Learn link appears once a category has published items. It leads to the
  category's subjects and chapters, with "Free" on the free ones, and to chapter pages listing their subtopics.
- **Deleting a category** now also asks content-service. Published lesson items stop the deletion; draft ones are
  removed with the category.
- New service and database (ADR-021): content-service on port 8087, database `content`, migration V1, gateway route
  `/api/lessons/**` and `/api/admin/lessons/**`, CI image, 17 schema checks, smoke checks, a browser test
  (`06-learning`).
- **Existing servers:** see `docs/learning/DEPLOYMENT_PHASE_2.md` (new `CONTENT_DB_PASSWORD`, one script).

## Clean-up

- **The "Create sample exam (O/L Science)" button is gone**, with its endpoint
  (`POST /api/admin/catalog/sample-exams/ol-science`). Exams come from your own content or the book autopilot. Sample
  exams made earlier are ordinary exams: archive them, or delete their category (below).
- **Delete a category with everything in it** (Admin → Categories → Delete): exams, the subjects only they use,
  topics, questions in both banks, pictures and imports. Refused while an exam is published, has attempts, was used or
  bought by a student, or is in a plan or offer (owner's decision: nothing a student did or paid for is lost). Shows
  what would be deleted and kept first; the name must be typed. The AI library keeps the category's books, without a
  category. Catalog migration V8; new endpoints in catalog, assessment, subscription and knowledge.
- The browser tests now build their own test exam ("Science Revision (e2e)") from `e2e/fixtures/science-questions.csv`.

## Book autopilot

- **Make an exam from a book with one start** (Material library → a book → Make an exam from this book):
  - creates the category (or uses one), subject, draft exam, a module per chapter and a topic per chapter part
  - writes questions for every topic at your mix of Simple, Medium and Hard
  - checks every answer with the second model
  - sends the ready ones to the Free Public bank (your share) and the Main bank
  - every question still waits for review, and the exam stays a draft until you publish it
- Preview first: topics, number of questions, estimated cost, and anything that stops it.
- Run page with progress per topic, totals, stop, and links to the review queue and the exam.
- **Picture questions from the book's own figures** (0–5 per topic, default 2): a figure with its caption becomes
  "Which description matches Figure 4.7?", with the picture shown, made without AI and checked by the second model.
  Reviewers see the picture in the writing request; the bank question keeps it and the tag "book figures".
- Fixes found on the test book: a caption ends at the next caption, at its "(credit: …)" note or after three
  sentences, instead of running on into the body text; a photo too big for the question bank's 2 MB limit is kept
  as a JPEG (29 of the test book's 784 figures); a question the bank refuses no longer fails its whole topic.
- Knowledge migrations V15–V16, catalog migration V7. Guide: `docs/ai/AUTOPILOT_GUIDE.md`; deployment:
  `docs/ai/DEPLOYMENT_AUTOPILOT.md`.

## Whole-book test (Biology 2e) and the fixes it led to

- Tested a 1,475-page, 401 MB textbook through upload, reading, indexing, embeddings, search, writing and checking
  (report: `docs/ai/BOOK_TEST_BIOLOGY_2E.md`).
- **Uploads up to 500 MB** (was 200 MB).
- **Reading leaves out parts that aren't teaching text** (chapter outline, key terms, summary, the book's own
  questions; contents, preface, index, appendices, answer keys), with the reason shown, and their pages aren't
  indexed. An admin can still approve them. Search found the right section in the top 3 for 10 of 10 test questions
  (9 before), with 22% fewer pieces to embed. Knowledge migration V14.
- **A service that can't be reached now gives 503 "Service unavailable"** with Retry-After, instead of 500.

## AI extension Phase 14 — full testing and one-go deployment

- **AI journey on the whole stack:** a textbook becomes checked, reviewed questions that a visitor practises, with a
  free fake AI provider (`e2e/fake-ai`) started only by the e2e compose file. Accessibility checks on 9 more screens.
  Access checks for students, reviewers and guests.
- **Found and fixed:** a self-hosted model on the server's own network could never be used (https only).
  `KNOWLEDGE_AI_ALLOW_HTTP_HOSTS` allows plain http for the hosts listed there; empty by default.
- **Deployment:** `infra/scripts/upgrade-ai.sh` upgrades a pre-AI server to everything in one go (checks, secrets made
  on the server, backup, build, pgvector database, start, smoke check); `infra/scripts/smoke-check.sh` checks a site
  from outside and runs in CI. Guide `docs/ai/DEPLOYMENT_AI.md`.
- Test report and security checklist updated with the CI results.

## AI extension Phase 13 — monitoring and costs

- **Admin → AI overview:** spending this month and today against the budgets, with warnings at 80% and 100%;
  spending per day (7, 30 or 90 days, with a table view); costs by task and model; background job health with "Try
  again"; recent failures; and work waiting for a person. Refreshes every minute.
- **Embedding cache:** a piece of text already turned into a search vector is not paid for again (for example a new
  edition of a book). Shown as "From cache (free)" with the money saved. Writing and answer checks are never cached.
- **Cleanup:** usage records after 400 days, unused cache entries after 180 days.
- Migration knowledge V13. Database tests (240), contracts, guide `docs/ai/AI_OVERVIEW_GUIDE.md`, deployment notes
  `docs/ai/DEPLOYMENT_PHASE_13.md`.

## AI extension Phase 12 — labelled diagrams

- **Label a diagram:** in a category's Image library, put letters on the parts of a picture and name them. Every save
  is a revision; an administrator approves one.
- **Questions from labels, without AI:** each named part gives "which letter shows the …?" and "what is the part
  labelled …?". Students see the picture with letters only. Sent to the question bank as drafts tagged "image
  labels", reviewed by a person, published by an administrator; sending twice makes nothing twice.
- The review page shows a question's picture. Migrations knowledge V12 and catalog V6. Database tests (231),
  contracts, guide `docs/ai/IMAGE_LABELS_GUIDE.md`, deployment notes `docs/ai/DEPLOYMENT_PHASE_12.md`.

## AI extension Phase 11 — topic needs (adaptive learning feeds AI writing)

- **Admin → Topic needs:** for a published exam, the topics that need questions: no questions yet, students
  struggle, or too few questions for students' levels. Shows students at each level and published questions per
  difficulty. Counts only; guests never count. Fixed, documented rules; no AI decides.
- **Write questions** opens AI writing filled in for that topic (the exam's category curricula, the matching
  knowledge-map topic, difficulty, count). The request remembers the exam topic; the Send dialog suggests it.
- Migration knowledge V11. Database tests (220), contracts, guide `docs/ai/TOPIC_NEEDS_GUIDE.md`, deployment notes
  `docs/ai/DEPLOYMENT_PHASE_11.md`.

## AI extension Phase 10 — guest exams

- **Try it free, no sign-in:** administrators can open a published exam to guests (exam setup, step 5). Guests get
  only the exam's **Free Public bank** questions, read through a database role that can't see the Main bank.
- A guest **visit** lasts 2 hours and allows 3 attempts of up to 20 questions or 30 minutes; all settings. Nothing
  about the device or address is stored; visits and their results are deleted after 7 days.
- The same exam flow, players and results as students, with an invitation to sign in. Guest attempts never touch a
  student's free attempts or progress.
- Gateway limits per address on starting visits and guest attempts.
- Migrations catalog V5 and assessment V4. Database tests (216), contracts, guide `docs/ai/GUEST_EXAMS_GUIDE.md`,
  deployment notes `docs/ai/DEPLOYMENT_PHASE_10.md`.

## AI extension Phase 9 — review and publishing

- **Send to the question bank:** on an AI writing request, **Send ready questions** sends drafts the check agreed
  with (or whose answer an admin decided) to one exam topic, in the **Main** or **Free Public** bank. They arrive as
  drafts marked "ai written", with where they came from. Sending again never makes a question twice.
- **New role: Reviewer.** Admins grant it on the Users page. Reviewers see only **Review AI questions**.
- **Review AI questions:** each question with its cited pages, models and check. **Approve**, **Send back** (with a
  note; an admin edits it) or **Reject**. Every decision is recorded.
- **Publishing needs a review:** an AI-written question can't be published from draft or while sent back; only an
  admin publishes, and only after approval.
- knowledge-service talks to catalog-service with its own service token (new optional `.env` value
  `KNOWLEDGE_SERVICE_CLIENT_SECRET`).
- Migrations identity V3, catalog V4, knowledge V10. Database tests (204); the database test runner now applies
  migrations in version order. Contracts, guides `docs/ai/REVIEW_GUIDE.md` and AI writing guide section 5a,
  deployment notes `docs/ai/DEPLOYMENT_PHASE_9.md`.

## Exam categories as workspaces

- **Admin → Categories → Open** a category (for example Cambridge, Edexcel, Local Examinations, School
  Examinations) to work on everything for it in one place: Overview, Curricula, Books and notes, Past papers, Image
  library, AI writing, and AI and instructions. The categories are the ones students already browse; none are built in.
- Curricula now belong to a category; moving a curriculum moves its books, papers, images and AI writing with it.
- **AI models per category:** a category can choose its own models for writing and checking questions; otherwise the
  site-wide choice is used. The checker still can't be the writer, nor its provider unless allowed. Budgets stay
  site-wide.
- **Instructions for the AI per category** (for writing and for checking), added to every request as preferences;
  the fixed rules always apply. Prompt versions `generate-mcq-v2` and `check-mcq-v2`.
- **Guidance for admins** per category, shown on its overview and never sent to AI.
- Image library: upload and preview a category's images (labelling comes in a later phase).
- Migration knowledge V9 (`curriculum.category_id`, `category_setting`). Database tests (189), contract, guide
  `docs/ai/CATEGORY_WORKSPACE_GUIDE.md`, deployment notes `docs/ai/DEPLOYMENT_CATEGORIES.md`.

## AI extension Phase 8 — independent answer checks

- On each AI writing request: **Check answers**. A second AI model (the **Checking questions** model in AI settings)
  answers every draft **without seeing the proposed answer**, using only the pages the question cites, and quotes the
  words that prove its answer.
- The checker can't be the writing model, and must come from another provider unless AI settings allow the same one.
- **Fixed rules, not AI, give the result:** agrees, agrees with remarks, answers differ, failed (more than one correct
  option, no correct option, or a factual error), or not enough evidence. The quote must be found word for word in the
  pages for a clean pass.
- **Answers differ:** the checker's option is shown; an admin decides the answer, with a note. Check one question or
  all of them again; every check is kept.
- Cost check before starting; paid calls stay blocked while the budget is $0; a check can be stopped.
- Migration V8 (`validation_report`, answer decision on drafts, checking run on requests). Database tests (183),
  contract, AI writing guide section 5, deployment notes `docs/ai/DEPLOYMENT_PHASE_8.md`.

## AI extension Phase 7 — AI question writing

- **Admin → AI question writing** (new): AI writes multiple-choice questions for one approved knowledge-map item,
  either new questions or variations of a question you give, 1–50 at a time, with a difficulty or a mix.
- Written only from approved textbooks, notes and syllabuses linked to the item (never past papers). Every question
  cites the pages it came from.
- **Cost check first:** model, pages, calls, tokens and estimated cost against the budgets. Nothing is sent until you
  start; paid calls stay blocked while the budget is $0.
- Fixed prompt with the material quoted as data, so text in a book can't instruct the AI. Automatic rule checks drop
  bad questions (wrong option count, duplicates, "all/none of the above", needs a picture, no evidence, copies of the
  seed) and warn when the answer isn't clearly in the cited pages.
- Drafts stay in the **Temporary AI Bank**; students never see them. Admins can reject (with a reason) or restore.
  Independent checking (Phase 8) and review into the question bank (Phase 9) come next.
- Migration V7 (`generation_request`, `generated_question`). Database tests (172), contract, admin guide
  `docs/ai/AI_WRITING_GUIDE.md`, deployment notes `docs/ai/DEPLOYMENT_PHASE_7.md`.

## AI extension Phase 6 — past papers

- **Admin → Past papers** (new): read the multiple-choice questions of a past paper, with the answers from its mark
  scheme, check them, and download them as a **question import file** (Excel or CSV, the existing template).
- Free rule-based reading: questions numbered in order, options A–E or (1)–(5) on separate lines or one line;
  diagram questions flagged "needs a figure"; missing question numbers listed.
- Optional AI reading only for pages the rules missed (reading model, budget-checked). Kept only when the words are
  in the paper. **AI never decides correct answers**: they come from the mark scheme or the admin.
- Topics suggested from the curriculum's approved textbooks (keyword search and the knowledge map, no AI).
- Approval checks the import rules (text, 4–5 options, valid answer, topic), so approved questions import without
  errors. A shared sample file is checked by both services' tests.
- The question bank is unchanged until the admin imports the file; imported questions arrive as drafts.
- Migration V6 (`paper_extraction`, `extracted_question`). Database tests, contract, admin guide
  `docs/ai/PAST_PAPERS_GUIDE.md`, deployment notes `docs/ai/DEPLOYMENT_PHASE_6.md`.

## AI extension Phase 5b — knowledge map

- **Admin → Knowledge map** (new): the chapters, topics and concepts of each curriculum, how they connect, where each
  is taught, syllabus outcomes and checked facts.
- Approved materials add their approved chapters and topics automatically (no AI). The same chapter in two books
  becomes one entry, with evidence from both.
- **Suggest concepts** (optional, uses the reading model and the budget): a concept is kept only if the book contains
  it word for word, and waits for approval. The book text is treated as data, never as instructions.
- Links: contains, covers, must be learned before, related; loops are refused. Merge duplicates.
- Checked facts must cite approved material of the same curriculum.
- **Material search** can focus on a topic: its pieces, and those of its subtopics, concepts and prerequisites, rank
  higher.
- Migration V5 (`knowledge_node`, `knowledge_edge`, `node_source`, `syllabus_outcome`, `approved_fact`). Database tests,
  contract, admin guide `docs/ai/KNOWLEDGE_MAP_GUIDE.md`.
- Materials approved before this release: click **Index again** once to put them on the map.

## AI extension Phase 5 — AI settings, budgets and search over approved materials

- **AI providers** (ADR-019): OpenAI, Google Gemini, and any service that speaks the OpenAI API (e.g. OpenRouter).
  Keys only in `.env` (`OPENAI_API_KEY`, `GEMINI_API_KEY`, `AI_COMPATIBLE_*`); the admin screen shows only
  "Key set / Not configured".
- **Admin → AI settings** (new):
  - models with their prices (USD per million tokens) or marked free, picked from the provider's own list;
  - the model for each task (embeddings, reading past papers, writing, checking, images); checking must use a
    different provider from writing unless allowed;
  - budgets per month, day and job, **$0 by default, so paid calls are blocked until you set one**;
  - every AI call with tokens, estimated cost and result, including calls the budget stopped.
- **Every AI call is checked first**: the cost is estimated and reserved against the budgets before it is sent, then
  the real use is recorded. Free models need no budget; when a free quota runs out, work waits; it never switches to
  a paid model.
- **Approved materials become searchable** (`INDEXING` job, no AI): pieces of about 1,200 characters inside one
  approved chapter or topic, with pages. With an embedding model, an `EMBEDDING` job adds 768-number embeddings
  (pgvector). Pieces that didn't change keep their embeddings when indexed again.
- **Admin → Material search** (new): keyword and meaning search merged by rank, over approved, current, active
  materials only, showing the material, chapter, pages and text of each piece. Keyword-only, with the reason, when no
  embedding model is set up or the budget stops it. A **Search index** card on each approved material.
- Migration V4 (`ai_model`, `ai_task_setting`, `ai_budget`, `ai_usage`, `chunk`); new error code `AI_PROVIDER_ERROR`
  (502). Database tests, contract, admin guide `docs/ai/AI_SETTINGS_GUIDE.md`, deployment notes
  `docs/ai/DEPLOYMENT_PHASE_5.md`.
- Not done yet: the knowledge graph (Phase 5b). No real provider was called during development (no keys); the
  adapters are tested against a stand-in that answers like the real APIs.

## AI extension Phase 4 — reading documents and approving materials

- **Every upload is read in the background** (a `DOCUMENT_PROCESSING` job per version):
  - PDF text page by page, with the bookmarks as chapters and topics (PDFBox);
  - Word Heading 1–3 styles, PowerPoint slide titles (POI);
  - scanned pages and images read by **Tesseract OCR**, only where there is no text layer;
  - headings such as "Chapter 3" or "2.1 Enzymes" found in the text when there are no bookmarks or styles.
- Password-protected, damaged or too-long files fail at once with a plain reason. Page counts, OCR counts and
  warnings are shown.
- **Review screen** on each material: approve, reject, rename, re-level, move, merge or add chapters and topics; read
  any page's text; read the file again.
- **Material approval:** only when the current file is read and nothing is left to review. The screen lists what
  still blocks it. Rejecting needs a reason. A new version, re-reading or a structure change removes the approval.
- **Optional ClamAV virus scan** of uploads, off by default (`KNOWLEDGE_VIRUS_SCAN_ENABLED`).
- Jobs that give up or are cancelled now tell their handler, so a cancelled reading shows as failed, not stuck.
- Database migration V3 (`document_page`, `document_section`, approval columns), with database tests.
- API under `/api/admin/ai/materials/{id}` (`structure`, `sections`, `reprocess`, `approve`, `reject`) in
  `contracts/openapi/knowledge-service.yaml`. Deployment notes: `docs/ai/DEPLOYMENT_PHASE_4.md`.
- Not done yet: approved chapters and topics are not turned into catalog topics (needs client confirmation).

## AI extension Phase 3 — material library

- **Admin → Material library** (new): curricula (exam board, level, subject, code), and the textbooks, notes, past
  papers, mark schemes and images filed under them.
  - Several files can be uploaded at once; each becomes its own material.
  - Every material needs a **source** and a **licence** (client decision D5).
- **Files are checked by content**, not by name: PDF, Word (.docx), PowerPoint (.pptx), PNG, JPEG, WebP, up to 200 MB.
  - Uploads are streamed to disk and named by random keys.
  - The same file can't be uploaded twice; the database enforces it too.
- **Versions:** a corrected scan or new edition is a new version and becomes current. Old versions are kept and can
  be downloaded. A new version needs approval again.
- **Archive and restore** for curricula and materials.
- **Uploading never approves anything.** Reading and approving documents come in Phase 4.
- API: `/api/admin/ai/curricula`, `/api/admin/ai/materials` (in `contracts/openapi/knowledge-service.yaml`).
- Database tests cover the new rules. The accessibility checks include the library page. There is an admin guide
  (`docs/ai/MATERIAL_LIBRARY_GUIDE.md`) and deployment notes (`docs/ai/DEPLOYMENT_PHASE_3.md`, with the new
  `knowledgematerials` volume to back up).

## AI extension Phase 2 — foundation for the AI content layer

- **Decisions recorded:**
  - **ADR-018:** one new service, `knowledge-service`, for all AI work, with its own `knowledge` database. Nothing on
    the exam path depends on it.
  - **ADR-019:** AI providers are switchable (OpenAI, Gemini, others), keys come only from `.env`, and paid calls stay
    blocked until an admin sets a budget.
  - **ADR-020:** the trial bank is the Free Public bank, renamed; the database wall between free and paid questions
    stays.
- **Design documents** in `docs/ai/`: existing-system analysis, architecture, database design, API design, Phase 2
  deployment steps.
- **knowledge-service** (new):
  - a background job queue in PostgreSQL;
  - safe claiming by several workers;
  - asking twice for the same work gives the same job;
  - retries with a growing wait;
  - cancel, and recovery when a worker stops;
  - admin API under `/api/admin/ai/jobs`.
- **Database image:** `postgres:16-alpine` plus pgvector 0.8.1, built in `infra/docker/postgres.Dockerfile`. It
  keeps the Alpine base so the existing data volume is safe.
- **Existing servers:** run `infra/scripts/add-knowledge-database.sh` once. Steps are in
  `docs/ai/DEPLOYMENT_PHASE_2.md`.
- The gateway routes `/api/admin/ai/**`. CI builds and scans the two new images, and the database tests cover the
  `knowledge` database.

## Phase 14 — QA and security hardening

- **Security review** of every service, the gateway, the web app and the Docker set-up; results and the go-live list
  are in `docs/security/security-checklist.md`. Fixes:
  - The checkout page couldn't send students to PayHere: the web server's Content Security Policy blocked the form.
    Formulas also lost their layout under the same policy. Both are allowed now (and tested).
  - A production server refuses to start with the PayHere **sandbox** (sandbox test cards would have bought real
    access) unless `PAYMENTS_ALLOW_SANDBOX_IN_PROD=true` is set for a staging site.
  - Under the `prod` profile the services refuse to start without their signing keys (access tokens, image links).
  - **Rate limits:** refreshing the sign-in (every page load) had the same limit as signing in, 20 a minute per
    internet connection, so a class on one connection would have seen errors. Refresh now has its own allowance
    (300 a minute); signing in allows 60 a minute.
  - The address to return to after sign-in accepts only plain paths on the site.
- **Endpoint protection tests:** every endpoint of every service is called without a token, with a forged token and
  with the wrong role; only endpoints listed as public may answer.
- **End-to-end tests** (`e2e/`, Playwright) against the whole stack in Docker, on every pull request: the admin
  publishes an exam; Practice, Adaptive and Mock exams; free attempts running out; buying a plan; receipts; access
  between students and roles; security headers. A small fake Google sign-in is used for the tests only.
- **Accessibility:** automated WCAG 2.2 A/AA checks (axe) on public, student and admin screens.
- **Load test** of mock exams (k6) in CI, with limits on errors and response times; results in
  `docs/testing/test-report.md`.
- **Updates:** Spring Boot 4.1.2, Spring Cloud 2025.1.4, Node.js 26, image and HTML-sanitiser libraries, setup-java
  (replaces Dependabot pull requests #22–#26). Spring Boot now ships the fixed Tomcat and Jackson versions, so the
  Phase 4 overrides are removed; CI fails if an override would ever downgrade a library.
- **Accessibility fixes** found by the checks: the account menu button's name, contrast of small grey labels, links
  in sentences are underlined, and the result page's statistics list.
- `docker compose up --build` no longer fails now and then when it builds the images in parallel.
- The start page says "Start an adaptive exam".
- **Practice and Adaptive no longer jump to the next question by themselves** after a right answer. Students read
  the feedback and explanation, then click **Next question** (or press Enter).

## Phase 13 — Finance reports and refunds

- **Finance** (Administration → Finance), for a period you choose (last 7 or 30 days, this or last month, this year,
  or custom), in your own time zone:
  - Paid, refunded and net amounts per currency, and discounts given.
  - Payments by what happened to them, and a chart of paid per day (or month).
  - Subscribers: with a paid plan now, ending within 7 or 30 days, new and returning buyers, free access.
  - Students whose plan ends soon, with their email, and totals by plan.
- **Payments & refunds** (Administration → Payments & refunds): every payment, newest first, filtered by dates,
  status (paid, refunded, free, waiting, failed, cancelled), currency, plan, discount code or payment id, with the
  student's name and email. **Download CSV** (up to 5,000 rows, with names, emails, list price, discount, paid,
  refunded, net), protected against spreadsheet formula injection.
- **Refunds**: open a payment and refund all or part of it, with a reason (students don't see it), choosing whether
  the plan stops straight away. A confirmation step shows exactly what happens.
  - With a PayHere API key (`PAYHERE_APP_ID`, `PAYHERE_APP_SECRET`) the refund goes through PayHere's Refund API;
    otherwise refund in PayHere's portal and record it.
  - A refund PayHere never answered stays "waiting" and still counts against the payment until the administrator
    records whether it went through.
  - Refunds can never add up to more than the payment (checked by the server and by the database). Everything is
    audited.
- **Students**: Account → All payments and receipts lists every payment with refunds; each paid one has a printable
  receipt (list price, sale, discount code, paid, refunds, net, PayHere payment id). Print or save as PDF.
- **Backend**:
  - subscription-service migration V7 (`refund` table with a trigger keeping refunds within the payment, report
    indexes).
  - New endpoints: `GET /api/admin/billing/payments` (now filtered and paged), `/payments/{id}`,
    `POST /payments/{id}/refunds`, `POST /refunds/{id}/resolve`, `GET /finance/summary`, `GET /api/subscriptions/payments`.
  - identity-service: `GET /api/admin/users/contacts` (name and email for finance; `/names` stays without emails).
  - ADR-011 amended.
- The admin "Plans & payments" page is now "Plans"; payments moved to their own page.

## Phase 12 — Mathematical and chemical formulas in questions

- **Formulas everywhere a question is written**: the question, every option, the explanation, key points and
  definitions. Write LaTeX between `\(` and `\)` (in the line) or `\[` and `\]` (on its own line); chemistry with
  `\ce{…}`.
- **Formula button** in the question editor: a LaTeX box with buttons for fractions, roots, powers, subscripts,
  symbols, sums, integrals, limits and chemistry, a live preview, and "on its own line". Selecting a formula and
  pressing the button edits it.
- **Typeset for students** with KaTeX in Practice, Mock, Adaptive, results review and the admin preview. It is loaded
  only when a question has a formula, and readable by screen readers (MathML).
- **Checks**: the editor won't save a formula KaTeX can't read, or one using links or HTML. The server refuses
  formulas that aren't closed, are empty, or are longer than 1000 characters (also for imports).
- ADR-017; catalogue contract and import instructions updated.

## Phase 11C — Promotions: sale prices, discount codes, free access campaigns

- **Sale prices**: any plan can be cheaper in LKR and/or USD between two dates. Pricing shows the regular price crossed
  out, a "Sale" badge and when it ends; checkout charges the sale price while it's on.
- **Discount codes**: a percentage or a fixed amount (per currency), for every plan or chosen plans, between two dates,
  with a total limit and a per-student limit. Pending and paid payments count as uses; failed ones give the use back.
  Students apply a code at checkout and see the discount before paying. The server works out the price every time.
- **Free with a code**: when a code covers the whole price, the plan starts straight away. No PayHere and no address
  form (provider `FREE`).
- **Free access campaigns**: an exam, a bundle or everything, with attempt limits like a plan. Either for every student
  between two dates (shown as a banner on Pricing) or for chosen students for 1, 3, 6 or 12 months. Ending a campaign
  stops its access. It's counted and enforced exactly like a plan.
- **Administration → Promotions**: campaigns (with a student search) and discount codes with their use. The plan dialog
  gains a sale section. Payments show discounts and free activations.
- **Backend**: subscription-service migration V6 (`campaign`, `discount_code`, sale columns, payment discount
  columns); `POST /api/subscriptions/quote` (rate limited), `GET /api/plans/offers`, admin endpoints; buyer details
  are only required for PayHere; contract updated; ADR-011 amended.

## Phase 11B — Dynamic plans: exams, bundles, limits and two currencies

- **Plans for one exam, a bundle of exams, or everything**, each 1, 3, 6 or 12 months, priced in LKR and/or USD.
- **Attempt limits per exam type**: Practice, Mock and Adaptive are each unlimited, a number of attempts (per subject in
  a bundle), or not included. Enforced by the server on every start; each attempt counts once.
- **What a student buys is frozen**: later price, limit or bundle changes don't affect it. New plans start straight
  away and add to existing ones; an unlimited plan is used first, then the limited plan ending soonest, then free
  attempts.
- **Pricing page**: bundles by category, single subjects, and everything; LKR/USD switch; per-month price and best
  value; `?exam=` shows only plans for one exam (linked from locked exams).
- **Checkout** in the chosen currency, showing what the plan covers and its limits.
- **Account page**: each active plan with attempts left per exam type on each subject.
- **Administration → Plans & payments**: create, edit, hide or delete (if unpaid) plans; pick one exam or tick the
  exams of a bundle by category; set both prices and the limits.
- **Backend**: subscription-service migration V5 (`plan_exam`, `entitlement_exam`, `entitlement_use`, plan scope,
  prices and limits); contract updated; ADR-011 amended.

## Phase 11 — Subscriptions and payments (PayHere)

- **Premium plans** (`/plans`, "Pricing" in the header): plans on sale with price, price per month, the best-value plan
  and how much it saves. Locked exams and the account page link here.
- **Checkout** (`/checkout/:planId`): the details PayHere asks for (name and email prefilled), then the browser posts a
  signed form to PayHere. A double click or retry never creates a second payment.
- **Return page** (`/checkout/return`): waits for PayHere's confirmation to reach the server, then shows Premium and its
  end date; failures and cancellations say nothing was charged.
- **Verified activation (ADR-011 amended):** PayHere's notification is checked (md5sig, merchant, amount, currency),
  recorded once, and activates the subscription and Premium in one transaction. Renewals start when current Premium
  ends; charge-backs remove Premium; finished periods expire and abandoned checkouts are closed by a sweep.
- **Test payments:** with no provider configured, a labelled test page stands in for PayHere (no money moves); the
  server refuses it under the `prod` profile.
- **Administration → Plans & payments:** create and edit plans (length, price in LKR or USD, on sale or hidden, order),
  and see every payment with its status and PayHere reference.
- **Account page:** Premium end date, "Add more time", and the last ten payments.
- **Backend:** subscription-service `billing` package, migration V4, new endpoints in the contract; `.env.example` and
  Compose gain `PAYMENT_PROVIDER`, `PAYHERE_MERCHANT_ID`, `PAYHERE_MERCHANT_SECRET`, `PAYHERE_SANDBOX`.

## Phase 10 — Student dashboard

- **Dashboard** (`/dashboard`): signed-in students land here from the home page, and it's in the header next to Exams.
  - Greeting and plan status (Free plan / Premium until …).
  - **Continue where you left off:** every unfinished attempt, with when a mock exam's time runs out.
  - **Totals:** questions answered, correct overall, day streak (consecutive days with an answer, in the student's own time zone) and questions answered this week.
  - **Practise next:** the weakest topics across the student's exams, with a button that starts a session on them (Adaptive exam when offered, otherwise Practice).
  - **Activity:** questions answered on each of the last 14 days, with hover/focus details and a screen-reader table.
  - **Your exams:** accuracy, answers, sessions, topics to revise, and links to the exam and its progress page.
  - **Recent results:** the last five finished attempts, with links to review them.
  - New students see a three-step "Start your first exam" guide instead.
- **Backend:** `GET /api/progress/overview?tz=…` (assessment-service) returns totals, streak, 14-day activity, focus topics across exams and per-exam summaries, all from marked answers.
- **Header:** the brand stays on one line on phones.

## Phase 9 (Step B) — Adaptive difficulty per topic and My progress

- **Levels per topic (ADR-016):** every student starts each topic at Medium. After at least 5 answers since the last change, 80%+ correct (of the last 8) moves the topic up a level and below 40% moves it down, one step at a time.
- **All three exam types use the levels:** level 1 asks mostly Easy questions, level 2 a balanced mix, level 3 mostly Hard. If a difficulty runs out, the nearest one is used.
- **Repeated mistakes:** in Practice and Adaptive exams, questions answered wrong last time come back first (after a day, at most about a quarter of a session). In an Adaptive exam, topics that need work get twice the share. Mock exams never repeat mistakes on purpose.
- **Adaptive exam reacts within the session:** each question is chosen on the server after the previous answer, using the level that already includes it. The planned length is fixed at start; it ends early if a topic runs out of questions.
- **My progress** (`/progress`, in the account menu):
  - per exam: questions answered, overall accuracy, and each topic's level (with an up/down trend), accuracy over the last 8 and all answers, and status (Strong / Developing / Needs work / Just started);
  - a "Practise next" card with a one-click session on the weak topics;
  - recent results as bars that open each attempt.
- **Results** show the student's level on each topic now. Questions in an Adaptive exam say which level they were chosen for.
- **Backend:** `GET /api/progress/exams` and `GET /api/progress/exams/{examId}` (assessment-service, routed by the gateway), migration V3 (`planned_count`, `target_level`), `TopicLevels`, `LearningProfile`, and a reworked `QuestionPicker`.

## Phase 9 (Step A) — Exam flow for Practice, Mock and Adaptive exams

Students can now take exams. Built from the client's O/L Science requirements and the Adaptive Exam System spec.

- **Start an exam:** on the exam page each exam type has a Start button. Students pick topics (checkboxes) and either a number of questions (5/10/20/30, up to the exam type's maximum) or the time they have (10/20/30 minutes).
- **Question choice:** random, topics take turns, no repeats within a session, questions seen in the last 7 days come last. Time-based sessions are sized from each question's estimated solving time.
- **Practice and Adaptive exam:** one question at a time; choosing an answer checks it on the server and shows right/wrong, the correct answer, the explanation and key points. Correct answers move on automatically after 2.5 s; after a wrong answer the student presses Next.
- **Mock exam:** server-kept countdown (the minutes chosen, or the questions' estimated time, never above the exam's limit), question map with answered/flagged states, answers changeable until submit, review-before-submit, automatic hand-in at time-up. Answers more than 5 s late are refused. Feedback after submit by default; admins can switch it to after each question. One mock in progress per exam.
- **Results and review:** score, correct/incorrect/not answered, time, pass mark, per-topic breakdown with "Revise next", and every question with its answer and explanation (filter by incorrect / not answered / correct). History of attempts on the exam page.
- **Free attempts per exam type** replace "the first 6 exams are free": each exam type has its own free attempts per student (defaults Practice 3, Mock 1, Adaptive 3). When used up, that exam type is locked until Premium; results are kept. Admin Access page lists them; the old policy rules and their tables are removed.
- **Admin step 4 "Exam types":** on/off, most questions per session (default 30), free attempts, Mock time limit and Mock feedback timing.
- **Subject → Topics:** the setup no longer shows modules; topics are added straight under a subject (kept in a hidden module for compatibility).
- **Sample exam** rebuilt: O/L Science with the 10 topics, 90 questions (3 Easy, 3 Medium, 3 Hard per topic), all three exam types on.
- "Guided practice" is renamed **Adaptive exam**. Difficulty adaptation and the progress profile come in Step B.
- Backend: assessment-service attempt engine (new), catalog-service `/internal/exams/{id}/question-pool` and `/internal/question-versions`, subscription-service free-attempt counting. New `.env` value `ASSESSMENT_SERVICE_CLIENT_SECRET`.

## Phase 8 — Freemium access and entitlements

- identity-service: OAuth 2.0 client-credentials grant at `POST /oauth2/token` for backend services (ADR-005). Clients
  and scopes are configured per service; secrets come from the environment; tokens carry role SERVICE, last 5 minutes
  and never act for a user. Not routed by the gateway.
- subscription-service: reads catalog-service's event feed into `exam_view` (cursor, processed-event de-duplication);
  free-access rules FA-1 (first N by catalogue position, global or per category), FA-2 (welcome attempts, off by
  default), FA-3 (Trial bank for free and welcome access), FA-4 (modes on free exams), FA-5 (an exam started while free
  stays free; welcome attempts counted once per attempt, serialised per student), FA-7 (an active entitlement unlocks
  every premium exam). Entitlements are checked on every request.
- APIs: `GET /api/access/exams` (public), `GET /api/access/me`, `GET/PUT /api/admin/billing/policies`,
  `GET/POST /api/admin/billing/entitlements`, `POST …/{id}/revoke`, `POST /internal/access-decisions`
  (scope billing.access). Every policy and entitlement change is audited.
- catalog-service: the event feed only returns events at least 5 s old, so late-committing changes are never skipped
  (ADR-006).
- Migration V2 (billing): `free_exam_claim`; manual grant reason; exam title and address in `exam_view`.
- web: Free / Premium badges on catalogue and home cards; locked preview on premium exams (drawn shapes only) with
  sign-in or next steps; premium-only modes marked on free exams; "Your plan" on the account page; Administration →
  Access (rules, published exams with reasons, give and revoke Premium); access shown on the exam setup's last step.
- Docker: `SUBSCRIPTION_SERVICE_CLIENT_SECRET` is required in `.env`.

## Phase 7.5 — Guided exam setup (admin redesign)

- web: an exam is now set up in 5 guided steps on one page — Details, Subjects & topics, Questions, Modes, Review &
  publish — with a step bar that shows what is done and what needs attention, worked out from server counts.
- web: the exams list shows each exam's setup progress and its next step ("Continue setup"); live exams show their
  ready questions and modes; archived exams can be restored from the list.
- web: categories can be added from step 1; subjects, modules and topics are created, renamed, archived and restored
  inside step 2; step 3 marks every draft ready in one click and lists any question that still needs fixing.
- web: every publishing problem links to the step that fixes it. The question editor and import page lead back to
  the exam's setup. Admin navigation is Exams, Question bank, Categories, Users.
- Questions: "Published" is shown as "Ready"; review is optional (Draft → Ready is allowed).
- catalog-service: `POST /exams/{id}/restore` (archived → draft, address kept, `ExamRestored` event);
  `POST /exams/{id}/subjects` (link an existing subject or create one by title) and `DELETE /exams/{id}/subjects/{subjectId}`;
  `draftQuestionCount` and `subjectCount` on admin exam responses; readiness `issues` tagged with the setup step.
- catalog-service: `POST /sample-exams/ol-science` builds a clearly labelled sample exam (G.C.E. O/L Science: 3 modules,
  6 topics, 24 ready questions, Practice and Mock exam on) as a draft.
- Fixed: archiving an exam could not be undone, and its address stayed blocked for good.
- Docker: services get 3 minutes to start before a health check counts, so a first `docker compose up` no longer
  gives up while migrations run.

## Phase 7 — Question bank and content management

- catalog-service: questions in the Trial and Main banks with rich text (allow-list sanitised), 4–5 options, single
  or multi answer, images, explanation, key points, definitions, difficulty, solving time, marks and tags.
- Workflow Draft → Reviewed → Published → Archived with FR-QB-04 checks; publishing freezes a version, later edits
  create a new version while the published one stays live; discard unpublished changes; history of versions.
- Leaving Published is refused when a published exam would no longer have enough questions.
- Search and filters (text, tag, exam, subject, module, topic, status, difficulty, bank), sorting, 25/50/100 per page.
- Bulk actions (change status, move topic, change bank by copy-and-archive), all or nothing, audited.
- Misconception categories linked to wrong options.
- Images: byte-sniffed, size- and dimension-limited, re-encoded, stored on a volume, served through signed links.
- CSV/XLSX imports with templates, a per-row report and confirmation; nothing is saved until confirmed.
- Migration V2: `question_import`, tag and recency indexes.
- identity-service: `GET /api/admin/users/names` for "created by / changed by" names (FR-QB-12).
- gateway: routes `/api/media/**`; forwards uploads untouched (multipart parsing off).
- web: question list with bulk actions, editor (TipTap rich text) with live student preview, workflow panel, version
  history, import wizard; reusable `QuestionView` for the attempt screens to come.
- CI: each test times out after 3 minutes instead of hanging the build.

## Phase 6 — Configurable exam catalogue

- catalog-service: categories (create, edit, archive/restore; archive refused while exams are published); content
  library of subjects → modules → topics shared across exams, with archive and topic prerequisites (no loops);
  exams with slug, descriptions, instructions, SEO fields, catalogue position, featured flag and linked subjects;
  per-mode settings with cross-field validation (mock exams need a time limit and after-submit feedback).
- Publishing rules (FR-CAT-05): refused with a `blockers` list until there is an enabled mode, an active topic, enough
  published Main-bank questions for every enabled mode's minimum and a free catalogue position. Changes that would
  break a published exam (disabling its last mode, archiving its topics, unlinking subjects) are refused too.
- Slugs: renamed addresses answer 301 to the new one and can never be reused by another exam (FR-CAT-06).
- Public API: `/api/categories`, `/api/exams` (search, category, featured, paging) and `/api/exams/by-slug/{slug}`
  with the content tree and public mode settings; never question content. Draft or archived exams answer
  `EXAM_UNAVAILABLE`.
- Optimistic locking (If-Match/ETag) on every edit; audit rows for every change; `ExamPublished`, `ExamUpdated` and
  `ExamArchived` events in the outbox, readable by services at `/internal/events`.
- platform-web: problem responses can carry extra members (`blockers`); new code `EXAM_UNAVAILABLE`.
- web: catalogue page (search, category filter, paging in the URL), exam page (modes, instructions, what's covered,
  unavailable and moved addresses), featured exams and categories on the home page, administration screens for
  exams, categories and the content library.
- `infra/dev-data/demo-questions.sql` adds labelled demo questions for local publishing (development only).

## Phase 5 — Google sign-in and roles

- identity-service: Google OpenID Connect with PKCE, nonce and browser-bound state; ES256 access tokens (15 min)
  published through JWKS; rotating refresh tokens (30 days) with reuse detection and a 30-second multi-tab grace;
  one-time admin bootstrap; profile with optimistic locking; account deletion (anonymised); admin user list, search,
  grant/revoke admin, suspend/reactivate with reason; every change audited. Migration V2 (pending sign-ins).
- platform-web: every service verifies tokens (signature, issuer, audience, expiry, active account), maps roles,
  requires ADMIN for `/api/admin/**` and a service token for `/internal/**`; method security errors become 403s.
- gateway: rejects invalid tokens early; in-memory rate limits on sign-in, checkout and attempt starts (ADR-015).
- web: in-memory session with silent renewal, account menu, sign-in page, account page, administration Users page;
  signed-in areas lazy-loaded.
- `identity-service --generate-signing-key` prints a production signing key.

## Phase 4 — Development foundation

- Maven multi-module backend on Spring Boot 4.1.1 / Spring Cloud 2025.1.3 / Java 21.
- `platform-web` library: problem responses with stable codes, correlation IDs, UUIDv7 keys, default-deny security.
- Gateway (Spring Cloud Gateway server WebMVC) with one route per service; `/internal/**` is never routed.
- Five services that start, apply their Flyway migration, expose health probes and an OpenAPI document,
  and reject every API call until Phase 5 adds token validation.
- React 19 web app: design tokens from the Phase 2 design system, Figtree (self-hosted), shared components,
  typed API client, dynamic `/exams/:slug` route, loading/empty/error states.
- Docker images (non-root), Docker Compose stack with one database and login per service, Caddy web server
  with security headers.
- GitHub Actions CI: backend tests with Testcontainers, web lint/typecheck/tests/build, OpenAPI lint,
  migration and schema-rule checks, Trivy dependency/secret/image scans; Dependabot. Failures and scan findings
  appear as annotations on the pull request.
- Security overrides from the first image scan: Tomcat 11.0.25, Jackson 3.1.7 / 2.21.7, Caddy 2.11, `apk upgrade`.
- Gateway proxies with Apache HttpClient 5 (the JDK client failed intermittently on proxied requests).

## Phase 3 — Architecture and technical design

- Flyway migrations for the five service databases; 60 schema-rule checks.
- OpenAPI 3.1 contracts for five services (65 operations).
- ADR-001 to ADR-015.
