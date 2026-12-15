# OTA Flight Aggregation & Cache Optimisation System

An online travel agency backend and dashboard. It queries three mock flight providers (JSON, nested XML and CSV) at the same time, deduplicates identical itineraries, keeps the cheapest, applies a 5% markup (12% when any segment is flown by a budget carrier), drops invalid itineraries, and serves the result through a keyset-paginated search API and a React dashboard. Results are stored in Postgres with a TTL, so repeated searches do not call the providers.

For the architecture, data modelling, pagination and trade-offs read [SOLUTION.md](SOLUTION.md).

## Prerequisites

- Docker with Docker Compose v2. Free host ports `3000`, `8080`, `8081`, `8082` and `8083`.
- To run the tests outside Docker: Java 25, Maven and Node.js with npm. The backend integration tests use Testcontainers, so they also need a running Docker.

The stack was tested with Docker at 10 CPUs and 7.7 GiB. Each mock generates 100,000 to 1,000,000 itineraries in memory at startup, so give Docker several GiB.

## Run

```sh
docker compose up --build
```

The first build downloads images and compiles everything. The mocks take a little while to become healthy, and the backend and frontend start after them.

| What | URL |
|---|---|
| Dashboard | http://localhost:3000 |
| Backend API | http://localhost:8080/api/itineraries |
| Health | http://localhost:8080/api/health |
| Mock Alpha (JSON), Beta (XML), Gamma (CSV) | http://localhost:8081, 8082, 8083 |

Stop and remove everything, including the database volume:

```sh
docker compose down -v
```

## Try it

Each mock holds 100,000 to 1,000,000 itineraries (drawn per provider) for `2026-12-14`, with latency between 100 and 5000 ms. The first search of a route calls the three providers and takes a few seconds. Repeat searches and filter changes are served from Postgres.

1. Open http://localhost:3000.
2. Pick origin London (`LHR`), destination Madrid (`MAD`) from the dropdowns and date `2026-12-14`. If a route has no flights, the page says so. To find other routes, look at the first legs returned by a mock: `curl -s 'http://localhost:8081/itineraries?date=2026-12-14' | head -c 600`.
3. Filter by max price (final price, markup included) and by carrier (`IB`, `VY`, `BA`, `LH`, `AF`, `KL`, `FR`, `U2`, separated by commas or spaces). The page shows the total number of matching results and "Page x of y". Use Next and Previous to page.

The same with `curl`:

```sh
# First page. The response has the offers, page.nextCursor and one status per provider.
curl -s 'http://localhost:8080/api/itineraries?origin=LHR&destination=MAD&date=2026-12-14'

# Filters. Repeat carrier for several carriers.
curl -s 'http://localhost:8080/api/itineraries?origin=LHR&destination=MAD&date=2026-12-14&maxPrice=250&carrier=IB&carrier=VY'

# Next page: same search and filters, plus the cursor from the previous response.
curl -s 'http://localhost:8080/api/itineraries?origin=LHR&destination=MAD&date=2026-12-14&cursor=<page.nextCursor>'
```

Errors: `400` for invalid parameters or cursor (`INVALID_CURSOR`, `INVALID_MAX_PRICE`, `INVALID_CARRIER`), `410 RESULT_SET_EXPIRED` for a cursor whose set expired (search again), `503 ALL_PROVIDERS_UNAVAILABLE` when every provider failed and no stale set exists. A search where one provider fails still answers 200 with the others' offers and a `FAILED` or `TIMED_OUT` status for it.

### Try a provider failure

Stop one mock, then search a route you have not searched before. The answer is still 200, with that provider marked as failed:

```sh
docker compose stop mock-beta
curl -s 'http://localhost:8080/api/itineraries?origin=MAD&destination=LHR&date=2026-12-14'
docker compose start mock-beta
```

Stopping all three mocks on a new route gives the 503. Stopping them after a search, then searching it again once the stored set has expired (5 minutes by default), serves the expired set with `page.stale: true`.

## Presets

