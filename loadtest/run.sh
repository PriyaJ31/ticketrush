#!/usr/bin/env bash
# One load-test run: users, a fresh 500-seat event, k6, then database checks. Fails if anything is inconsistent.
# Needs: Docker, Node 22+, and the API running on port 8080. Settings: USERS, VUS, THINK_SECONDS, HOLD_ATTEMPTS.
set -euo pipefail
cd "$(dirname "$0")/.."

USERS="${USERS:-5000}"
VUS="${VUS:-$USERS}"
compose=(docker compose --env-file .env -f infra/docker-compose.yml)
db() { "${compose[@]}" exec -T postgres sh -c 'psql -X -q -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" "$@"' psql "$@"; }

curl -sf http://localhost:8080/actuator/health >/dev/null || {
  echo "The API is not answering on port 8080. Start it first." >&2
  exit 1
}

echo "== Preparing $USERS users"
node loadtest/prepare-users.mjs "$USERS"

EVENT_ID="$(db -t -A < loadtest/new-event.sql)"
echo "== Created event $EVENT_ID with 500 seats"

mkdir -p loadtest/results
log="loadtest/results/$(date +%Y%m%d-%H%M%S).log"
echo "== Running k6: $USERS users, $VUS at once (full output also in $log)"

# The files are copied into the container, so Docker needs no access to this folder.
export EVENT_ID USERS VUS
"${compose[@]}" --profile loadtest rm -f -s k6 >/dev/null 2>&1
"${compose[@]}" --profile loadtest create k6 >/dev/null 2>&1
container="$("${compose[@]}" --profile loadtest ps -a -q k6)"
staging="$(mktemp -d)"
trap 'rm -rf "$staging"; docker rm -f "$container" >/dev/null 2>&1 || true' EXIT
cp loadtest/booking-rush.js loadtest/.tokens.json "$staging"/
chmod 644 "$staging"/booking-rush.js "$staging"/.tokens.json # k6 runs as its own user inside the container
docker cp "$staging"/booking-rush.js "$container":/home/k6/
docker cp "$staging"/.tokens.json "$container":/home/k6/

k6_status=0
docker start -a "$container" 2>&1 | tee "$log" || k6_status=$?

echo "== Waiting for the outbox to drain"
for _ in $(seq 1 60); do
  pending="$(echo "SELECT count(*) FROM outbox WHERE published_at IS NULL" | db -t -A)"
  [ "$pending" = "0" ] && break
  sleep 1
done

echo "== Result" | tee -a "$log"
db -v event_id="$EVENT_ID" < loadtest/summary.sql | tee -a "$log"
echo "== Consistency checks" | tee -a "$log"
checks="$(db -t -A -F '|' -v event_id="$EVENT_ID" < loadtest/verify.sql)"
echo "$checks" | awk -F'|' '{ printf "%-4s %-48s %s\n", ($2 == 0 ? "ok" : "FAIL"), $1, $2 }' | tee -a "$log"

if echo "$checks" | awk -F'|' '$2 != 0 { bad = 1 } END { exit !bad }'; then
  echo "FAILED: the database is inconsistent" | tee -a "$log"
  exit 1
fi
if [ "$k6_status" != "0" ]; then
  echo "FAILED: k6 thresholds were not met (exit $k6_status); the database checks passed" | tee -a "$log"
  exit "$k6_status"
fi
echo "PASSED" | tee -a "$log"
