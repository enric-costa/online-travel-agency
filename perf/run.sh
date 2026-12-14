#!/usr/bin/env bash
# Benchmark harness (spec 016). Usage: perf/run.sh <small|100k|1m>
#
# Starts the compose stack under its own project name (ota-perf, with its own database volume, so
# the development stack and its data are never touched), runs the k6 scenarios from a pinned image,
# samples docker stats, explains the page queries, collects the backend log and writes
# docs/performance/report-<profile>-<date>.md.
#
# Environment (all optional):
#   PERF_KEEP=1          keep the stack and its data from an earlier run (the cold search is then not cold)
#   PERF_DOWN=1          stop the stack at the end
#   PERF_CLEANUP=0       skip the timed delete of the largest stored set
#   PERF_ORIGIN, PERF_DESTINATION, PERF_ORIGIN2, PERF_DESTINATION2, PERF_DATE, PERF_CARRIER,
#   PERF_MAX_PRICE, PERF_VUS, PERF_DURATION, PERF_PAGES, PERF_STAMPEDE_CLIENTS  scenario settings
#   PERF_RUN_LABEL       label of the run in the report, for example "baseline" or "final"
#   K6_IMAGE             k6 image (default pinned below)
set -euo pipefail

PROFILE="${1:-}"
if [[ ! "$PROFILE" =~ ^(small|100k|1m)$ ]]; then
  echo "usage: perf/run.sh <small|100k|1m>" >&2
  exit 2
fi

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"

K6_IMAGE="${K6_IMAGE:-grafana/k6:1.0.0}"
DATE="$(date +%F)"
RUN_LABEL="${PERF_RUN_LABEL:-run}"
OUT="$ROOT/perf/out/$PROFILE-$DATE"
REPORT="$ROOT/docs/performance/report-$PROFILE-$DATE.md"
export COMPOSE_PROJECT_NAME=ota-perf

COMPOSE=(docker compose)
if [[ "$PROFILE" != "small" ]]; then
  PRESET="$ROOT/presets/volume-$PROFILE.env"
  [[ -f "$PRESET" ]] || { echo "missing $PRESET" >&2; exit 2; }
  COMPOSE+=(--env-file "$PRESET")
  set -a; . "$PRESET"; set +a
fi

# The same fixed requests every run.
export PERF_ORIGIN="${PERF_ORIGIN:-LHR}" PERF_DESTINATION="${PERF_DESTINATION:-MAD}"
export PERF_ORIGIN2="${PERF_ORIGIN2:-MAD}" PERF_DESTINATION2="${PERF_DESTINATION2:-LHR}"
export PERF_DATE="${PERF_DATE:-2026-12-14}" PERF_CARRIER="${PERF_CARRIER:-IB}" PERF_MAX_PRICE="${PERF_MAX_PRICE:-500}"
export PERF_VUS="${PERF_VUS:-4}" PERF_DURATION="${PERF_DURATION:-30s}" PERF_PAGES="${PERF_PAGES:-20}"
export PERF_STAMPEDE_CLIENTS="${PERF_STAMPEDE_CLIENTS:-20}"

rm -rf "$OUT"
mkdir -p "$OUT" "$ROOT/docs/performance"
chmod 777 "$OUT"

log() { echo "[perf] $*"; }

# --- stack ---------------------------------------------------------------------------------------
if [[ "${PERF_KEEP:-0}" != "1" ]]; then
  log "removing the previous $COMPOSE_PROJECT_NAME stack and its data"
  "${COMPOSE[@]}" down -v --remove-orphans >/dev/null 2>&1 || true
fi
START_TS="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
log "starting profile $PROFILE"
"${COMPOSE[@]}" up --build -d --wait backend

BACKEND_ID="$("${COMPOSE[@]}" ps -q backend)"
NETWORK="$(docker inspect -f '{{range $k, $v := .NetworkSettings.Networks}}{{$k}}{{end}}' "$BACKEND_ID")"
CONTAINERS="$("${COMPOSE[@]}" ps -q | tr '\n' ' ')"