By default each mock answers after 100 to 5000 ms and fails 5% of requests with an HTTP 500, so a search can show a provider as `FAILED` now and then. Presets under `presets/` change the mock latency, failure rate and volume. Each provider has its own `ALPHA_*`, `BETA_*` and `GAMMA_*` latency, failure and fault-seed variables. Pass a preset with `--env-file`:

```sh
docker compose --env-file presets/demo.env up --build          # per-provider latency and 5%, 15%, 30% failures
docker compose --env-file presets/test.env up --build          # no latency, 30% failures, fixed seeds
docker compose --env-file presets/volume-100k.env up --build   # exactly 100,000 itineraries per provider per day, larger timeouts
docker compose --env-file presets/volume-1m.env up --build     # exactly 1,000,000 per provider per day, 2 GB mock heap, 60 s provider timeout
```

## Pricing settings

An itinerary whose first departure airport is in a blocked country costs a flat fuel surcharge more, added after the markup. An itinerary with at least one budget carrier segment (`FR`, `U2`, `VY`) is marked up by the budget markup instead of the standard one. The backend reads these settings at startup, so a change needs a restart. Stored result sets keep their old prices until they expire (5 minutes by default).

- `PRICING_FUEL_SURCHARGE_BLOCKED_COUNTRIES` (`pricing.fuel-surcharge.blocked-countries`): comma-separated ISO alpha-2 country codes. Empty by default in the backend. The compose file defaults it to `ES`, so searches from Madrid show the surcharge. Set it to an empty value to switch the surcharge off.
- `PRICING_FUEL_SURCHARGE_AMOUNT` (`pricing.fuel-surcharge.amount`): the fee in euros, `45.00` by default. The compose file does not forward this one, so add it to the backend `environment` to change it.
- `PRICING_BUDGET_MARKUP_PERCENT` (`pricing.budget-markup-percent`): the markup in percent for itineraries with a budget carrier segment, `12` by default. The compose file forwards it. The standard markup stays at `pricing.markup-percent` (5 by default). Both accept 0 to 100.

```sh
PRICING_FUEL_SURCHARGE_BLOCKED_COUNTRIES=ES,PT docker compose up --build
```

An invalid country code, amount or markup percent stops the backend at startup with a message naming the setting and the value.

## Run the tests

Backend (unit, architecture and integration tests; needs Docker for Testcontainers):

```sh
cd backend && mvn test
```

Mock module:

```sh
cd mock && mvn test
```

Frontend:

```sh
cd frontend && npm install && npm test
```

Resilience scenarios run the real mock jars as child processes against a real backend. Build the mock jar first, otherwise those tests are skipped with a reason that names the jar:

```sh
mvn -f mock/pom.xml package -DskipTests
mvn -f backend/pom.xml test
```

The slow test of the mock (a mock at 1,000,000 itineraries per day answers only the searched route and date) is excluded by default:

```sh
cd mock && mvn test -Pslow
```

Check the rendered Compose settings of the default run and of each preset (needs `docker compose` and `jq`, starts no containers):

```sh
scripts/compose-smoke.sh
```

Load benchmark (needs Docker only, runs k6 from a pinned image against its own compose project):

```sh
perf/run.sh small     # or 100k, or 1m
```

## Documents

- [SOLUTION.md](SOLUTION.md): architectural decisions and AI tools, data modelling and pagination, limitations and trade-offs.
- [docs/ASSIGNMENT.md](docs/ASSIGNMENT.md): the assignment.
- [docs/adr/](docs/adr/README.md): architecture decision records, with the alternatives considered.
- [docs/performance/](docs/performance/): benchmark reports, query plans and tuning notes.
- [docs/AI_WORKFLOW.md](docs/AI_WORKFLOW.md): per-spec log of how AI was used.
- [ROADMAP.md](ROADMAP.md) and [PROPOSED_SOLUTION.md](PROPOSED_SOLUTION.md): the plan and the initial vision.
- `.kiro/`: steering, agent and specs (000 to 016) used to build the project.
