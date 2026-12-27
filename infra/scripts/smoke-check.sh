#!/usr/bin/env bash
# Quick checks of a running site from the outside, after a deployment (AI extension Phase 14).
# Read-only: it only sends GET requests and needs no sign-in. Exit code 0 when everything passed.
#
#   infra/scripts/smoke-check.sh https://leenexlabs.duckdns.org
#   SKIP_HEADERS=1 infra/scripts/smoke-check.sh http://localhost:5173   # a dev server without the web server's headers
set -uo pipefail
BASE="${1:-http://localhost:8088}"
BASE="${BASE%/}"
pass=0
fail=0
CURL_OPTS=()
[ -z "${SMOKE_RESOLVE:-}" ] || CURL_OPTS+=(--resolve "$SMOKE_RESOLVE")

check() { # name expected-status path
  local got
  got=$(curl "${CURL_OPTS[@]}" -s -o /dev/null -w '%{http_code}' --max-time 20 "$BASE$3")
  if [ "$got" = "$2" ]; then
    echo "PASS  $1 ($3 → $got)"
    pass=$((pass + 1))
  else
    echo "FAIL  $1 ($3 → $got, expected $2)"
    fail=$((fail + 1))
  fi
}

echo "== $BASE"
check "web app"                                200 /
check "exam catalogue (catalog-service)"       200 /api/exams
check "plans (subscription-service)"           200 /api/plans
check "signed-out user is not signed in"       401 /api/users/me
check "AI layer is reachable and protected"    401 /api/admin/ai/jobs
check "AI overview is protected"               401 /api/admin/ai/overview
check "review queue is protected"              401 /api/review/ai-questions
check "guest exams answer (no visit yet)"      401 /api/guest/session
check "Learn catalogue (content-service)"      200 /api/lessons/categories
check "Learning admin is protected"            401 /api/admin/lessons/categories
check "Lessons need a sign-in"                 401 /api/lessons/subtopics/00000000-0000-0000-0000-000000000000
check "internal routes are not exposed"        404 /api/internal/events

if [ -z "${SKIP_HEADERS:-}" ]; then
  headers=$(curl "${CURL_OPTS[@]}" -s -D - -o /dev/null --max-time 20 "$BASE/")
  for h in "content-security-policy: default-src 'self'" "x-content-type-options: nosniff" "referrer-policy: strict-origin-when-cross-origin"; do
    if grep -qi "^${h}" <<<"$headers"; then
      echo "PASS  header ${h%%:*}"
      pass=$((pass + 1))
    else
      echo "FAIL  header ${h%%:*} missing or different"
      fail=$((fail + 1))
    fi
  done
  case "$BASE" in
    https://*)
      if grep -qi '^strict-transport-security:' <<<"$headers"; then
        echo "PASS  header strict-transport-security"; pass=$((pass + 1))
      else
        echo "FAIL  header strict-transport-security missing"; fail=$((fail + 1))
      fi ;;
  esac
fi

echo "Result: $pass passed, $fail failed"
[ "$fail" -eq 0 ]
