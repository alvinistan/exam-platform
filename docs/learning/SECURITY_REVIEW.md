# Learning area — security review (Phase 12)

Reviewed on 6 December 2026, against branch `learning-phase-12-readiness` (Phases 1–12). Each point names the code
that does it and the test that checks it. "Open" items are known limits, not bugs; each says what would close it.

## Who can do what

| Area | Rule | Where | Checked by |
|---|---|---|---|
| Admin lesson APIs `/api/admin/lessons/**` | ADMIN only | content-service security config | `EndpointSecurityTests.everyEndpointIsProtectedUnlessPublic`, `DocumentTests.studentsCantReachTheStudio` |
| Lesson review `/api/review/lessons/**` | ADMIN or REVIEWER approve, send back, reject; only ADMIN publishes, rolls back, unpublishes (D5) | `LessonReviewController`, `AdminDocumentController` | `LessonReviewTests.aVersionGoesThroughReviewBeforeStudentsSeeIt`, `EndpointSecurityTests` |
| Service APIs `/internal/**` | `SERVICE` tokens only; users refused | content-service and knowledge-service security | both `EndpointSecurityTests` |
| Public | visitors see which categories have lessons and their published tree down to the chapters, like the exam catalogue; media links carry their own signature | `ContentConfig.publicLessonTree` | `EndpointSecurityTests`, `LessonCatalogTests` |
| Student reading | lesson content needs a sign-in (D2); published items of an enabled category; paid chapters need a plan (checked with subscription-service on each request, never cached) | `LessonCatalogService`, `LearningAccessClient` | `SubtopicPageTests.*`, `LessonReviewTests.lockedChaptersHiddenTopicsAndThePreview` |
| Progress and saved lessons | a student only reads and changes their own rows; locked or hidden topics can't be marked; another student's bookmark gives 404 | `ProgressService` (student id from the token, never from the request) | `ProgressTests.lockedChaptersAndHiddenTopicsCantBeMarked`, `ProgressTests.bookmarksSaveOnceListWhatStudentsSeeAndStayPrivate` |
| Gateway | routes `/api/review/lessons/**` to content-service before the catalogue route | `GatewayRoutingTests` route table | `GatewayRoutingTests` |

The gateway is not trusted for authorisation: each service checks the token and role itself.

## One category never sees another

Every lesson table carries `category_id`, and the foreign keys pair it with the item's id, so a row can't point at
another category's item, section, topic, file or exam (V2–V6). Phase 12 adds `CategoryIsolationTests`, with a second
category (Module › Lesson, its own Reading section) beside a Cambridge-style one:

- its levels and sections are its own; a topic can't use the other's section, nor be copied to the other's items;
- a draft can't use the other's picture, and each media list is its own;
- the review queue filtered by category shows only that category;
- students get 404 for the other category's section on a page; a bookmark pairing one category's page with the
  other's topic is refused;
- purging one category (catalogue deletion) removes its items and progress and leaves the other's published lesson
  and progress as they were.

AI writing: `LessonGenerationTests.scopeQualificationAndCategoryDecideTheEvidence` checks that a request for another
category retrieves none of the Cambridge knowledge, and that an AS request gets no A Level records. Prompts resolve only
inside their own category (`PromptStoreTests.theMostSpecificEnabledPromptWinsInsideItsOwnCategory`).

## Lesson content (stored XSS)

- **Server allowlist.** A lesson body is JSON, checked block by block against the shared block list and the section's
  allowed blocks before it is saved, submitted or published (`LessonBody`): at most 512 KB, 20 000 nodes, depth 12,
  20 × 20 tables, 20 000 characters a text run. Links must be `https://` or `mailto:`. No HTML is stored.
  Checked by `DocumentTests.theAllowlistAndTheSectionDecideWhatABodyMayHold`.
- **Renderer.** Students' pages are drawn by `LessonContent.tsx` from that JSON with React elements, never as HTML; it
  draws a link only for `https://` and `mailto:` again (`rel="noopener noreferrer"`).
- **Formulas.** The only `dangerouslySetInnerHTML` is KaTeX output, with `trust: false` (no `\href`, `\url`,
  `\includegraphics`, HTML extensions) and bounded sizes and macro expansion (`apps/web/src/lib/math.ts`).

