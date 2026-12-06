#!/usr/bin/env python3
"""Stand-ins for a LOCAL pilot run only (tools/learning-pilot/local/run_local.sh). Never for a real server.

    identity   GET /.well-known/jwks.json, POST /oauth2/token (client credentials → a SERVICE token)
    catalog    GET /api/categories (the pilot category), GET /internal/events (empty)
    billing    POST /internal/learning-access-decisions (no plan: only free chapters open)
    ai         POST /v1/chat/completions: an OpenAI-compatible stand-in that writes a lesson from the <evidence>
               it is given, cites exactly those records and labels itself as a stand-in

    python3 stubs.py serve <port> <category-id> <key-file>
    python3 stubs.py token <key-file> <ADMIN|STUDENT|REVIEWER> [subject]

Needs the Python packages "cryptography" and "PyJWT" (local only; pilot.py itself needs neither).
"""

import json
import re
import sys
import time
import uuid
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

import jwt
from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric import ec

ISSUER = "https://identity.leenex.internal"
AUDIENCE = "leenex-platform"
KID = "pilot-key"


def load_key(path):
    try:
        with open(path, "rb") as f:
            return serialization.load_pem_private_key(f.read(), None)
    except FileNotFoundError:
        key = ec.generate_private_key(ec.SECP256R1())
        with open(path, "wb") as f:
            f.write(key.private_bytes(serialization.Encoding.PEM, serialization.PrivateFormat.PKCS8,
                                      serialization.NoEncryption()))
        return key


def mint(key, roles, subject, scope=None, minutes=120):
    now = int(time.time())
    claims = {"iss": ISSUER, "aud": [AUDIENCE], "sub": subject, "iat": now, "exp": now + minutes * 60,
              "jti": str(uuid.uuid4()), "roles": roles, "status": "ACTIVE"}
    if scope:
        claims["scope"] = scope
    return jwt.encode(claims, key, algorithm="ES256", headers={"kid": KID})


def jwks(key):
    numbers = key.public_key().public_numbers()

    def b64(n):
        return jwt.utils.base64url_encode(n.to_bytes(32, "big")).decode()

    return {"keys": [{"kty": "EC", "crv": "P-256", "kid": KID, "use": "sig", "alg": "ES256",
                      "x": b64(numbers.x), "y": b64(numbers.y)}]}


EVIDENCE = re.compile(r'<evidence id="([^"]*)" title="([^"]*)" level="([^"]*)" objectives="([^"]*)">\n(.*?)\n</evidence>',
                      re.S)


def lesson(system, user):
    """A deterministic lesson built only from the evidence: what a model must do, without a model."""
    found = EVIDENCE.findall(user)
    blocks = [{"type": "callout", "tone": "info",
               "text": "Pilot stand-in text: written by the local test writer from the approved records, not by an AI "
                       "model. Replace it before any real use."}]
    for ident, title, level, _objectives, text in found[:6]:
        lines = [ln.strip(" -*#|") for ln in text.splitlines() if len(ln.strip(" -*#|")) > 25]
        blocks.append({"type": "heading", "level": 2, "text": title or ident})
        blocks.append({"type": "paragraph", "text": (lines[0] if lines else title)[:600]})
        if len(lines) > 2:
            blocks.append({"type": "list", "ordered": False, "items": [ln[:300] for ln in lines[1:4]]})
    blocks.append({"type": "summary", "items": [(t or i)[:200] for i, t, *_ in found[:5]] or ["(no evidence)"]})
    allowed = re.findall(r'\{"type":"(\w+)"', system)
    blocks = [b for b in blocks if not allowed or b["type"] in allowed]
    note = (f"Pilot stand-in writer, not a model. Quoted {len(found)} records; covered "
            f"{', '.join(sorted({o.strip() for *_, objs, _t in found for o in objs.split(',') if o.strip()})) or 'none'}. "
            "No figures or worked examples were written.")
    return {"blocks": blocks, "citations": [i for i, *_ in found], "objectives": [], "editorialNote": note}


def handler(key, category):
    class Handler(BaseHTTPRequestHandler):
        def log_message(self, *args):
            pass

        def send(self, status, body):
            data = json.dumps(body).encode()
            self.send_response(status)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            self.wfile.write(data)

        def body(self):
            n = int(self.headers.get("Content-Length") or 0)
            return self.rfile.read(n).decode() if n else ""

        def do_GET(self):
            path = self.path.split("?")[0]
            if path == "/.well-known/jwks.json":
                return self.send(200, jwks(key))
            if path == "/api/categories":
                return self.send(200, [{"id": category, "name": "Cambridge Biology (pilot)", "slug": "cambridge-pilot",
                                        "description": "", "displayOrder": 1, "examCount": 0}])
            if path == "/internal/events":
                return self.send(200, [])
            return self.send(404, {"detail": "no stub for " + path})

        def do_POST(self):
            path = self.path.split("?")[0]
            raw = self.body()
            if path == "/oauth2/token":
                subject = "content-service"
                return self.send(200, {"access_token": mint(key, ["SERVICE"], subject,
                                                            "billing.learning-access catalog.internal", 10),
                                       "token_type": "Bearer", "expires_in": 600})
            if path == "/internal/learning-access-decisions":
                return self.send(200, {"allowed": False, "reason": "NO_PLAN", "until": None})
            if path in ("/v1/chat/completions", "/chat/completions"):
                req = json.loads(raw)
                system = next((m["content"] for m in req["messages"] if m["role"] == "system"), "")
                user = next((m["content"] for m in req["messages"] if m["role"] == "user"), "")
                out = json.dumps(lesson(system, user))
                return self.send(200, {"id": "pilot-" + uuid.uuid4().hex, "object": "chat.completion",
                                       "model": req.get("model", "pilot-stub"),
                                       "choices": [{"index": 0, "finish_reason": "stop",
                                                    "message": {"role": "assistant", "content": out}}],
                                       "usage": {"prompt_tokens": len(system + user) // 4,
                                                 "completion_tokens": len(out) // 4}})
            return self.send(404, {"detail": "no stub for " + path})

    return Handler


def main():
    if sys.argv[1] == "token":
        key = load_key(sys.argv[2])
        role = sys.argv[3]
        subject = sys.argv[4] if len(sys.argv) > 4 else str(uuid.uuid5(uuid.NAMESPACE_URL, "pilot-" + role))
        roles = {"ADMIN": ["STUDENT", "ADMIN"], "REVIEWER": ["STUDENT", "REVIEWER"], "STUDENT": ["STUDENT"]}[role]
        print(mint(key, roles, subject))
        return
    port, category, key_file = int(sys.argv[2]), sys.argv[3], sys.argv[4]
    key = load_key(key_file)
    ThreadingHTTPServer(("127.0.0.1", port), handler(key, category)).serve_forever()


if __name__ == "__main__":
    main()
