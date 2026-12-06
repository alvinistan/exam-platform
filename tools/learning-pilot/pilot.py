#!/usr/bin/env python3
"""Learning Phase 11 pilot: Cambridge Biology 9700, chapter 1 (C01-S01 to C01-S04), end to end.

Runs against a real server through its gateway (or against local services) with an admin's own token. Only the
Python standard library is used, so it runs on the server as it is.

    prepare   set up what the pilot needs, write each Learn topic with AI and send it for review
    verify    as a student, read the published lessons and try progress and saving
    report    print where each pilot topic stands

prepare never approves or publishes: a person reviews each lesson in Review lessons and an admin publishes it
(decision D5; AI output is never published by a program). Everything it creates is reused on the next run, so it is
safe to run again. Tokens are read from the environment, never from the command line:

    PILOT_ADMIN_TOKEN     an ADMIN's access token
    PILOT_STUDENT_TOKEN   a STUDENT's access token (verify only)
"""

import argparse
import json
import os
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid

PILOT_SUBTOPICS = ["C01-S01", "C01-S02", "C01-S03", "C01-S04"]
PACKAGE_CODE = "cambridge-biology-9700"
PACKAGE_NAME = "Cambridge Biology 9700"
LEARN = "learn"
TERMINAL = {"SUCCEEDED", "FAILED_VALIDATION", "FAILED", "CANCELLED"}


class ApiError(Exception):
    def __init__(self, status, body, method, path):
        self.status, self.body = status, body
        detail = body.get("detail") if isinstance(body, dict) else body
        super().__init__(f"{method} {path} → HTTP {status}: {detail}")


class Api:
    """A tiny JSON client. Service URLs: knowledge (/api/admin/ai/**) and content (everything else)."""

    def __init__(self, content_url, knowledge_url, token):
        self.content = content_url.rstrip("/")
        self.knowledge = knowledge_url.rstrip("/")
        self.token = token

    def _base(self, path):
        return self.knowledge if path.startswith("/api/admin/ai/") else self.content

    def call(self, method, path, body=None, headers=None, raw=None, content_type=None, expect=(200, 201, 202, 204)):
        url = self._base(path) + path
        data = raw if raw is not None else (json.dumps(body).encode() if body is not None else None)
        req = urllib.request.Request(url, data=data, method=method)
        req.add_header("Authorization", "Bearer " + self.token)
        req.add_header("Accept", "application/json")
        if data is not None:
            req.add_header("Content-Type", content_type or "application/json")
        for k, v in (headers or {}).items():
            req.add_header(k, v)
        try:
            with urllib.request.urlopen(req, timeout=120) as r:
                status, text = r.status, r.read().decode()
        except urllib.error.HTTPError as e:
            status, text = e.code, e.read().decode()
        try:
            parsed = json.loads(text) if text else None
        except ValueError:
            parsed = text
        if status not in expect:
            raise ApiError(status, parsed, method, path)
        return parsed

    def get(self, path, **kw):
        return self.call("GET", path, **kw)

    def post(self, path, body=None, **kw):
        return self.call("POST", path, body, **kw)

    def put(self, path, body=None, **kw):
        return self.call("PUT", path, body, **kw)

    def upload(self, path, file_path, fields):
        boundary = uuid.uuid4().hex
        parts = []
        for name, value in fields.items():
            parts.append(f'--{boundary}\r\nContent-Disposition: form-data; name="{name}"\r\n\r\n{value}\r\n'.encode())
        with open(file_path, "rb") as f:
            content = f.read()
        parts.append((f'--{boundary}\r\nContent-Disposition: form-data; name="file"; '
                      f'filename="{os.path.basename(file_path)}"\r\nContent-Type: application/zip\r\n\r\n').encode())
        parts.append(content + b"\r\n")
        parts.append(f"--{boundary}--\r\n".encode())
        return self.call("POST", path, raw=b"".join(parts), content_type=f"multipart/form-data; boundary={boundary}")


def log(msg):
    print(msg, flush=True)


