# OTA Flight Aggregation & Cache Optimisation System

A flight aggregation system built in stages. This repository currently holds the foundation: a Java 25 backend with a health endpoint, a React + TypeScript frontend page that shows backend health, and a Docker Compose stack that runs both.

## Prerequisites

To run the stack:

- Docker with Docker Compose v2 (`docker compose`).
- Free host ports `3000`, `8080`, `8081`, `8082` and `8083`.

To run the tests or the applications outside Docker (optional):

- Java 25 and Maven (backend).
- Node.js and npm (frontend).

## Start the stack

```sh
docker compose up --build
```

The frontend container starts after the backend reports healthy.

### Presets

Two presets under `presets/` set the mock latency and failure behaviour. Pick one with `--env-file`:

```sh
docker compose --env-file presets/demo.env up --build
docker compose --env-file presets/test.env up --build
```

- `presets/demo.env`: per-provider latency (Alpha 100-800 ms, Beta 300-2000 ms, Gamma 1000-5000 ms) and failure rates of 5%, 15% and 30%.
- `presets/test.env`: no latency, with a 30% failure rate on every provider, so failures can be exercised without waiting. Each provider has a fixed fault seed, so the failure pattern is reproducible.

Faults are off by default: without an `--env-file`, the mocks add no latency and inject no failures.

Warning: under the demo preset, backend search can be slow or return partial results, because the backend does not yet tolerate slow or failing providers. Provider resilience arrives with spec 010.

### Volume profiles

Two more presets set the size of the Mock catalogue (itineraries per Provider per day), the Mock and Backend heaps and the timeouts. Start each profile like this:

```sh
docker compose up --build                                          # default: 1 itinerary per day, spec 015 timeouts
docker compose --env-file presets/volume-100k.env up --build       # 100,000 per Provider per day
docker compose --env-file presets/volume-1m.env up --build         # 1,000,000 per Provider per day
```

| Profile | Mock heap | Backend heap | `SEARCH_PROVIDER_TIMEOUT` | `RESULT_STORE_SINGLE_FLIGHT_WAIT` |
|---|---|---|---|---|
| default | image default | image default | `PT6S` | `PT15S` |
| `volume-100k.env` | `-Xmx512m` | `-Xmx512m` | `PT20S` | `PT40S` |
| `volume-1m.env` | `-Xmx2g` | `-Xmx512m` | `PT60S` | `PT150S` |

A Mock returns only the itineraries of the searched route and date, so these profiles do not make one search store 100k or 1M offers. Performance results, limits and the reasoning for the timeouts are in [SOLUTION.md](SOLUTION.md) section 9 and [docs/performance/](docs/performance/).

## URLs

| What | URL |
|---|---|
| Health Page (frontend) | http://localhost:3000 |
| Health Endpoint (backend) | http://localhost:8080/api/health |

The Health Endpoint returns `{"status":"UP"}`. The frontend also reaches it through its own proxy at `http://localhost:3000/api/health`.

## M1 demo

1. Start the stack:

   ```sh
   docker compose up --build
   ```

2. Open http://localhost:3000.
3. Search the confirmed Known_Route: origin `LIS`, destination `FCO`, date `2026-01-01`.
4. The page shows one offer for flight `VY1000` (Vueling). All three providers sell this itinerary, so only the cheapest is kept, with the 5% OTA markup applied (configurable with `pricing.markup-percent`):

   | Provider price | Price with markup |
   |---|---|
   | ALPHA 230.65 EUR | |
   | BETA 224.67 EUR | 235.90 EUR (shown) |
   | GAMMA 252.57 EUR | |

A route with no flights shows `No results`.

## M2 demo

M2 adds the result store, keyset paging and the `maxPrice` and `carrier` filters. The steps use the UI first and the equivalent `curl` calls after. Details of the API are in [SOLUTION.md](SOLUTION.md) section 4.4 and the decision in [ADR 0012](docs/adr/0012-search-filters.md).

1. Start the stack, which now includes Postgres for the result store:

   ```sh
   docker compose up --build
   ```

2. Pick a route that exists. `docker-compose.yml` sets each mock to 100 to 200 itineraries on `2026-12-12`, with its own seed per provider, so the route is not fixed. Read one from the first itinerary of Alpha (`from` of its first leg and `to` of its last leg):

   ```sh
   curl -s 'http://localhost:8081/itineraries?date=2026-12-12' | head -c 600
   ```

   The mocks add 100 to 5000 ms of latency, so the first search of a route can take a few seconds. The steps below call the route `ORIGIN` to `DESTINATION`.

