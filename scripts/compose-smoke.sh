#!/usr/bin/env bash
# Smoke test of the volume profiles: renders `docker compose config` for the
# default and for each preset and checks the rendered settings.
# Requires docker compose and jq. Needs no running containers.
set -euo pipefail

root="$(cd "$(dirname "$0")/.." && pwd)"
cd "$root"

failures=0
fail() { echo "FAIL: $*" >&2; failures=$((failures + 1)); }

render() { # $1 = env file or empty
  if [ -n "$1" ]; then
    docker compose --env-file "$1" config --format json
  else
    # An empty env file keeps the default run independent of a local .env.
    docker compose --env-file /dev/null config --format json
  fi
}

# check <label> <json> <jq path> <expected>
check() {
  local actual
  actual="$(jq -r "$3" <<<"$2")"
  [ "$actual" = "$4" ] || fail "$1: $3 = '$actual', expected '$4'"
}

mocks="mock-alpha mock-beta mock-gamma"

# The Mock variables the Mock reads (spec 005). No other MOCK_ variable may appear.
allowed_mock_vars='["MOCK_PROVIDER_ID","MOCK_FORMAT","MOCK_SEED","MOCK_START_DATE","MOCK_DAYS","MOCK_MIN_ITINERARIES_PER_DAY","MOCK_MAX_ITINERARIES_PER_DAY","MOCK_MIN_LATENCY_MS","MOCK_MAX_LATENCY_MS","MOCK_FAILURE_PERCENT","MOCK_FAULT_SEED"]'

# verify <label> <env file or ''> <min-max volume> <mock opts> <backend opts> <mock mem> <backend mem> <timeout> <wait>
verify() {
  local label="$1" json
  json="$(render "$2")"
  for m in $mocks; do
    check "$label/$m" "$json" ".services[\"$m\"].environment.MOCK_MIN_ITINERARIES_PER_DAY" "${3%-*}"
    check "$label/$m" "$json" ".services[\"$m\"].environment.MOCK_MAX_ITINERARIES_PER_DAY" "${3#*-}"
    check "$label/$m" "$json" ".services[\"$m\"].environment.JAVA_TOOL_OPTIONS" "$4"
    check "$label/$m" "$json" ".services[\"$m\"].mem_limit // \"0\" | tostring" "$6"
    local extra
    extra="$(jq -r --argjson ok "$allowed_mock_vars" \
      ".services[\"$m\"].environment | keys | map(select(startswith(\"MOCK_\"))) | map(select(. as \$k | \$ok | index(\$k) | not)) | join(\",\")" <<<"$json")"
    [ -z "$extra" ] || fail "$label/$m: unexpected Mock variables: $extra"
  done
  check "$label/backend" "$json" '.services.backend.environment.JAVA_TOOL_OPTIONS' "$5"
  check "$label/backend" "$json" '.services.backend.mem_limit // "0" | tostring' "$7"
  check "$label/backend" "$json" '.services.backend.environment.SEARCH_PROVIDER_TIMEOUT' "$8"
  check "$label/backend" "$json" '.services.backend.environment.RESULT_STORE_SINGLE_FLIGHT_WAIT' "$9"
}

# Default: 100,000 to 1,000,000 itineraries per Provider per day, spec 015 timeouts.
verify default "" 100000-1000000 "" "" 0 0 PT6S PT15S
# 100k preset.
verify volume-100k presets/volume-100k.env 100000-100000 -Xmx512m -Xmx512m 1073741824 1073741824 PT20S PT40S
# 1m preset: Backend heap is the Memory_Bound.
verify volume-1m presets/volume-1m.env 1000000-1000000 -Xmx2g -Xmx512m 3221225472 1073741824 PT60S PT150S

# Fault presets: each provider has its own latency, failure share and fault seed.
# check_faults <label> <env file or ''> then, per provider, min max failure seed.
check_faults() {
  local label="$1" json provider i=0
  json="$(render "$2")"
  shift 2
  for provider in mock-alpha mock-beta mock-gamma; do
    check "$label/$provider" "$json" ".services[\"$provider\"].environment.MOCK_MIN_LATENCY_MS" "$1"
    check "$label/$provider" "$json" ".services[\"$provider\"].environment.MOCK_MAX_LATENCY_MS" "$2"
    check "$label/$provider" "$json" ".services[\"$provider\"].environment.MOCK_FAILURE_PERCENT" "$3"
    check "$label/$provider" "$json" ".services[\"$provider\"].environment.MOCK_FAULT_SEED" "$4"
    shift 4
  done
}
check_faults default-faults "" 100 5000 5 42  100 5000 5 42  100 5000 5 42
check_faults demo presets/demo.env 100 800 5 101  300 2000 15 202  1000 5000 30 303
check_faults test presets/test.env 0 0 30 101  0 0 30 202  0 0 30 303
if [ "$failures" -gt 0 ]; then
  echo "$failures check(s) failed" >&2
  exit 1
fi
echo "compose smoke test passed"