# --- prepare ---------------------------------------------------------------------------------------------------------

def ensure_learning(api, category):
    """Learning on with Subject › Chapter › Subtopic levels, unless the category already has its own levels."""
    try:
        settings = api.get(f"/api/admin/lessons/categories/{category}/settings")
    except ApiError as e:
        if e.status != 404:
            raise
        settings = None
    if not settings or not settings.get("enabled"):
        api.put(f"/api/admin/lessons/categories/{category}/settings",
                {"enabled": True, "freeChapterCount": 1, "defaultDisplayMode": "SCROLL",
                 "defaultAccordionSingleOpen": False})
        log("Learning turned on for the category (first chapter of each subject free, Scroll layout).")
    tree = api.get(f"/api/admin/lessons/categories/{category}/tree")
    if not tree["levels"]:
        levels = [{"key": k, "name": k.capitalize(), "pluralName": k.capitalize() + "s"}
                  for k in ("subject", "chapter", "subtopic")]
        api.put(f"/api/admin/lessons/categories/{category}/levels", {"levels": levels, "chapterLevel": "chapter"})
        log("Levels set: Subject › Chapter › Subtopic.")
        tree = api.get(f"/api/admin/lessons/categories/{category}/tree")
    if len(tree["levels"]) != 3:
        sys.exit("This category has its own levels that aren't Subject › Chapter › Subtopic; the pilot expects those.")
    return tree


def ensure_package(api, category, zip_path):
    packages = api.get(f"/api/admin/ai/packages?categoryId={category}")
    active = [p for p in packages if p["code"] == PACKAGE_CODE and p["status"] == "ACTIVE"]
    if active:
        return active[0]
    if not zip_path:
        sys.exit("No active Cambridge Biology 9700 package in this category: pass --package <zip> to import it.")
    log("Importing the knowledge package (checked in full; nothing is stored if a check fails)…")
    imported = api.upload("/api/admin/ai/packages", zip_path,
                          {"categoryId": category, "code": PACKAGE_CODE, "name": PACKAGE_NAME})
    summary = imported["summary"]
    if summary["status"] != "ACTIVE":
        api.post(f"/api/admin/ai/packages/{summary['id']}/activate")
    log(f"Package {summary['code']}@{summary['version']}: {summary['chapters']} chapters, "
        f"{summary['subtopics']} subtopics, {summary['knowledgeUnits']} records.")
    return api.get(f"/api/admin/ai/packages/{summary['id']}")["summary"]


def ensure_tree(api, category, package, tree):
    nodes = {n["externalId"]: n for n in tree["nodes"] if n.get("externalId")}
    if all(s in nodes for s in PILOT_SUBTOPICS):
        return tree
    subjects = [n for n in tree["nodes"] if n["depth"] == 0]
    biology = next((n for n in subjects if n["title"].lower() == "biology"), None)
    if biology is None:
        biology = api.post(f"/api/admin/lessons/categories/{category}/nodes", {"parentId": None, "title": "Biology"})
        log("Subject “Biology” created.")
    done = api.post(f"/api/admin/ai/packages/{package['id']}/tree-import", {"parentNodeId": biology["id"]})
    log(f"Chapters and subtopics from the package: {done['created']} created, {done['retitled']} retitled, "
        f"{done['unchanged']} unchanged (all drafts).")
    return api.get(f"/api/admin/lessons/categories/{category}/tree")


def ensure_prompts(api, package):
    r = api.post(f"/api/admin/ai/packages/{package['id']}/prompts")
    log(f"Package prompts: {r['created']} created, {r['updated']} updated, {r['unchanged']} unchanged. "
        "P02 (Memory Booster) stays off until its framework arrives (D7).")


def ensure_topic(api, node):
    """The subtopic's Learn topic: the first existing one, or one named after the subtopic."""
    item = api.get(f"/api/admin/lessons/nodes/{node['id']}/topics")
    learn = next((s for s in item["sections"] if s["section"]["key"] == LEARN), None)
    if learn is None or not learn["section"]["effective"]["enabled"]:
        raise RuntimeError(f"{node['externalId']}: the Learn section is off here")
    if learn["topics"]:
        return learn["topics"][0]
    return api.post(f"/api/admin/lessons/nodes/{node['id']}/topics",
                    {"sectionId": learn["section"]["sectionId"], "title": node["title"]})