3. Open http://localhost:3000 and search `ORIGIN`, `DESTINATION` and `2026-12-12` with no filters. The page shows the offers of the first Page, ordered by final price, and the line "N offers on this page".
4. Filter by carrier. Type a carrier code in Carriers (`IB`, `VY`, `BA`, `LH`, `AF`, `KL`, `FR` or `U2`; several codes can be separated by commas or spaces) and search again. Only offers with at least one segment flown by one of those carriers are shown.
5. Filter by max price. Type an amount in Max price, for example `250`, and search again. Only offers with a final price (markup included) up to and including that amount are shown. Carrier and price can be combined.
6. Page. When there are more offers than the page size (25 by default), use Next and Previous. The buttons are disabled while a request runs and when there is no Page in that direction. To see paging on a small route, add `RESULT_STORE_PAGE_SIZE: "2"` to the `backend` environment in `docker-compose.yml` and restart.
7. Repeat the search with other filters. The second search of the route comes back at once, because it reads the stored set and calls no provider. The `providers` statuses and their `elapsedMs` are those of the first search.
8. After the stored set expires (5 minutes for a complete set), Next or Previous shows "The results expired. Please search again." and no offers. Search again to start from the first Page.

The same flow with `curl` (replace `ORIGIN` and `DESTINATION`):

```sh
# First page, no filters. The response holds page.nextCursor and the provider statuses.
curl -s 'http://localhost:8080/api/itineraries?origin=ORIGIN&destination=DESTINATION&date=2026-12-12'

# Filter by carrier. Repeat the parameter for several carriers.
curl -s 'http://localhost:8080/api/itineraries?origin=ORIGIN&destination=DESTINATION&date=2026-12-12&carrier=IB'
curl -s 'http://localhost:8080/api/itineraries?origin=ORIGIN&destination=DESTINATION&date=2026-12-12&carrier=IB&carrier=VY'

# Filter by max price (inclusive, final price) and combine with a carrier.
curl -s 'http://localhost:8080/api/itineraries?origin=ORIGIN&destination=DESTINATION&date=2026-12-12&maxPrice=250'
curl -s 'http://localhost:8080/api/itineraries?origin=ORIGIN&destination=DESTINATION&date=2026-12-12&maxPrice=250&carrier=IB'

# Next page: send the cursor with the same origin, destination, date and filters.
curl -s 'http://localhost:8080/api/itineraries?origin=ORIGIN&destination=DESTINATION&date=2026-12-12&maxPrice=250&carrier=IB&cursor=<page.nextCursor>'

# Time a repeat with other filters. It is fast because no provider is called.
curl -s -o /dev/null -w '%{time_total}s\n' 'http://localhost:8080/api/itineraries?origin=ORIGIN&destination=DESTINATION&date=2026-12-12&carrier=VY'
```

Things to know:

- A cursor works only with the filters it came with. Sending it with another `maxPrice` or `carrier` answers 400 `INVALID_CURSOR`. To change a filter, search again without a cursor.
- Invalid filters answer 400 with `INVALID_MAX_PRICE` (for example `maxPrice=-1`, `maxPrice=1.234` or `maxPrice=abc`) or `INVALID_CARRIER` (for example `carrier=` or `carrier=ABCD`).
- A filter that matches nothing answers 200 with an empty `offers` list, and the page shows `No results`.
- Cursors of the previous spec (version 1) are rejected with 400 after the upgrade. Search again.
- The API gives no total count. The page shows only the number of offers on the current Page.

## Demo: stampede and stale

This shows the stale answer when every provider is down and the 503 when there is nothing to serve. It was run with Docker on the stack in this repository. The stored set normally lives 5 minutes, so the script shortens it to 20 seconds with a temporary Compose override file (`docker-compose.yml` is not edited). The settings are `RESULT_STORE_COMPLETE_TTL`, `RESULT_STORE_PARTIAL_TTL`, `RESULT_STORE_STALE_WINDOW` (10 minutes in `docker-compose.yml`) and `RESULT_STORE_SINGLE_FLIGHT_WAIT` (15 seconds).

1. Create the override file and start the stack:

   ```sh
   cat > /tmp/ttl-override.yml <<'EOF'
   services:
     backend:
       environment:
         RESULT_STORE_COMPLETE_TTL: PT20S
         RESULT_STORE_PARTIAL_TTL: PT20S
   EOF
   docker compose -f docker-compose.yml -f /tmp/ttl-override.yml up --build -d --wait
   ```

