# Solution

Flight Aggregation & Cache Optimisation System for an Online Travel Agency. The three sections below follow the delivery section of [docs/ASSIGNMENT.md](docs/ASSIGNMENT.md). Run and test instructions are in the [README](README.md). Every material decision has an ADR in [docs/adr/](docs/adr/README.md), and the measurements are in [docs/performance/](docs/performance/).

## 1. Architectural decisions and AI tools utilised

### 1.1 Architecture

```mermaid
flowchart LR
  Browser --> FE[frontend: React + nginx :3000]
  FE -->|/api| BE[backend: Spring Boot :8080]
  BE --> PG[(Postgres 17: result store)]
  BE --> A[mock-alpha: JSON]
  BE --> B[mock-beta: XML]
  BE --> G[mock-gamma: CSV]
```

`docker compose up --build` starts six containers: backend, frontend, Postgres and three mocks (one image, three configurations).

Inside the backend, a search takes one of three paths: a cache hit, a miss, or a follow-up page.

```mermaid
flowchart TD
  REQ["GET /api/itineraries<br/>origin, destination, date, maxPrice, carrier, cursor"] --> CTRL["REST controller (infrastructure)<br/>validates parameters, maps DTOs"]
  CTRL --> CACHE["CachedFlightSearch (domain, decorator)"]

  CACHE -->|"cursor present"| PAGE["Read page from store only<br/>verify HMAC, never call providers<br/>expired set: 410"]
  CACHE -->|"no cursor"| LOOKUP{"Ready, unexpired set<br/>for date + origin + destination?"}
  LOOKUP -->|"hit"| FIRST["First page from the store<br/>filters + keyset, no provider call"]
  LOOKUP -->|"miss"| SF["SingleFlight per search key<br/>one aggregation, other callers wait"]

  SF --> LIVE["SearchFlights (domain)<br/>one shared deadline, virtual threads"]
  LIVE --> A["AlphaAdapter: JSON stream"]
  LIVE --> B["BetaAdapter: XML stream"]
  LIVE --> G["GammaAdapter: CSV stream"]
  A --> MA[("mock-alpha")]
  B --> MB[("mock-beta")]
  G --> MG[("mock-gamma")]

  A & B & G -->|"one ProviderOffer at a time"| VAL["Validate: 6 rules<br/>(routes, overlaps, layover 30 min to 12 h)<br/>invalid offers dropped"]
  VAL --> MEM["In-memory intake per provider<br/>(limit: search.max-in-memory-offers)"]
  MEM --> DEDUP["Cheapest per ItineraryKey in a hash map<br/>(ties: ALPHA, BETA, GAMMA), then apply markup<br/>(5%, or 12% if a segment is budget)"]
  DEDUP --> FIRSTLIVE["First page from the result<br/>sorted by price, then id"]
  DEDUP --> STORE[("Postgres result store<br/>winners only, TTL 5 min, partial 30 s")]

  LIVE -.->|"provider failed or timed out:<br/>left out, status FAILED / TIMED_OUT"| MEM
  LIVE -.->|"all providers failed"| STALE{"Expired set within<br/>10 min stale window?"}
  STALE -->|"yes"| SERVE["Serve stale, page.stale = true, no cursors"]
  STALE -->|"no"| E503["503 ALL_PROVIDERS_UNAVAILABLE"]

  FIRST --> RESP["200: offers, page cursors, provider statuses"]
  FIRSTLIVE --> RESP
  PAGE --> RESP
  SERVE --> RESP
```

Reading the diagram:

- **Cache hit:** controller, lookup, page from Postgres. No provider is called, and changing a filter takes this path.
- **Miss:** the three providers are called at the same time under one deadline. Each response is parsed as a stream and each offer is validated as it is read and kept in memory. When the providers have finished, a hash map keeps the cheapest offer per itinerary, the markup is applied, the first page is answered from that result, and the winners are saved to Postgres for the next requests.
- **Failure:** a failed provider is left out and reported in the response. If all fail, a stale set is served when one exists, otherwise the API answers 503.
- **Next and previous pages:** a signed cursor points to a stored set and reads it directly. It never starts an aggregation.

Main decisions:

