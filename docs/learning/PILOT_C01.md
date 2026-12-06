# Learning pilot — Cambridge Biology 9700, chapter 1 (Phase 11)

The pilot takes the first four subtopics of chapter 1 through the whole Learning workflow: knowledge package →
tree → prompts → topics → AI draft → review → publish → a student reads, marks done and saves. The tool is in
`tools/learning-pilot` (README there).

## What was run (6 Dec 2026)

A **local dry run** (`tools/learning-pilot/local/run_local.sh`) with the real handover package
(`Cambridge_Biology_9700_Developer_Handover_v1.1.zip`), knowledge-service and content-service built from this branch,
and stand-ins for identity, the catalogue, billing and the model. No real AI model was called: there is no provider
key or budget yet (decision D6). The stand-in writer quotes the evidence it was given, so the run tests the
platform, not the teaching quality of the text.

| Step | Result |
|---|---|
| Package import and activation | 19 chapters, 67 subtopics, 391 records (as Phase 0) |
| Tree from the package | 86 items created as drafts (19 chapters + 67 subtopics) under “Biology” |
| Prompt import | 28 prompts (P01 Learn + 27 P02, off); a second run changed nothing |
| Learn topic per subtopic | 4 created (one per subtopic, named after it) |
| AI writing (P01 Learn page v1, AS) | 4 of 4 SUCCEEDED; 8–9 records quoted each; all pilot checks passed (below) |
| Draft from output, sent for review | 4 of 4, versions of 671–1,016 words |
| Second `prepare` run | left all four alone (already in review) |
| Review and publish (stand-in people) | 4 approved and published; Biology, C01 and C01-S01…S04 published |
| Student: read, mark done, save | 4 of 4: version 1 readable, progress 1/1 after marking, bookmark listed; state restored |
| Service logs | no errors or warnings |

Pilot checks on each written lesson (`pilot.py`): no `{{variable}}` left unfilled; every retrieved record quoted;
no A Level record in the AS request; the subtopic named in the prompt; the output contract present; the draft cites
only records it was given and records its prompt and model.

## Findings and changes made

1. **P01's own delivery rules conflicted with the platform.** The shared P01 prompt (imported verbatim as the system
   instruction) tells the model to read the P00 chapter master and `GLOBAL_KNOWLEDGE_REGISTRY.json` and, if they are
   unavailable, to "identify the missing input"; and to deliver "a student preview, valid structured JSON … and a
   separate editorial note". The model has no files and must reply with one JSON object, so a real model could have
   refused or replied in the wrong shape. **Changed:** the output contract now says it overrides any instruction
   above about files, deliverables or format, that the evidence blocks are the approved knowledge, and that no
   separate preview or JSON copy is needed.
2. **The editorial note had nowhere to go.** P01 asks for coverage, unresolved discrepancies and the review status,
   which is exactly what a reviewer needs. **Changed:** the contract accepts an optional `editorialNote` (plain text,
   at most 4,000 characters). It is checked, kept with the generation and with the draft version's provenance, shown
   to admins in Write with AI and to reviewers in Review lessons, and never enters the lesson body.
3. **Rules in P01 the platform can't meet yet** (kept as owner decisions, not changed): expandable lessons inside a
   topic (the platform's unit is the topic; sections are Scroll or Accordion), verified figures with reuse rights
   (AI never writes images; admins add them from Media), and marks attributed to Cambridge only with an official mark
   scheme (the reviewer checks this).

## What the real pilot still needs

- **A writing model:** a provider key in `.env` and a monthly budget above $0 (Admin → AI settings). Then run
  `pilot.py prepare` on the server; the cost of each lesson is in the report.
- **People:** a reviewer reads each lesson against its cited records and the AI's note, then approves, sends back or
  rejects; an admin publishes and adds figures where the lesson needs them.
- **Publishing the tree:** Biology, C01 and C01-S01…S04 are drafts after the import; publish them for students.
- **P02 (Memory Booster):** stays off until the P02 master framework and roadmap v3.0 arrive (D7), so the pilot
  covers P01 only.
- Record the results in this file: the report from `pilot.py` (`--out`), reviewer outcomes per subtopic (approved,
  sent back and why, rejected and why) and the cost.
