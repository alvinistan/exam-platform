# Design review: acceptance record

Batch 6, 29 Dec 2026. The checklist is section 14 of the implementation specification (R01–R27). "E2E" means a browser
journey in `e2e/tests` against all seven services, the gateway, PostgreSQL and Caddy. "Unit" means a web test.

**How it was run.** Not in Docker: Docker Hub could not be reached, so the same services ran directly on one machine
with throwaway databases, the fake Google sign-in, the fake AI provider and the TEST payment provider. Differences from
the Docker images: Java 21, Caddy 2.6 and Ubuntu's PostgreSQL 16 with pgvector 0.8.1 built from source. CI runs the
Docker version and must pass before merging. Nothing touched production.

| Check | Result |
| --- | --- |
| Web type check, lint, build | Pass |
| Web unit tests | 350 pass |
| End-to-end journeys | 24 pass (17 existing, 7 new in `07-redesign.spec.ts`) |
| `infra/scripts/smoke-check.sh` | 15 of 15 pass |

| ID | Subject | Status | Evidence |
| --- | --- | --- | --- |
| R01 | Build, lint, types, tests | Pass | Above |
| R02 | Brand and tab titles | Pass | Unit `navigation`, `auth`, `catalogue`; Leenex Labs kept in the footer and receipts |
| R03 | Visitor, free, paid, admin routes | Pass | E2E 02, 03, 05, 07 |
| R04 | One, several and no courses | Pass | Unit `courses`, `learning`, `home`; E2E 07 |
| R05 | Free, locked, with a plan, expired | Partly | Locked and paid: E2E 02, 06. Expiry: unit and backend tests only |
| R06 | Deep links, reload, back and forward | Pass | E2E 07 |
| R07 | Lesson blocks, long titles, missing pictures | Pass | Unit `lesson`; fixture screens in batch 3 |
| R08 | Save, complete, reload | Pass | E2E 04, 07 |
| R09 | Practice from a lesson, exact topics | Partly | Unit only; no published exam is linked to a lesson in the E2E data |
| R10 | Setup, double taps, retries | Pass | Unit `attempts`; E2E 01, 07 |
| R11 | Check answer, then Next | Pass | E2E 01, 07: one answer, sent once |
| R12 | Adaptive practice | Pass | E2E 01 |
| R13 | Mock flags, review, reload | Pass | E2E 02; flags: unit `attempts` |
| R14 | Time-out, lost connection | Pass | Unit `reliability`, `attempts`; E2E 07 (offline) |
| R15 | Result kinds | Pass | Unit `attempts`; E2E 01, 02 |
| R16 | Review filters, few answers | Pass | Unit `attempts` |
| R17 | Dashboard states | Pass | Unit `dashboard`; E2E 07 |
| R18 | Progress with few answers | Pass | Unit `progress` |
| R19 | Plans and payment | **Open** | Purchase, unlock and receipt with the TEST provider: E2E 02. PayHere sandbox in LKR and USD: not run, needs the owner's sandbox account |
| R20 | Google return, errors, sign-out, consent | **Open** | Sign-in and return: E2E with a fake Google. Policies and guardian consent: not written yet |
| R21 | Account deletion, receipts | Pass | E2E 02, 07 |
| R22 | 320–1440 px, text at 200% | Pass | E2E 07: ten student pages at 320, 360 and 1024 px, text ×1 and ×2. Not tried on real phones |
| R23 | Keyboard, focus, screen readers | Partly | Keyboard-only answering: E2E 07. axe: E2E 04. A person has not tested with a screen reader |
| R24 | Contrast, motion, pictures, slow network | Pass | axe; unit `connection`, `tokens`; measurements below |
| R25 | Admin editing and publishing | Pass | E2E 00, 04, 05, 06, 07 |
| R26 | Whole study path | Pass | E2E 07: course, lesson, save, practice, results, dashboard |
| R27 | Privacy, legal, subject experts | **Open** | Owner and a qualified reviewer |

Passing automated checks is not a statement that the site meets WCAG 2.2 AA.

## Weak connections

First visit on a simulated weak 3G line (400 kbit/s, 400 ms delay) and a slow phone (processor slowed four times), 360 px
wide. One run each, so treat small differences as noise.

| Page | Something on screen | Main content | Downloaded | Movement (under 0.1 is good) |
| --- | --- | --- | --- | --- |
| Home | 4.9 → 2.8 s | 4.9 → 5.2 s | 236 → 228 KB | 0.11 → 0.003 |
| Courses | 4.9 → 2.3 s | 9.8 → 7.1 s | 377 → 265 KB | 0.08 → 0.003 |
| One course | 4.9 → 2.3 s | 10.6 → 8.1 s | 374 → 261 KB | 0.003 → 0.035 |
| One exam | 4.8 → 2.3 s | 5.6 → 5.9 s | 233 → 223 KB | 0.19 → 0.07 |

What the site now does when a connection fails:

- **Offline:** a bar says so. Requests wait and go on by themselves; an answer is sent once.
- **Part of a page can't be downloaded** (also after a new version is published while a page is open): "This page didn't
  load" with "Try again", inside the site's menu. Before, students saw the router's developer error.
- **A question's picture fails:** the student is told, sees its description, and can load it again.
- **Formulas** download only with a lesson that has one. If they can't, the formula's source stays readable.