## Media

- Uploads are identified by their bytes, not their name or declared type. Images are decoded with a size limit
  (5 MB, 4096 px a side) and re-encoded, so the stored file is a fresh PNG or JPEG. PDFs (10 MB) are refused when they
  carry JavaScript, Launch, embedded files, RichMedia or XFA, and are served only as `attachment` with
  `X-Content-Type-Options: nosniff` (`LessonMediaService`, `LessonMediaController`).
- Files are served through signed URLs that last 10 minutes. A file used by a published version can't be deleted or
  set to unknown rights or unchecked (`DocumentTests.mediaIsUploadedCheckedServedAndKeptWhileUsed`,
  `ProgressTests.aFileShownToStudentsKeepsItsRights`).
- Publishing is blocked while a used file lacks rights or review (`LessonReviewTests.submittingAndPublishingCheckTheLessonAndItsMedia`).

## AI writing

- **Nothing AI-written is published by itself.** Output becomes a draft only when an admin inserts it; it then goes
  through review and an admin's publish like any draft (`GeneratedContentTests.aiOutputBecomesADraftWithItsProvenance`).
  Output that fails the checks is kept but can't be used (`LessonGenerationTests.outputThatFailsTheChecksIsKeptButCantBeUsed`).
- **Prompts are untrusted.** The output contract overrides a prompt's own delivery and format instructions, and any
  note the model adds stays outside the lesson, for the reviewer (`LessonOutputTests`). P02 prompts are imported turned
  off (D7).
- **Provider keys stay on the server.** Settings show whether a provider is configured, never the key
  (`AiSettingsAndBudgetTests.providersShowWhetherTheyAreConfiguredButNeverTheKey`). With the default $0 budget a paid
  call is blocked, recorded and never sent (`…withTheDefaultZeroBudgetAPaidCallIsBlockedRecordedAndNeverSent`).
- Every generation records its prompt version, model and the knowledge records it quoted (provenance).

## Abuse limits

Gateway rate limits (per user) now also cover lesson writes by students: marking topics done or not done, saving and
removing saved lessons — 60 a minute together (`gateway/application.yml` `lesson-progress`,
`GatewayRoutingTests.lessonProgressAndBookmarksAreRateLimitedPerUser`). Each student can keep at most 500 saved
lessons. Request bodies are size-limited (lesson bodies 512 KB, notes 2000 characters, uploads as above).

## Secrets

- `CONTENT_DB_PASSWORD` (required), `CONTENT_SERVICE_CLIENT_SECRET` (paid chapters, catalogue feed),
  `CONTENT_MEDIA_SIGNING_KEY` (recommended), AI provider keys — all from `.env`, none in the repository. A search of
  the tracked files for `.env`, key files and provider-key patterns found none.
- content-service's own token carries only `billing.learning-access` and `catalog.internal`.

## Audit

Every lesson change an admin or reviewer makes is written to the audit log with who, when and what (`LESSON_SUBMITTED`,
`…_APPROVED`, `…_PUBLISHED`, `…_ROLLED_BACK`, `…_UNPUBLISHED`, exam links, media rights). Versions that left draft can't
be changed (`DocumentTests.versionsThatLeftDraftAreFrozenAndProtectTheirTopic`; database trigger in V5).

## Open items

1. **Rate limits are per gateway instance.** Buckets live in the gateway's memory. With one gateway (today) that is
   exact; with several, each allows its own 60 a minute. Close it with a shared store (Redis) if the gateway is ever
   scaled out.
2. **Without `CONTENT_MEDIA_SIGNING_KEY`** a key is made at each start: links on screen stop working after a restart,
   and two content-service instances would refuse each other's links. Set the key before running more than one.
3. **Starting an AI generation is not rate-limited** at the gateway. It is admin-only and capped by the AI budgets;
   add a gateway limit if more admins are added.
4. **Accessibility** checks for the Learn pages are automated (axe, WCAG 2.2 A/AA, `e2e/tests/04-accessibility.spec.ts`)
   and run in CI; screen-reader and keyboard walk-throughs by a person are still to do before launch.