2. Search a route. `LHR` to `MAD` on `2026-12-12` exists in the compose catalogue. The first search calls the three mocks and takes a few seconds. All providers are `SUCCESS` and `page.stale` is `false`:

   ```sh
   curl -s 'http://localhost:8080/api/itineraries?origin=LHR&destination=MAD&date=2026-12-12'
   ```

3. Stop the mocks and wait for the stored set to expire (more than 20 seconds):

   ```sh
   docker compose stop mock-alpha mock-beta mock-gamma
   sleep 25
   ```

4. Repeat the same search. The providers fail, so the backend serves the expired set from the stale window. The answer is 200, comes back at once, has `page.stale` `true` and has no cursors (`nextCursor` and `previousCursor` are `null`). The `providers` statuses are those of the stored set:

   ```sh
   curl -s 'http://localhost:8080/api/itineraries?origin=LHR&destination=MAD&date=2026-12-12'
   ```

   In the UI at http://localhost:3000 the same search shows the stale notice and the pager is disabled.

5. Search a route never searched before. There is no stored set to fall back on, so the answer is 503 `ALL_PROVIDERS_UNAVAILABLE` with the three providers `FAILED`, and nothing is stored:

   ```sh
   curl -s -w '\nHTTP %{http_code}\n' 'http://localhost:8080/api/itineraries?origin=MAD&destination=LHR&date=2026-12-12'
   ```

6. Tear down and remove the override file:

   ```sh
   docker compose -f docker-compose.yml -f /tmp/ttl-override.yml down -v
   rm /tmp/ttl-override.yml
   ```

The stampede part (many identical searches on a cold store calling each mock once) is covered by the integration tests, not by this script. It answers 503 `SEARCH_UNAVAILABLE` only when a waiting caller exceeds `RESULT_STORE_SINGLE_FLIGHT_WAIT`. The design and its limits (single flight is per Backend instance, stale Pages have no cursors) are in [SOLUTION.md](SOLUTION.md) section 7.6 and [ADR 0013](docs/adr/0013-stampede-and-stale-policy.md).

## Mock providers

Three mock providers simulate legacy GDS systems. They run from one image and serve the same catalogue (seed `42`) in different formats. Hosts ports `8081`, `8082` and `8083` must be free.

| Provider | Format | Port |
|---|---|---|
| Alpha | JSON | 8081 |
| Beta | XML | 8082 |
| Gamma | CSV | 8083 |

Search with `GET /itineraries?origin=&destination=&date=`. `origin` and `destination` are IATA codes (either letter case) and `date` is an ISO-8601 date. All three filters are optional: an absent or blank filter adds no constraint.

The catalogue is dated: it covers `MOCK_DAYS` days from `MOCK_START_DATE`. The number of itineraries each mock serves per day, each provider drawing its own count, is set by two mandatory variables, `MOCK_MIN_ITINERARIES_PER_DAY` and `MOCK_MAX_ITINERARIES_PER_DAY` (1 to 1,000,000). A mock started without both fails at startup, naming the missing variable. Use the same values in all three mocks so they share one catalogue.

`docker-compose.yml` sets `MOCK_DAYS=1`, `MOCK_MIN_ITINERARIES_PER_DAY=1` and `MOCK_MAX_ITINERARIES_PER_DAY=1` on the three mocks, so each holds one itinerary: the route `LIS` to `FCO` on `2026-01-01`, offered by the three providers at different prices. To get more data, raise the values in `docker-compose.yml` (the same on all three mocks) and rebuild; the route above may then differ, so call the mock without filters to see what it holds.

```sh
curl -i 'http://localhost:8081/itineraries?origin=LIS&destination=FCO&date=2026-01-01'   # Alpha, JSON
curl -i 'http://localhost:8082/itineraries?origin=LIS&destination=FCO&date=2026-01-01'   # Beta, XML
curl -i 'http://localhost:8083/itineraries?origin=LIS&destination=FCO&date=2026-01-01'   # Gamma, CSV
```

A single filter returns everything that matches it, here every itinerary leaving LIS in the window (with the compose catalogue, the one itinerary):

```sh
curl -i 'http://localhost:8081/itineraries?origin=LIS'
```

No filters returns the provider's whole catalogue for the window (one itinerary with the compose values; with large volumes the response is very large):

```sh
curl -i 'http://localhost:8081/itineraries'
```