def generate(api, topic, qualification, timeout):
    plan = api.post("/api/admin/ai/lesson-generations/plan", {"topicId": topic["id"], "qualification": qualification})
    if plan.get("blockedReason"):
        return None, plan, plan["blockedReason"]
    try:
        batch = api.post("/api/admin/ai/lesson-generations",
                         {"topicId": topic["id"], "qualification": qualification, "confirmReuse": False})
    except ApiError as e:
        if e.status == 409 and isinstance(e.body, dict) and e.body.get("reuse"):
            return None, plan, "already published or approved from this prompt version (not regenerated)"
        raise
    request = next(r for r in batch["requests"] if r["outputFormat"] == "LESSON_BLOCKS")
    deadline = time.time() + timeout
    while request["status"] not in TERMINAL:
        if time.time() > deadline:
            return request, plan, f"still {request['status']} after {timeout}s"
        time.sleep(3)
        request = api.get(f"/api/admin/ai/lesson-generations/{request['id']}")
    return request, plan, None


def pilot_checks(api, request, draft, ext, args):
    """What the pilot checks on each written lesson; returns the problems found (none = passed)."""
    problems = []
    texts = api.get(f"/api/admin/ai/lesson-generations/{request['id']}/prompt")
    system, user = texts["system"], texts["user"]
    if args.save_prompts:
        os.makedirs(args.save_prompts, exist_ok=True)
        with open(os.path.join(args.save_prompts, f"{ext}.txt"), "w", encoding="utf-8") as f:
            f.write("=== SYSTEM ===\n" + system + "\n\n=== USER ===\n" + user + "\n")
    if "{{" in system or "{{" in user:
        problems.append("a {{variable}} was left unfilled in the prompt")
    quoted = user.count('<evidence id="')
    if quoted != len(request["retrievedIds"]):
        problems.append(f"{quoted} records quoted but {len(request['retrievedIds'])} retrieved")
    if args.qualification == "AS" and 'level="A_LEVEL"' in user:
        problems.append("an A Level record was quoted in an AS request")
    if ext not in user and ext not in system:
        problems.append(f"the prompt never names {ext}")
    if "## Output format (required by the platform)" not in system:
        problems.append("the output contract is missing from the system text")
    cited = set(draft.get("knowledgeIds") or [])
    if not cited:
        problems.append("the draft records no cited knowledge")
    elif not cited <= set(request["retrievedIds"]):
        problems.append("the draft cites records that weren't given")
    if draft.get("sourceType") != "AI" or not draft.get("promptRefs"):
        problems.append("the draft's AI provenance is missing")
    return problems


def topic_document(api, topic):
    return api.get(f"/api/admin/lessons/topics/{topic['id']}/document")


