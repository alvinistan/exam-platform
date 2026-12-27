#!/usr/bin/env bash
# Says why containers of the exam platform aren't healthy. The deploy job runs it on the server when a deploy fails;
# it can also be run by hand there: bash infra/scripts/explain-unhealthy.sh
#
# It only reads. Deploy logs may be public, so it prints error lines only (never whole logs), hides the values of
# passwords, secrets, keys and tokens, and says "set" or "EMPTY" for the PayHere credentials.
set -uo pipefail

PROJECT="${COMPOSE_PROJECT_NAME:-leenex-exam}"

env_of() { docker inspect --format '{{range .Config.Env}}{{println .}}{{end}}' "$1"; }

# Replaces every secret value from the container's environment (first input) in the text (second input).
hide_secrets() {
  awk '
    NR == FNR {
      eq = index($0, "=")
      if (eq && substr($0, 1, eq - 1) ~ /PASSWORD|SECRET|KEY|TOKEN$|MERCHANT_ID|APP_ID/) {
        v = substr($0, eq + 1)
        if (length(v) >= 4) secret[v] = 1
      }
      next
    }
    {
      for (v in secret) {
        out = ""; rest = $0
        while ((i = index(rest, v)) > 0) { out = out substr(rest, 1, i - 1) "[hidden]"; rest = substr(rest, i + length(v)) }
        $0 = out rest
      }
      print
    }' <(env_of "$1") -
}

found=0
for id in $(docker ps -aq --filter "label=com.docker.compose.project=$PROJECT"); do
  state=$(docker inspect --format '{{.State.Status}} {{if .State.Health}}{{.State.Health.Status}}{{else}}no-healthcheck{{end}}' "$id")
  case "$state" in "running healthy" | "running no-healthcheck") continue ;; esac
  found=1
  service=$(docker inspect --format '{{index .Config.Labels "com.docker.compose.service"}}' "$id")
  echo "=== $service: $state"
  docker inspect --format 'restarts={{.RestartCount}} last-exit-code={{.State.ExitCode}} out-of-memory={{.State.OOMKilled}}' "$id"

  if [ "$service" = subscription-service ]; then
    echo "Payment settings (from .env on the server):"
    env_of "$id" | awk -F= '
      /^(SPRING_PROFILES_ACTIVE|PAYMENT_PROVIDER|PAYHERE_SANDBOX|PAYMENTS_ALLOW_SANDBOX_IN_PROD|PUBLIC_BASE_URL)=/ { print "  " $0 }
      /^(PAYHERE_MERCHANT_ID|PAYHERE_MERCHANT_SECRET)=/ { print "  " $1 "=" (length($0) > length($1) + 1 ? "(set)" : "EMPTY") }'
  fi

  echo "Reason from its log:"
  # Each start of a crash-looping service logs the same lines, so show each line once.
  reason=$(docker logs --tail 600 "$id" 2>&1 \
    | grep -E 'Caused by:|APPLICATION FAILED TO START|Application run failed|Exception:|FATAL|OutOfMemory|Reason:' \
    | sed -E 's/^[0-9T:.+Z-]+ +//' | cut -c1-600 | hide_secrets "$id" | awk '!seen[$0]++' | tail -n 12)
  echo "${reason:-  (no error lines found; run: docker logs --tail 200 $id)}"
  root=$(printf '%s\n' "$reason" | grep 'Caused by:' | tail -n 1 | sed 's/.*Caused by: //')
  echo "::error::$service did not start: ${root:-see the lines above}"
done
[ "$found" = 1 ] || echo "Every container is healthy now."