# --- environment ---------------------------------------------------------------------------------
{
  echo "profile=$PROFILE"
  echo "label=$RUN_LABEL"
  echo "date=$DATE"
  echo "started=$START_TS"
  echo "git_commit=$(git rev-parse --short HEAD 2>/dev/null || echo unknown)"
  echo "git_dirty=$(git status --porcelain 2>/dev/null | wc -l | tr -d ' ')"
  echo "os=$(uname -srm)"
  if [[ "$(uname)" == "Darwin" ]]; then
    echo "cpu=$(sysctl -n machdep.cpu.brand_string 2>/dev/null || echo unknown)"
    echo "host_cores=$(sysctl -n hw.ncpu 2>/dev/null || echo unknown)"
    echo "host_memory_bytes=$(sysctl -n hw.memsize 2>/dev/null || echo unknown)"
  else
    echo "cpu=$(grep -m1 'model name' /proc/cpuinfo 2>/dev/null | cut -d: -f2- | xargs || echo unknown)"
    echo "host_cores=$(nproc 2>/dev/null || echo unknown)"
    echo "host_memory_bytes=$(awk '/MemTotal/ {print $2 * 1024}' /proc/meminfo 2>/dev/null || echo unknown)"
  fi
  echo "docker_version=$(docker version -f '{{.Server.Version}}' 2>/dev/null || echo unknown)"
  echo "docker_cpus=$(docker info -f '{{.NCPU}}' 2>/dev/null || echo unknown)"
  echo "docker_memory_bytes=$(docker info -f '{{.MemTotal}}' 2>/dev/null || echo unknown)"
  echo "k6_image=$K6_IMAGE"
  echo "postgres_image=$(docker inspect -f '{{.Config.Image}}' "$("${COMPOSE[@]}" ps -q postgres)" 2>/dev/null || echo unknown)"
  echo "mock_itineraries_per_day=${MOCK_MIN_ITINERARIES_PER_DAY:-100000}-${MOCK_MAX_ITINERARIES_PER_DAY:-1000000}"
  echo "mock_java_opts=${MOCK_JAVA_OPTS:-}"
  echo "backend_java_opts=${BACKEND_JAVA_OPTS:-}"
  echo "mock_mem_limit=${MOCK_MEM_LIMIT:-0}"
  echo "backend_mem_limit=${BACKEND_MEM_LIMIT:-0}"
  echo "search_provider_timeout=${SEARCH_PROVIDER_TIMEOUT:-PT6S}"
  echo "single_flight_wait=${RESULT_STORE_SINGLE_FLIGHT_WAIT:-PT15S}"
  echo "route1=$PERF_ORIGIN-$PERF_DESTINATION"
  echo "route2=$PERF_ORIGIN2-$PERF_DESTINATION2"
  echo "search_date=$PERF_DATE"
  echo "carrier=$PERF_CARRIER"
  echo "max_price=$PERF_MAX_PRICE"
  echo "vus=$PERF_VUS"
  echo "duration=$PERF_DURATION"
  echo "pages=$PERF_PAGES"
  echo "stampede_clients=$PERF_STAMPEDE_CLIENTS"
} > "$OUT/env.txt"

# --- docker stats sampling -----------------------------------------------------------------------
echo "timestamp,container,cpu_percent,mem_usage,mem_percent" > "$OUT/docker-stats.csv"
(
  while true; do
    # shellcheck disable=SC2086
    docker stats --no-stream --format '{{.Name}},{{.CPUPerc}},{{.MemUsage}},{{.MemPerc}}' $CONTAINERS 2>/dev/null \
      | while IFS= read -r line; do echo "$(date -u +%Y-%m-%dT%H:%M:%SZ),$line"; done >> "$OUT/docker-stats.csv" || true
    sleep 2
  done
) &
SAMPLER=$!
trap 'kill "$SAMPLER" 2>/dev/null || true' EXIT

# --- k6 scenarios --------------------------------------------------------------------------------
run_k6() {
  local name="$1"
  log "k6 scenario $name"
  docker run --rm --network "$NETWORK" \
    -e BASE_URL=http://backend:8080 \
    -e PERF_ORIGIN -e PERF_DESTINATION -e PERF_ORIGIN2 -e PERF_DESTINATION2 -e PERF_DATE \
    -e PERF_CARRIER -e PERF_MAX_PRICE -e PERF_VUS -e PERF_DURATION -e PERF_PAGES -e PERF_STAMPEDE_CLIENTS \
    -v "$ROOT/perf/k6:/scripts:ro" -v "$OUT:/out" \
    "$K6_IMAGE" run --quiet --summary-export="/out/$name.json" "/scripts/$name.js" \
    > "$OUT/$name.txt" 2>&1 || log "scenario $name exited with a failure (see $OUT/$name.txt)"
}

# The order matters: cold fills route 1, the stampede is cold on route 2, the other two read route 1.
run_k6 cold
run_k6 stampede
run_k6 first-page
run_k6 keyset

# --- query plans ---------------------------------------------------------------------------------
log "explaining the page queries"
WITH_OFFERS="$("${COMPOSE[@]}" exec -T postgres psql -U ota -d ota -tA \
  -c "select count(*) from result_set where status = 'ready' and offer_count > 0" | tr -d '[:space:]')"
if [[ "$WITH_OFFERS" == "0" ]]; then
  echo "No stored result set with offers: the plans were not measured (the route has no offers at this profile)." > "$OUT/explain.txt"
else
  "${COMPOSE[@]}" exec -T postgres psql -U ota -d ota -v ON_ERROR_STOP=1 -f - \
    < "$ROOT/perf/sql/explain.sql" > "$OUT/explain.txt" 2>&1 || log "explain failed (see $OUT/explain.txt)"
fi

# --- timed cleanup of the largest stored set -----------------------------------------------------
if [[ "${PERF_CLEANUP:-1}" != "0" ]]; then
  log "timing the delete of the largest stored set"
  "${COMPOSE[@]}" exec -T postgres psql -U ota -d ota -v ON_ERROR_STOP=1 > "$OUT/cleanup.txt" 2>&1 <<'SQL' || log "cleanup timing failed"
update result_set set expires_at = now() - interval '1 second'
 where id = (select id from result_set order by offer_count desc limit 1);
select offer_count as cleanup_offers from result_set where expires_at <= now() \gset
\echo PERF_CLEANUP offers=:cleanup_offers
\timing on
delete from result_set where expires_at <= now();
SQL
fi

# --- backend log ---------------------------------------------------------------------------------
docker logs --since "$START_TS" "$BACKEND_ID" > "$OUT/backend.log" 2>&1 || true
kill "$SAMPLER" 2>/dev/null || true
trap - EXIT

# --- report --------------------------------------------------------------------------------------
python3 "$ROOT/perf/report.py" "$OUT" "$REPORT"
log "report written to ${REPORT#"$ROOT"/}"

if [[ "${PERF_DOWN:-0}" == "1" ]]; then
  "${COMPOSE[@]}" down >/dev/null 2>&1 || true
fi