def prepare(api, args):
    tree = ensure_learning(api, args.category)
    package = ensure_package(api, args.category, args.package)
    tree = ensure_tree(api, args.category, package, tree)
    ensure_prompts(api, package)
    nodes = {n["externalId"]: n for n in tree["nodes"] if n.get("externalId")}
    rows = []
    for ext in PILOT_SUBTOPICS:
        node = nodes[ext]
        row = {"subtopic": ext, "title": node["title"]}
        try:
            topic = ensure_topic(api, node)
            row["topicId"] = topic["id"]
            doc = topic_document(api, topic)["document"]
            if doc and (doc.get("pending") or doc.get("published")):
                row["result"] = "already " + ("in review/approved" if doc.get("pending") else "published")
                rows.append(row)
                continue
            if doc and doc.get("draft"):
                row["result"] = "a draft exists; finish it in the Content Studio (the pilot leaves it alone)"
                rows.append(row)
                continue
            request, plan, problem = generate(api, topic, args.qualification, args.timeout)
            if problem:
                row["result"] = "not written: " + problem
                rows.append(row)
                continue
            row.update({"request": request["id"], "status": request["status"], "evidence": len(request["retrievedIds"]),
                        "model": request["model"], "tokens": f"{request['tokensIn']}/{request['tokensOut']}",
                        "cost": request["costUsd"], "prompt": f"{request['promptName']} v{request['promptVersionNumber']}"})
            if request["status"] != "SUCCEEDED":
                problems = [c["message"] for c in (request.get("validation") or [])
                            if isinstance(c, dict) and c.get("level") == "ERROR"]
                row["result"] = f"{request['status']}: " + ("; ".join(problems[:3]) or (request.get("error") or ""))
                rows.append(row)
                continue
            used = api.post(f"/api/admin/lessons/topics/{topic['id']}/generated",
                            {"requestId": request["id"], "mode": "NEW_DRAFT"})
            draft = used["document"]["draft"]
            row["checks"] = "; ".join(pilot_checks(api, request, draft, ext, args)) or "all passed"
            if draft["validationStatus"] == "FAILED":
                row["result"] = "draft made, but its checks failed; fix it in the Content Studio"
                rows.append(row)
                continue
            api.post(f"/api/admin/lessons/documents/{used['document']['id']}/submit",
                     {"note": "Learning pilot (Phase 11): AI first draft, please review against the evidence."},
                     headers={"If-Match": f'"{draft["editVersion"]}"'})
            row["result"] = f"sent for review (version {draft['number']}, {draft['words']} words)"
            row["review"] = f"/review/lessons/{used['document']['id']}/{draft['number']}"
        except (ApiError, RuntimeError) as e:
            row["result"] = f"error: {e}"
        rows.append(row)
    write_report(args, "prepare", rows)
    return rows


# --- verify (as a student) -------------------------------------------------------------------------------------------

def verify(admin, student, args):
    tree = admin.get(f"/api/admin/lessons/categories/{args.category}/tree")
    nodes = {n["externalId"]: n for n in tree["nodes"] if n.get("externalId")}
    rows = []
    for ext in PILOT_SUBTOPICS:
        node = nodes.get(ext)
        row = {"subtopic": ext}
        if node is None:
            rows.append({**row, "result": "not in the tree"})
            continue
        row["title"] = node["title"]
        try:
            page = student.get(f"/api/lessons/subtopics/{node['id']}", expect=(200, 404))
            if page is None or isinstance(page, dict) and page.get("code") == "NOT_FOUND":
                rows.append({**row, "result": "students can't open it yet (the subtopic or something above it is a draft)"})
                continue
            if page["access"] != "OPEN":
                rows.append({**row, "result": f"locked for this student ({page['reason']})"})
                continue
            learn = next((s for s in page["sections"] if s["key"] == LEARN), None)
            lessons = student.get(f"/api/lessons/subtopics/{node['id']}/sections/{learn['id']}")
            published = [t for t in lessons["topics"] if t["lesson"]]
            row["published"] = f"{len(published)} of {len(lessons['topics'])} topics"
            if not published:
                rows.append({**row, "result": "no published lesson yet"})
                continue
            t = published[0]
            # try progress and saving, then put the student's state back as it was
            was_done = t["completedVersion"] is not None
            done = student.put(f"/api/lessons/topics/{t['id']}/progress")
            after = student.get(f"/api/lessons/subtopics/{node['id']}")["progress"]
            saved = student.post("/api/lessons/bookmarks", {"nodeId": node["id"], "topicId": t["id"]})
            listed = any(b["id"] == saved["id"] for b in student.get("/api/lessons/bookmarks"))
            if not t["bookmarked"]:
                student.call("DELETE", f"/api/lessons/bookmarks/{saved['id']}")
            if not was_done:
                student.call("DELETE", f"/api/lessons/topics/{t['id']}/progress")
            words = len(json.dumps(t["lesson"]["body"]).split())
            row["result"] = (f"reads version {t['lesson']['versionNumber']} (~{words} JSON words); marked done as "
                             f"v{done['versionNumber']} → {after['completed']}/{after['total']}; saved and listed: "
                             f"{'yes' if listed else 'NO'}")
        except ApiError as e:
            row["result"] = f"error: {e}"
        rows.append(row)
    write_report(args, "verify", rows)
    return rows