- **Hexagonal architecture in a modular monolith.** The backend has two package trees. `com.ota.domain` holds the business rules and the ports (`FlightProvider`, `FlightSearcher`, `ResultStore`). `com.ota.infrastructure` holds the adapters (HTTP clients and parsers, Postgres, REST controllers). Domain code cannot import Spring, JDBC or parsers, and an ArchUnit test fails the build if it does. The framework choice is confined to infrastructure and the composition root ([ADR 0001](docs/adr/0001-backend-framework.md)).
- **Domain rules are pure and ordered.** Per offer: validate (six rules), then reduce to the cheapest per itinerary identity, then apply the markup. Rules are small named classes, testable without HTTP or a database ([ADR 0006](docs/adr/0006-itinerary-identity-and-pricing.md), [0007](docs/adr/0007-itinerary-validation.md)).
- **Real-time aggregation, with the cache as a decorator.** `CachedFlightSearch` implements the same `FlightSearcher` port as the live search and wraps it. On a miss, the three providers are called concurrently on virtual threads under one shared deadline ([ADR 0004](docs/adr/0004-concurrency-model.md)).
- **Resilience by partial results.** A provider that fails or times out is left out and reported as `FAILED` or `TIMED_OUT` next to the offers of the others. Only when all three fail does the API answer 503 ([ADR 0008](docs/adr/0008-provider-resilience-policy.md)).
- **One result store: Postgres.** The stored result set is both the persistence and the cache, keyed by date, origin and destination, with a TTL ([ADR 0009](docs/adr/0009-result-store.md)). Filters and pages are applied over the stored set, so changing a filter never calls a provider ([ADR 0012](docs/adr/0012-search-filters.md)).
- **Keyset pagination** with signed opaque cursors ([ADR 0011](docs/adr/0011-keyset-pagination.md)).
- **Deduplicate in memory, store the winners.** A hash map keeps the cheapest offer per itinerary, bounded by `search.max-in-memory-offers`, and only the winners go to Postgres ([ADR 0015](docs/adr/0015-deduplicate-in-memory.md), which supersedes the staging design of [ADR 0014](docs/adr/0014-large-volume-miss-path.md)).
- **Stampede and stale policy.** Concurrent identical misses run one aggregation, and an expired set is served only if every provider fails ([ADR 0013](docs/adr/0013-stampede-and-stale-policy.md)).

### 1.2 AI tools and how they were used

The project was built with **Kiro**, using a **spec-driven development (SDD)** approach. Each piece of work is a spec in `.kiro/specs/NNN_name/` (requirements, design, tasks), implemented and checked task by task, so a decision is written down before the code exists. Specs 000 to 016 follow the plan in [ROADMAP.md](ROADMAP.md).

- **Steering.** The files in `.kiro/steering/` (architecture, engineering, git, spec naming) are a subset of a personal AI framework I built. They carry my architecture and engineering principles into every session: hexagonal boundaries, ports and decorators, small reviewable increments, and commit rules.
- **Plan agent.** Used to plan the roadmap and to steer the development: decompose the assignment into specs, order them, and revise the roadmap when the evidence changed. The change log in `ROADMAP.md` records each revision (for example merging the persistence and cache specs into one result store).
- **Spec agent.** Used to run each spec: write requirements and design, then drive the tasks.
- **Developer agent.** My own agent (`.kiro/agents/developer.json`, role in `.kiro/roles/developer.md`) used to implement tasks. It reads before editing, follows the steering, and verifies by running builds and tests.

The per-spec record of prompts, agents used, what the AI got wrong, how it was corrected and how the output was verified is in [docs/AI_WORKFLOW.md](docs/AI_WORKFLOW.md). It was written as each spec closed, not reconstructed at the end.

### 1.3 Main business assumptions

