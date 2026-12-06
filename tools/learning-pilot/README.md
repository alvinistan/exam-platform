# Learning pilot (Phase 11)

Runs the Cambridge Biology 9700 chapter 1 pilot (C01-S01 to C01-S04) end to end. See
`docs/learning/PILOT_C01.md` for what the pilot checks, its results and what is left to do.

## On the server (the real pilot)

Needs: an admin and a student account, the catalogue category for Cambridge Biology, a writing model with a key
and a budget (Admin → AI settings), and Python 3 (standard library only).

```bash
# tokens are read from the environment; copy them from a signed-in browser session (they expire after a few minutes)
export PILOT_ADMIN_TOKEN=…   PILOT_STUDENT_TOKEN=…
python3 tools/learning-pilot/pilot.py prepare --base https://leenexlabs.duckdns.org --category <category id> \
  --package Cambridge_Biology_9700_Developer_Handover_v1.1.zip --save-prompts pilot-prompts --out pilot-report.md
# people now review each lesson in Review lessons, an admin publishes it, and publishes Biology › C01 › C01-S01…S04
python3 tools/learning-pilot/pilot.py verify --base https://leenexlabs.duckdns.org --category <category id> --out pilot-report.md
python3 tools/learning-pilot/pilot.py report --base https://leenexlabs.duckdns.org --category <category id>
```

`prepare` turns Learning on and sets Subject › Chapter › Subtopic levels only if the category has none, imports and
activates the package only if no active one exists, creates the tree only if C01-S01…S04 are missing, imports the
package prompts, makes one Learn topic per subtopic if there is none, writes each with AI, uses the output as a draft
and sends it for review. It never approves or publishes. A topic that already has a draft, a version in review or a
published version is left alone, so running it again is safe. `verify` marks a topic done and saves it as the
student, then puts the student's progress and bookmarks back as they were.

## Locally (a dry run with stand-ins)

```bash
(cd backend && mvn -pl services/knowledge-service,services/content-service -am package -DskipTests)
PGHOST=… PGPORT=… PGUSER=postgres tools/learning-pilot/local/run_local.sh Cambridge_Biology_9700_Developer_Handover_v1.1.zip report.md
```

It runs the two services from their jars on throwaway databases (`pilot_knowledge`, `pilot_content`) with stand-ins
for identity, the catalogue, billing and the AI model (`local/stubs.py`, needs Python `cryptography` and `PyJWT`).
The stand-in writer builds a lesson from the evidence it is given and labels it as a stand-in; it is not a model and
says nothing about teaching quality. `local/review_local.py` plays the reviewer and the publishing admin and refuses
any address that isn't this machine.