A date outside the window, or a route with no flights, returns HTTP 200 with the format's empty payload (`[]` for Alpha, an empty `Results` element for Beta, the header line only for Gamma):

```sh
curl -i 'http://localhost:8081/itineraries?date=2026-02-01'
```

A malformed present value returns HTTP 400 with a plain-text message such as `invalid parameter: date`.

Each mock also has a health endpoint:

```sh
curl http://localhost:8081/health
curl http://localhost:8082/health
curl http://localhost:8083/health
```

## Run the tests

Backend:

```sh
mvn test
```

Run it in `backend/`.

Frontend:

```sh
npm test
```

Run it in `frontend/`. Run `npm install` first on a fresh checkout.

### Integration tests

The resilience scenarios live in `backend/src/test/java/com/ota/integration/ResilienceScenariosTest.java`. They run against real mock providers, so build the mock jar first, then run the backend tests from the repository root:

```sh
mvn -f mock/pom.xml package -DskipTests
mvn -f backend/pom.xml test
```

What they need:

- The built mock jar, found under `mock/target/` by default. To use a jar elsewhere, pass its path: `mvn -f backend/pom.xml test -Dmock.jar=<path>`.
- Java 25 and Maven. No Docker is needed: the tests start nine mock processes on free ports and stop them afterwards.

Without the mock jar, these tests are skipped with a reason that names the missing jar. The rest of the backend tests still run.

### Slow tests

The volume tests are tagged `slow` and are excluded from the default run. Run them on demand, in `backend/` and in `mock/`:

```sh
mvn test -Pslow
```

- `backend/`: `MemoryBoundSlowTest` (3 x 1M offers in a 512 MB heap), `PostgresResultStorePlansAtOneMillionSlowTest` (plans on a stored set of 1M offers) and `PoolSizeAndCleanupSlowTest` (pool size and cleanup of an expired 1M set). They need Docker for Testcontainers and take several minutes each (the pool test about 15 minutes). Their output goes to `backend/target/slow/`.
- `mock/`: `MockAtOneMillionSlowTest` (a Mock at 1,000,000 itineraries per day answers only the searched route and date within the heap of `volume-1m.env`).

The 1M evidence in [SOLUTION.md](SOLUTION.md) section 9 comes from these tests, not from the benchmark harness below.

### Benchmark harness

`perf/run.sh <profile>` runs the benchmark for the profile `small`, `100k` or `1m`. It needs Docker and nothing else (k6 runs from the pinned `grafana/k6:1.0.0` image).

```sh
perf/run.sh 100k
PERF_RUN_LABEL=final perf/run.sh 1m
```

It starts the compose stack under its own project name (`ota-perf`, with its own database volume, so the development stack is untouched), runs the k6 scenarios (cold search, first Page, keyset traversal, stampede), samples `docker stats`, explains the page queries and times the cleanup of the largest stored set.

- `PERF_RUN_LABEL` names the run in the report title, for example `baseline` or `final` (default `run`).
- Other optional variables: `PERF_KEEP=1` (keep the stack and data, so the cold search is no longer cold), `PERF_DOWN=1` (stop the stack at the end), `PERF_CLEANUP=0`, and the scenario settings listed at the top of `perf/run.sh`.
- Raw outputs: `perf/out/<profile>-<date>/` (k6 summaries, `docker-stats.csv`, `explain.txt`, `backend.log`, `cleanup.txt`, `env.txt`).
- Report: `docs/performance/report-<profile>-<date>.md`, generated by `perf/report.py` with the Targets, recorded values, phases of a miss, resource use, environment and plans.

The stored set of a harness run is small (1,782 offers at 100k and 17,893 at 1m in the last runs) because the Mock returns only the searched route and date. A PASS in a harness report says only that the run did not exceed the Target on that set. See the final reports in [docs/performance/](docs/performance/) and [ADR 0014](docs/adr/0014-large-volume-miss-path.md).

## Documents

- [PROPOSED_SOLUTION.md](PROPOSED_SOLUTION.md): the architectural vision.
- [SOLUTION.md](SOLUTION.md): the running technical report of the implemented solution.
- [ROADMAP.md](ROADMAP.md): the specs and stages of the project.
- [docs/adr/README.md](docs/adr/README.md): the index of architecture decision records.
- [docs/AI_WORKFLOW.md](docs/AI_WORKFLOW.md): the running log of AI usage per spec.

## Definition of done

Each later spec adds an entry to the AI Workflow Log ([docs/AI_WORKFLOW.md](docs/AI_WORKFLOW.md)) as part of its definition of done.