| Area | Assumption |
|---|---|
| Currency | All prices are euros. There is no conversion, and offers are compared by amount only. |
| Time | All times are UTC. Layovers and identity use instants, not local airport times. |
| Identity | Two offers are the same itinerary if every segment has the same carrier code, flight number, origin, destination and departure instant, in order. Arrival, carrier name, price and provider are ignored. Matching is exact, with no tolerance. |
| Cheapest | The lowest base price wins. Ties go to ALPHA, then BETA, then GAMMA, so the result does not depend on which call finished first. |
| Markup | 5% by default (`pricing.markup-percent`), or 12% (`pricing.budget-markup-percent`) when any segment is flown by a budget carrier. It is applied once to the winner, `BigDecimal`, rounded half up to two decimals. A flat fuel surcharge is added after the markup (see [Pricing rules](#pricing-rules)). The API shows only the final price. |
| Validation | An offer is rejected if a segment arrives before it departs, a segment has the same origin and destination, the route is broken, segments overlap, or a layover is under 30 minutes or over 12 hours. A connection is valid only at the same IATA airport. Validation runs before the cheapest selection, so an invalid cheap offer cannot hide a valid one. |
| Providers | A partial answer is better than no answer. Total failure is a 503, not an empty 200. |
| Freshness | A cached result may be up to 5 minutes old (30 seconds if a provider failed). Markup (both percentages), carrier types, surcharge and validation settings are baked into stored sets, so a changed blocklist reaches users only when the old sets expire. |
| Search | Origin, destination and date are mandatory. Results are ordered by final price, then itinerary id. `maxPrice` is inclusive and on the final price. A carrier filter matches an offer if any of its segments is flown by that carrier. The page size is a server setting (25). |
| Mocks | Deterministic by seed. A shared itinerary has identical segment data in every provider and differs only by price. They also emit deliberately invalid itineraries. |
| Mocks are simple on purpose | Each mock generates its catalogue in memory at startup and has no database. It only filters by origin, destination and date. It does not filter by price or carrier and it has no pagination: it returns every match in one response. This keeps the mocks easy to write and to trust, and puts the complexity the assignment asks us to solve (large responses, filtering, keyset pagination, memory bounds) in the backend, where it is tested. Real providers may offer more, but the backend does not rely on it. |

#### Pricing rules

The final price of an itinerary is:

`final price = round_HALF_UP(base price × (1 + markup / 100)) + surcharge`

- **Budget carrier markup.** The standard markup is 5%. If any segment of the itinerary is flown by a budget carrier, the budget markup of 12% is used instead, once, on the whole base price. The two are never added, so a mixed itinerary (for example `IB` then `VY`) costs 12%, not 17%. Example: base 100.00 gives 105.00 with `IB` and 112.00 with `FR`, and `FR` from a blocked origin gives 112.00 + 45.00 = 157.00.
- **Two markup settings.** `pricing.markup-percent` (env `PRICING_MARKUP_PERCENT`, default 5) and `pricing.budget-markup-percent` (env `PRICING_BUDGET_MARKUP_PERCENT`, default 12). Each must be between 0 and 100, and a bad value stops the backend at startup with the setting name and the value. Both are read at startup, so a change needs a restart. `docker-compose.yml` passes the budget setting through with the default 12.
- **Carrier file.** The type of each carrier comes from `reference/carriers.csv` (header `code,name,type`, type `BUDGET` or `FULL_SERVICE`, the 8 mock carriers). `FR`, `U2` and `VY` are budget, and `IB`, `BA`, `LH`, `AF` and `KL` are full service. The file is loaded and validated at startup, and a malformed row stops the backend with the file, line and value. The provider payloads carry no carrier type, so the mocks and parsers do not change.
- **Unknown carrier.** A carrier that is not in the file counts as not budget, the search still works, and one warning per carrier code is logged so the file can be extended.
- **Fuel surcharge.** A flat fee, 45.00 euros by default. It is charged once per itinerary, only when the origin of the first segment is in a blocked country. A blocked connection or destination does not trigger it, and the fee is not marked up. With no blocked country the price is the same as before. Example: base 224.67 gives 235.90 with no surcharge and 280.90 with it.
- **Two settings.** `pricing.fuel-surcharge.blocked-countries` is a list of ISO country codes (env `PRICING_FUEL_SURCHARGE_BLOCKED_COUNTRIES`), and `pricing.fuel-surcharge.amount` is the fee (env `PRICING_FUEL_SURCHARGE_AMOUNT`, default `45.00`). A bad value stops the backend at startup. Both are read at startup, so a change needs a restart.
- **Defaults differ on purpose.** The backend's own default blocklist is empty, so no surcharge is charged unless it is set. `docker-compose.yml` defaults it to `ES`, so in the demo stack itineraries from MAD and BCN carry the 45.00 surcharge.
- **Reference file.** The country of each airport comes from `reference/airports.csv` (header `iata,country`, the 12 mock airports), loaded and validated at startup. The provider payloads carry no country, so the mocks and parsers do not change.
- **Unknown airport.** If the origin is not in the file, no surcharge is charged, the search still works, and one warning per airport code is logged so the file can be extended.
- **API.** `price` is the final price and already includes the surcharge. The surcharge is not a separate field. `maxPrice`, ordering and pagination use the final price.
- **Demo.** Start the stack with `PRICING_FUEL_SURCHARGE_BLOCKED_COUNTRIES=PT docker compose up`, then search `LIS` to `FCO`. The prices are 45.00 higher than with the variable set to an empty value, and a search from `FCO` to `LIS` is unchanged.
- **Budget demo.** With the compose stack (mock seed 42, window 2026-12-14 to 2026-12-16), search `LIS` to `FCO` on 2026-12-14, 12-15 or 12-16. Pick an itinerary flown by `FR`, `U2` or `VY` (12%) and one flown by `IB`, `AF`, `LH`, `BA` or `KL` (5%), and compare `price` with the base price of the same itinerary id in the mock response. Remember the 45.00 surcharge for a blocked origin country (`ES` by default).
- **Staleness trade-off.** Stored result sets keep the prices they were built with until their TTL (5 minutes, 30 seconds for partial sets), so a new blocklist, a new markup percentage or a changed carrier file is seen in full only after the old sets expire. A change needs a restart. This is accepted because a hot reload would not show new prices sooner. See [ADR 0016](docs/adr/0016-fuel-surcharge-and-country-blocklist.md) and [ADR 0017](docs/adr/0017-budget-carrier-markup.md).

### 1.4 Testing strategy

The strategy is a test pyramid. Most tests are fast and sit on the domain rules, fewer tests cover the adapters against real technology, and a small number cover the whole system. Each spec added its own tests as part of its definition of done. There are about 650 test methods across the three modules, counted statically. Many are parameterised and run once per input.

| Level | What it covers | How it runs |
|---|---|---|
| **Unit** (backend `domain/`) | The business rules with no Spring, HTTP or database: itinerary identity, cheapest selection, markup rounding, the six validation rules and their boundaries, single flight, cursors, filters. The ports are replaced by small in-memory fakes. | Plain JUnit 5, in milliseconds |
| **Property-style** | The rules over many generated inputs, for example "the Postgres filter equals the in-memory filter" over 100 seeded random sets, or "every catalogue uses all airports for any seed". They are parameterised JUnit tests over fixed random seeds, so a failure is reproducible. No property-testing library is used. | Same as unit |
| **Architecture** | ArchUnit rules: `domain` cannot depend on `infrastructure`, Spring, JDBC or the parsers. A violation fails the build. | JUnit |
| **Adapter integration** | The Postgres store against a real Postgres 17 in Testcontainers: migrations, keyset paging in both directions, filters, counts, saving a set, cleanup, and the `EXPLAIN` plans (the intended index and no sort over the set). The provider clients and the JSON, XML and CSV parsers against a real HTTP server. | Needs Docker for Postgres |
| **API and wiring** | The controllers and the Spring context: validation errors, status codes, JSON shape, cursors, the 410 and 503 cases, and that the beans are wired as configured. | Spring MVC test slices |
| **System integration** | `ResilienceScenariosTest` starts the real mock jars as child processes (healthy, always failing, slow) and a real backend, and checks partial results, `TIMED_OUT` and `FAILED` statuses, the 503 and the time bound. | Needs the mock jar built, otherwise skipped with a reason |
| **Mock** (own module) | The catalogue generator (determinism, coverage of invalid itineraries, volume bounds), the three format writers (round trips), the fault injector and the endpoints. | JUnit, `mock/` |
| **Frontend** | The search form, results table, pager, page-level states, request building and the response guard, with a stubbed `fetch`. | Vitest and Testing Library |
| **Slow and benchmark** | A mock at 1,000,000 itineraries per day answering only the searched route and date (`mock/`, `-Pslow`), and the k6 benchmark harness (`perf/run.sh`, its miss-phase table needs the removed staging log line). They are excluded from the default run. | On demand |

What is not covered: no automated end-to-end test boots the whole `docker compose` stack and drives it from a browser. `scripts/compose-smoke.sh` only checks the rendered Compose settings, and the browser was checked by hand. The two commands to run everything are in the [README](README.md).

## 2. Data structure modelling and pagination up to 1,000,000 rows

### 2.1 Data structures

**In the domain** (`com.ota.domain`):

- `ProviderOffer` with `FlightSegment` list and `Money`. The common model that the three parsers produce.
- `ItineraryKey`, one `SegmentKey` per segment. The deduplication identity. It has a readable text form used as `itineraryId`, with `%`, `|` and `>` percent-encoded so different keys never give the same text.
- **The deduplication map.** `CheapestOffers` keeps a `LinkedHashMap<ItineraryKey, ProviderOffer>` and merges every valid offer into it: for each key it keeps the cheaper offer, and on equal prices the provider first in `ALPHA`, `BETA`, `GAMMA` order wins, so the result does not depend on which provider answered first. The linked variant keeps the order in which each itinerary first appeared. It is O(n) with one hash lookup per offer. Its memory grows with the number of distinct itineraries of one search, so the offers held for a search are capped by `search.max-in-memory-offers` (500,000). Only the winners are saved to Postgres. Why a hash map and not a Postgres staging table is explained in [section 3.3](#33-why-deduplication-is-a-hash-map-and-not-a-postgres-staging-table).
- `PricedItinerary`: the winning offer, base price, markup percent and final price. The base price stays in the domain and is never exposed.
- `Money` is a `BigDecimal` of scale 2. An amount with more decimals is rejected, never rounded.

**In Postgres** (migrations under `backend/src/main/resources/db/migration`):

| Table | Holds | Key and indexes |
|---|---|---|
| `result_set` | One row per search: key (date, origin, destination), status `building`/`ready`, partial flag, offer count, `created_at`, `expires_at`, and the status and elapsed time of each provider as a small `jsonb` array | Lookup index on the key, expiry index |
| `offer` | One row per deduplicated itinerary, with final price, base price, markup, `surcharge` (flat fuel fee, `0.00` when none, added by migration V2), winning provider, segments | Primary key (`result_set_id`, `id`), keyset index (`result_set_id`, `final_price`, `id`) |
| `offer_carrier` | One row per distinct carrier of an offer, with the final price denormalised | Primary key (`result_set_id`, `offer_id`, `carrier_code`), keyset index (`result_set_id`, `carrier_code`, `final_price`, `offer_id`) |

The `id` column uses `collate "C"`, so SQL order equals the Java string order and a page boundary is the same in memory and in the database.

Choices behind this shape:

- **A set is invisible until complete.** `save` inserts the set as `building`, writes the offers and their carrier rows in chunks, and then flips it to `ready` together with the provider statuses. A failed save deletes the set. Deduplication and the markup happen before the save, in the domain, so the store only receives the winners. `offer` and `offer_carrier` have foreign keys with `on delete cascade`, so deleting a set removes its rows.
- **Max price and carrier are not part of the key.** One stored set serves every filter combination, so changing a filter costs an index range scan and no provider call.
- **The carrier index carries the final price**, so a carrier-filtered page is an ordered index-only scan with no sort over the set. The cost is extra write work at save time (the largest index to maintain).
- **Chunked inserts** of 1,000 rows, with `reWriteBatchedInserts`.

### 2.2 Redis versus Postgres

Both were assessed against six access patterns: key lookup with expiry, filter by max price and carrier, sort by price then id, keyset pagination, bulk write of up to 1M offers that becomes visible all at once, and expiry of a whole set ([ADR 0009](docs/adr/0009-result-store.md)).

| | Redis (with the Query Engine) | Postgres |
|---|---|---|
| Read speed | In memory, fastest | Disk plus buffer cache. Measured first page at 1M offers: 0.1 to 1.5 ms in the database |
| Volume | Data and indexes must fit in RAM, multiplied by every cached set of up to 1M offers | Bounded by disk. The hot part stays in cache |
| Expiry | Native key TTL, but a set of many keys must expire as a unit | A column plus a cleanup job. Deleting a 1M set took 3.0 to 3.4 s |
| Filter + sort + keyset | Possible through the Query Engine and a composite sort key, with more design and its own query language | One ordered B-tree range scan |
| All-or-nothing visibility | Built by hand | A transaction flips `building` to `ready` |
| Operations | A second technology to learn | Plain SQL and versioned migrations |

**Why Postgres:** the access patterns are exactly what a B-tree index does, the volume is limited by disk and not RAM, a set is made visible atomically, and one technology is simpler to run and review. The RAM argument against Redis is an estimate and was not measured. The decision stands without it. Redis would be added as a read-through decorator in front of Postgres (same port) if measurements showed the first page or key lookup missing a target, which they did not.

### 2.3 Keyset versus offset

The pagination is keyset, in the fixed order final price then itinerary id ([ADR 0011](docs/adr/0011-keyset-pagination.md)).

- **Offset reads and discards `k` rows**, so the cost of a page grows with depth. On a 1M set the last pages are the slowest. Offset also needs a count for "page x of y", which scans the whole set (or the filtered set once filters exist).
- **Keyset starts from a key.** A cursor holds the last (price, id) of the page, and the next page is `where (final_price, id) > (?, ?) order by ... limit n + 1`. It is a range scan on `offer_keyset_idx`, so the cost is the same at any depth. The extra row tells whether a next page exists, so paging itself needs no count.
- **The total is counted once, on the first page.** The dashboard shows the number of results and "Page x of y". An unfiltered set answers from the stored offer count at no cost. A filtered set runs one count query on the first page only (an index-only scan, `count(*)` for one carrier and `count(distinct)` for several), and the front end keeps the number and counts pages as the user moves with Next and Previous, which is exact because cursors move one page at a time. Pages reached with a cursor carry no total. A count that fails leaves the total out, and the page is still served. Measured on a generated set of 1M offers and 2.9M carrier rows: 30 ms for one carrier with a price bound, and 470 to 550 ms for several carriers with about 1M matches (the sort for `distinct`). Not measured through HTTP or on a real data shape.
- **Ties are safe** because the id is unique and part of the position.
- The reason is not that rows change while paging. A stored set is immutable. The reasons are depth cost and no count.
- **Cursors are signed** (HMAC-SHA256), tamper-evident and not secret. They carry the set id, direction, position, search key and filters, so a cursor used with other filters is rejected with 400 and nothing is read.
- **An expired cursor answers 410** `RESULT_SET_EXPIRED`. The backend never restarts a search silently, because a new search could return different offers and shift pages under the user.

Measured earlier on a stored set of 1,000,000 offers and about 1.9M carrier rows ([plans-1m.md](docs/performance/plans-1m.md), taken on the previous schema, with the same page indexes and not repeated since): the plans use the intended index with no sort over the set and no sequential scan on `offer`. Database execution time was 0.1 to 1.5 ms for first page, keyset, max price and carrier shapes, and 5.2 ms in the worst case observed (rare carrier, tight price bound). The targets were 200 ms for a first page and 300 ms for a filtered page.

### 2.4 Handling 1,000,000 rows

- **What a search really receives.** A mock holds up to 1,000,000 itineraries per day but returns only the searched route and date. With 12 airports that is tens of thousands of offers per provider, and a search of that size is what the stack produces.
- **Memory is bounded by a limit, not by streaming.** Each response is parsed as a stream and every valid offer is kept in memory until the providers finish, where a hash map keeps the cheapest per itinerary. `search.max-in-memory-offers` (default 500,000 across the providers of one search) caps this. A provider that would pass the cap is reported `FAILED` and left out. A search whose answers hold millions of offers is therefore not supported by this design ([ADR 0015](docs/adr/0015-deduplicate-in-memory.md)).
- **Reads do not depend on the size of the set.** A page is an index range scan and costs the same at any depth. Measured at 1M stored offers: 0.1 to 1.5 ms in the database ([plans-1m.md](docs/performance/plans-1m.md)).
- **What was measured and no longer applies.** The 3 x 1,000,000 offer miss (42 s, 225 MiB peak heap) and the cleanup of a 1M set (3.0 to 3.4 s) were measured on the staging design of [ADR 0014](docs/adr/0014-large-volume-miss-path.md), which was replaced. The reports are kept in `docs/performance/` as history, and their slow tests were removed.
- **Not re-measured on this design:** the miss time at route-sized responses, and the delete of a very large set, which is a cascade again.

## 3. System limitations and trade-offs

### 3.1 Decisions with architectural impact

| Decision | Chosen | Trade-off accepted | Revisit when |
|---|---|---|---|
| Live aggregation with a cache, or a worker that persists flights | Live aggregation with a cache (below) | The first search of a key pays the provider latency | Provider load, rate limits or latency make live calls unacceptable, or the searched keys are a small known set |
| Postgres or Redis for the store | Postgres | Reads come from disk and buffer cache, not RAM | First page or lookup misses a target after tuning |
| Keyset or offset | Keyset | No jump to page N. The total is one count on the first page, which costs up to about half a second for a filtered 1M set | Users need to jump to a page, or the count becomes too slow |
| Cache as a separate layer | None. The stored set is the cache | A hit costs a database read | Postgres becomes the read bottleneck |
| Concurrency model | Virtual threads, no structured concurrency | Concurrency is unbounded (3 provider calls per concurrent search) | Provider rate limits appear |
| Retry and circuit breaker | Neither ([ADR 0008](docs/adr/0008-provider-resilience-policy.md)) | A transient error loses that provider for that search. A known-down provider is still called and waited for | Real providers show transient failures, or slow providers saturate threads |
| Single flight | In process, per backend instance | With N instances a provider gets N calls per key | Rate limits or cost make N calls a problem (move to a database lock) |
| Stale policy | Serve an expired set only if every provider failed, within 10 minutes, with no cursors | A partial failure returns the partial live result even if a fuller stale set exists | Clients need stale-while-revalidate |
| Deduplication | In memory with a hash map, only the winners go to Postgres (section 3.3) | A search whose answers pass `search.max-in-memory-offers` (500,000) fails that provider. 3 x 1M offers in one search is not supported | Providers return unbounded answers, or a route can hold millions of offers |
| Parsing | Streaming, one invalid offer fails that provider's payload | One malformed offer hides all valid offers of that provider | Providers send partially bad payloads in practice |

### 3.2 Live aggregation with cache versus a worker

We assessed two architectures:

- **A. Live (chosen).** The mocks are treated as real, live providers. A search queries them on demand, the result is stored with a TTL, and repeated searches are served from the store.
- **B. Worker.** A background worker pulls flights from the providers, deduplicates and persists them, and the API only reads the database.

Why A:

- **The provider contract is per query.** A provider answers for an origin, destination and date. B must crawl the whole inventory (up to 1M itineraries per day per provider, across several days) to answer any search, including routes nobody searches.
- **Freshness.** Prices are live. With B, every price is as old as the last crawl, and a refresh window has to be chosen and paid for. With A, staleness is explicit and bounded by a short TTL.
- **Failure isolation is similar.** B hides provider failures from users, but A already returns partial results and can serve a stale set when all providers fail.
- **Less to run.** A needs no scheduler, no crawl state and no second deployable. B needs all three plus a story for partial crawls.
- **The assignment asks for it.** It asks for an ingestion layer that queries all three providers simultaneously, resilience to a provider dropping out, and cache optimisation.

What A costs: the first search of a key pays the provider latency (100 to 5000 ms in the mocks, and tens of seconds at 3 x 1M), and a burst of distinct routes means a burst of provider calls. This was not compared by measurement against a built worker. B would win when searches concentrate on a known set of routes, when provider calls are rate limited or paid per call, or when first-search latency matters more than freshness. A worker could then fill the same result store through the same port.

### 3.3 Why deduplication is a hash map and not a Postgres staging table

This is the decision with the largest effect on how the backend is built ([ADR 0015](docs/adr/0015-deduplicate-in-memory.md)).

**What we do.** Each provider response is parsed as a stream. Every offer is validated as it is read and kept in an in-memory intake, capped by `search.max-in-memory-offers` (default 500,000 across the three providers of one search). When the providers have finished, `CheapestOffers` keeps the cheapest offer per itinerary in a `LinkedHashMap` keyed by `ItineraryKey`, the markup is applied, the first page is answered from that result, and only the winners are saved to Postgres.

**What we tried first.** We built a streaming design ([ADR 0014](docs/adr/0014-large-volume-miss-path.md)): every validated, priced offer was written in chunks to an unindexed staging table, and one SQL statement (`distinct on`) kept the cheapest per itinerary. Heap use stayed flat, and a 3 x 1,000,000 offer miss completed in 42 s inside a 512 MB heap. It was removed because it cost more than the problem needed:

| | Hash map, in memory (chosen) | Postgres staging (removed) |
|---|---|---|
| Memory | Grows with the size of the answers, capped by `search.max-in-memory-offers` | Flat |
| Writes | Each winner once | Each offer twice (staging, then `offer`) |
| Dedup and tie-break | Java, `LinkedHashMap.merge`, unit tested | One SQL statement, same result |
| Code | Simplest. No writer port, staging table, chunk setting or delete trigger | More code and failure rules for timed-out providers |
| Integrity | Foreign keys with `on delete cascade` enforced by the database | No row foreign keys, a trigger instead, to make bulk inserts cheaper |
| Supported size | Tens of thousands of offers per search, the size the stack produces | Millions of offers per search |
| First page of a miss | From the aggregated result, with no read back from the store | Read back from the store after the dedup transaction |

**Why the simple design is enough here.** A mock only returns the itineraries of the searched origin, destination and date, so one search receives tens of thousands of offers per provider, not the whole catalogue. The 3 x 1M case came from a test that generated a stored set, not from a route in the compose stack.

**What it costs.** Memory grows with the answers of one search, and concurrent cold searches add up. A provider that would pass the limit is reported `FAILED` and left out, so the search degrades to the other providers. Searching a route with millions of offers is not supported. The staging design's measurements and its 1M tests were removed with it.

**Why the limit exists at all.** The mocks return a whole route and date in one response, with no pagination and no price or carrier filtering, so the backend cannot ask for less. If the providers were more sophisticated and offered pagination or filtering, the backend would never hold more than it needs, and the hash map would be safe at any size. With providers that return unbounded answers, staging in Postgres (or a hybrid that switches above a threshold) would be the safer design, and ADR 0015 says when to go back to it.

### 3.4 Limitations

- **Single instance measured.** The performance work measured one backend, one Postgres and one laptop (Apple M1 Pro, Docker with 10 CPUs and 7.7 GiB). Scaling out behind a load balancer is designed for (no per-instance state that a request depends on, signed self-contained cursors) but was not run or measured.
- **Little evidence at large sizes.** The mocks return only the searched route and date, so the benchmark harness stores small sets: 1,295 offers at the 100k profile and 12,468 at 1m. On the in-memory design (reports `report-100k-2026-12-14.md` and `report-1m-2026-12-14.md` in `docs/performance/`) the cold search took 4.3 s and 5.4 s, a first page p95 was 2.0 ms and 2.1 ms, a filtered keyset page p95 2.2 ms, and the backend peaked at 381 and 443 MiB of container memory in a 512 MB heap with no `OutOfMemoryError`. These match the staging design on the same small sets, as expected, because the wait is the mock latency. At 1M stored offers only the database part of the page queries was measured, on the earlier design, with the same read path. The harness cache hit rate is now measured from the `Search answered source=` log line (100% store at the 100k profile, with 21 answers from live aggregation). No capacity claim is made beyond that.
- **The first visit to a search can be slow.** We assumed the mocks do not paginate (section 1.3), so the backend has to read each provider's whole answer for the searched route and date, however many offers it holds, before it can show the first 25. The first page needs every provider, because the cheapest price of an itinerary may come from the slowest one. The wait is the slowest provider (100 to 5000 ms in the mocks) plus parsing and storing the full response, and it grows with the response size. Later searches of the same route, filter changes and paging come from the stored set and are fast. A provider that paged its results could not remove this wait either, since deduplication across providers needs the offers together, but it would bound the work per call.
- **Memory grows with the answers of one search.** All valid offers of a search are held in memory until the providers finish, capped by `search.max-in-memory-offers` (500,000). A provider that passes the cap is reported `FAILED`, and a search with millions of offers per route is not supported (section 3.3). Concurrent cold searches of different routes add up.
- **Business rules are global.** One 5% markup, one pair of layover thresholds (30 minutes and 12 hours), no per-airline connection times, no currency conversion, no per-route pricing. Changing any of them needs a restart, and stored sets keep the old values until they expire.
- **Mocks are simplistic.** Only latency and HTTP 500 are simulated. No malformed payloads, dropped connections, HTTP 429 or slow bodies. Failures in the integration tests use 0 or 100%, not intermittent rates.
- **No jump to page N, one fixed sort order, and the total costs a count.** A carrier filter takes at most 10 carriers and matches on any segment, so "only these airlines" cannot be asked.
- **Stale pages have no cursors.** While providers are down a user sees the first page only.
- **Rejected offers are visible only in a debug log line.** The API does not tell a rejected itinerary from one that does not exist.
- **No metrics or tracing.** Failures are logged with provider, outcome, elapsed time and cause, but there are no dashboards or alerts.
- **Security.** No authentication. The cursor signing secret has a development default that must be replaced in production, and the database credentials in `docker-compose.yml` are for local use.
- **Frontend is minimal.** One page with filters and next and previous controls. It is checked by component tests and a manual browser smoke check, not an automated end-to-end suite.