# --- report ----------------------------------------------------------------------------------------------------------

def status(api, args):
    tree = api.get(f"/api/admin/lessons/categories/{args.category}/tree")
    nodes = {n["externalId"]: n for n in tree["nodes"] if n.get("externalId")}
    rows = []
    for ext in PILOT_SUBTOPICS:
        node = nodes.get(ext)
        if node is None:
            rows.append({"subtopic": ext, "result": "not in the tree"})
            continue
        states = api.get(f"/api/admin/lessons/nodes/{node['id']}/documents")
        for s in states:
            parts = []
            if s["draftNumber"]:
                parts.append(f"draft v{s['draftNumber']} ({s['draftValidation']})")
            if s["pendingNumber"]:
                parts.append(f"{s['pendingStatus'].lower().replace('_', ' ')} v{s['pendingNumber']}")
            if s["publishedNumber"]:
                parts.append(f"published v{s['publishedNumber']}")
            rows.append({"subtopic": ext, "title": node["title"], "state": node["state"],
                         "result": ", ".join(parts) or "not started"})
    write_report(args, "report", rows)
    return rows


def write_report(args, step, rows):
    cols = [c for c in ("subtopic", "title", "state", "prompt", "model", "evidence", "tokens", "cost", "checks",
                        "published", "result", "review") if any(c in r for r in rows)]
    lines = [f"## Learning pilot — {step} ({time.strftime('%Y-%m-%d %H:%M %Z')})", "",
             "| " + " | ".join(cols) + " |", "|" + "---|" * len(cols)]
    for r in rows:
        lines.append("| " + " | ".join(str(r.get(c, "")).replace("|", "/") for c in cols) + " |")
    text = "\n".join(lines) + "\n"
    print("\n" + text)
    if args.out:
        with open(args.out, "a", encoding="utf-8") as f:
            f.write(text + "\n")


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("step", choices=["prepare", "verify", "report"])
    p.add_argument("--base", help="the site, e.g. https://leenexlabs.duckdns.org (the gateway routes everything)")
    p.add_argument("--content", help="content-service URL when not through the gateway")
    p.add_argument("--knowledge", help="knowledge-service URL when not through the gateway")
    p.add_argument("--category", required=True, help="the catalogue category id for Cambridge Biology")
    p.add_argument("--package", help="the Cambridge Biology 9700 handover zip (only if not imported yet)")
    p.add_argument("--qualification", default="AS", choices=["AS", "A_LEVEL"])
    p.add_argument("--timeout", type=int, default=300, help="seconds to wait for each generation")
    p.add_argument("--out", help="append the report (Markdown) to this file")
    p.add_argument("--save-prompts", metavar="DIR", help="save the exact texts the model saw, one file per subtopic")
    args = p.parse_args()
    content = args.content or args.base
    knowledge = args.knowledge or args.base
    if not content or not knowledge:
        sys.exit("Give --base, or both --content and --knowledge.")
    admin_token = os.environ.get("PILOT_ADMIN_TOKEN")
    if not admin_token:
        sys.exit("Set PILOT_ADMIN_TOKEN to an admin's access token.")
    admin = Api(content, knowledge, admin_token)
    if args.step == "prepare":
        rows = prepare(admin, args)
    elif args.step == "verify":
        student_token = os.environ.get("PILOT_STUDENT_TOKEN")
        if not student_token:
            sys.exit("Set PILOT_STUDENT_TOKEN to a student's access token.")
        rows = verify(admin, Api(content, knowledge, student_token), args)
    else:
        rows = status(admin, args)
    failed = any(str(r.get("result", "")).startswith("error") or r.get("checks", "all passed") != "all passed"
                 for r in rows)
    sys.exit(1 if failed else 0)


if __name__ == "__main__":
    main()
