#!/usr/bin/env python3
"""LOCAL pilot only: plays the reviewer and the admin who publishes, so `verify` has something to read.

On a real server people do this in Review lessons and the Content Studio; this script refuses any address that
isn't this machine. It also publishes the pilot's subject, chapter and subtopics (they are imported as drafts).
"""

import os
import sys
import urllib.parse

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
from pilot import PILOT_SUBTOPICS, Api  # noqa: E402

content, category = sys.argv[1], sys.argv[2]
if urllib.parse.urlparse(content).hostname not in ("127.0.0.1", "localhost"):
    sys.exit("review_local.py only runs against this machine.")
admin = Api(content, content, os.environ["PILOT_ADMIN_TOKEN"])
reviewer = Api(content, content, os.environ["PILOT_REVIEWER_TOKEN"])

queue = reviewer.get(f"/api/review/lessons/queue?status=IN_REVIEW&categoryId={category}")
for item in queue["items"]:
    if item["nodeExternalId"] not in PILOT_SUBTOPICS:
        continue
    path = f"/api/review/lessons/documents/{item['documentId']}/versions/{item['number']}"
    view = reviewer.get(path)
    assert view["version"]["status"] == "IN_REVIEW"
    reviewer.post(path + "/approve", {"note": "Local pilot: approved by the test reviewer."})
    admin.post(f"/api/admin/lessons/documents/{item['documentId']}/versions/{item['number']}/publish")
    print(f"{item['nodeExternalId']}: approved and published version {item['number']}")

tree = admin.get(f"/api/admin/lessons/categories/{category}/tree")
byid = {n["id"]: n for n in tree["nodes"]}
wanted = set()
for n in tree["nodes"]:
    if n.get("externalId") in PILOT_SUBTOPICS:
        while n:
            wanted.add(n["id"])
            n = byid.get(n["parentId"])
for n in sorted((byid[i] for i in wanted), key=lambda x: x["depth"]):
    if n["state"] != "PUBLISHED":
        admin.put(f"/api/admin/lessons/nodes/{n['id']}",
                  {"title": n["title"], "slug": n["slug"], "description": n.get("description"),
                   "externalId": n.get("externalId"), "state": "PUBLISHED", "freeOverride": n.get("freeOverride"),
                   "version": n["version"]})
        print(f"published {n.get('externalId') or n['title']}")
