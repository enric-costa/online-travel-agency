# Roadmap: OTA Flight Aggregation & Cache Optimisation System

**Status:** Approved by the author, who reserves the right to change it during development. Changes to scope or order must be recorded in the [Change log](#change-log) at the bottom (date, change, reason).

**Source of truth:** `docs/ASSIGNMENT.md`. Spec naming follows `.kiro/steering/spec_convention.md`: `NNN_short_name`, three digits, zero-padded, starting at `000`, created in `.kiro/specs/NNN_short_name/`.

**Evaluation emphasis (from the interviewers):** technical decision-making and the approach to leveraging AI tools. The frontend is not the focus, so a minimal frontend that shows how the system works is enough. The backend is Java.

## Fixed decisions

- Java 25 + Maven backend. React + TypeScript minimal frontend.
- Modular monolith with Hexagonal / Clean Architecture. Domain and infrastructure are separated, ports are Java interfaces, and wiring happens at the composition root. Caching is added by decorators over ports (see `.kiro/steering/architecture.md`).
- `docker compose up --build` boots the whole stack.
- Request-driven, real-time aggregation. On a cache miss all three providers are queried concurrently. There is no scheduled ingestion or polling.
- Mock GDS: ONE service image deployed as THREE containers. Each container is configured by environment variables for the output format (Alpha = JSON, Beta = nested XML, Gamma = CSV-like), the minimum latency, the maximum latency, the percentage of HTTP 500 errors, and a seed. The mocks accept the filters origin, destination and date. A single date can have up to 1M results, narrowed by origin and destination. Latency and failure knobs default to off until spec 009.
- Persistence and cache are one concern: a **result store with a TTL**. A cache-miss search aggregates live and stores the search-scoped result set (offers after deduplication, validation and markup, with provider provenance and the provider statuses) under the key date + origin + destination. Max price and carrier are not part of the key: they are applied over the stored set before keyset pagination. The stored set is the cache; it only avoids provider calls and never replaces aggregation logic.
- The result store is Postgres (single store), chosen over Redis with the Redis Query Engine (reasons in spec 012, which records them in an ADR), with an `expires_at` column and a cleanup job for the TTL: 5 minutes for complete sets and 30 seconds for partial sets, both configurable.
- No microservices, brokers or distributed processing without demonstrated need. No speculative abstractions.
- Assumptions to validate: (1) for large datasets a mock returns one full response that the backend streams and bounds (spec 016); (2) the stored result set is the only copy of a search result and is only an optimisation over the providers (recorded in the 012 ADR).

## Delivery conventions applying to every spec

- Each spec is small, independently testable and demonstrable, and leaves the app working (`docker compose up --build` still boots).
- Tests: unit tests for domain rules, integration tests at adapter and API boundaries, with the test pyramid matching the risk. The spec's tests are run and the results reported.
- Documentation, always:
  - add or extend a `SOLUTION.md` section for the spec (the actual implementation, not the proposal);
  - add an entry to the running AI-usage log, `docs/AI_WORKFLOW.md`, as part of the spec's tasks and its definition of done. The entry records the prompts used, the agents and steering involved, what the AI got wrong and how it was corrected, and how the output was verified. Entries are written when the spec is done, not reconstructed at the end;
  - write an ADR in `docs/adr/` for any material decision, listing the alternatives considered;
  - add the spec's assumptions and trade-offs to the Assumptions and trade-offs section of `SOLUTION.md`.
- Domain rules (normalisation, identity, dedup, cheapest selection, markup, validation) live in the domain layer with no framework dependencies, and are reusable independently of what triggers them.
- Git: work directly on `main`, with no branches unless the author asks. Commit messages use the format `NNN whatever commit message`, where `NNN` is the spec number (see `.kiro/steering/git.md`).
- Non-goals common to all specs: no scheduled ingestion, no technology chosen before its decision spec, no unrelated refactors.

## Stage overview

- **Stage 1 (specs 000 to 006): working end-to-end product.** Milestone M1: a user searches and sees aggregated results from all three mocks.
- **Stage 2 (specs 007 to 014): all business requirements.** Milestone M2: dedup, cheapest offer, markup, validation, resilience, the cached result store, keyset pagination, filters and the minimal UI.
- **Stage 3 (specs 015 and 016): scalability and optimisation.** Milestone M3: cache stampede and stale policy, large-volume handling, database tuning and performance validation. The final `SOLUTION.md` and README were written outside the spec flow (see the change log).
- **Stage 4 (specs 017 and 018): revenue management pricing rules.** Added after M3 by a requirements change from the revenue management team: a fuel surcharge for blocked origin countries and a higher markup for budget carriers. Both extend the pricing of spec 007 and keep the API shape.

```mermaid
flowchart LR
  subgraph S1[Stage 1: end-to-end]
    A000[000] --> A001[001] --> A002[002] --> A003[003] --> A004[004] --> A005[005] --> A006[006 M1]
  end
  subgraph S2[Stage 2: business rules]
    B007[007] --> B008[008]
    B009[009] --> B010[010] --> B011[011] --> B012[012] --> B013[013] --> B014[014 M2]
  end
  subgraph S3[Stage 3: scalability]
    C015[015] --> C016[016 M3]
  end
  A006 --> B007
  B014 --> C015
```

## Iteration index

| ID | Name | Outcome |
|---|---|---|
| 000 | `000_project_foundation` | The vision and AI workflow are documented and the full stack boots with `docker compose up --build`. |
| 001 | `001_mock_provider_service` | Three mock GDS containers return the same deterministic flights in JSON, nested XML and CSV-like formats. |
| 002 | `002_provider_adapters` | The backend fetches and parses each provider into one common internal model. |
| 003 | `003_concurrent_aggregation` | One use case queries all three providers concurrently and returns the combined offers. |
| 004 | `004_basic_search_api` | An HTTP endpoint exposes the aggregated search. |
| 005 | `005_configurable_mock_volume` | Developers choose how many itineraries each mock generates per day, from 1 to 1,000,000. |
| 006 | `006_minimal_search_page` | Milestone M1: a user searches from the browser and sees real aggregated results. |
| 007 | `007_cheapest_itinerary_with_markup` | Each itinerary appears once, at the cheapest provider price plus the OTA markup. |
| 008 | `008_itinerary_validation` | Dead legs and invalid connections never reach the user. |
| 009 | `009_mock_latency_and_failures` | The mocks have configurable, reproducible latency and 500 errors. |
| 010 | `010_provider_resilience_gaps` | The resilience built in 003 and 004 is proven against the unreliable mocks, the retry and circuit breaker policy is decided, and "every provider failed" is reported clearly. |
| 011 | `011_route_column` | Each result shows its full route, such as `LIS → AMS → FCO`. |
| 012 | `012_cached_search_results` | Repeated searches are served from a Postgres result set without calling the providers, until the TTL expires. The ADR records why Postgres was chosen over Redis. |
| 013 | `013_keyset_pagination` | Users page through large result sets quickly and predictably. |
| 014 | `014_search_filters_and_ui` | Milestone M2: users filter by max price and carrier before pagination, and the minimal UI exposes filters and paging. |
| 015 | `015_cache_stampede_and_stale_policy` | One aggregation per key under concurrent identical searches, and explicit stale-serving rules. |
| 016 | `016_performance_tuning_and_validation` | Up to 1M offers per mock are handled on the cache-miss path with bounded memory, indexes, bulk writes, pool and cleanup are tuned from measurements, and there is evidence at 100k to 1M volumes with an honest list of limits. |
| 017 | `017_dynamic_fuel_surcharge_blocklist` | An itinerary whose origin airport is in a blocked country costs a flat EUR 45 more. The blocked-country list is a configuration property. |
| 018 | `018_budget_carrier_markup` | An itinerary with at least one Budget Carrier segment is marked up 12% instead of 5%. |

## Detailed specifications

Each spec uses the same fields: Outcome, Scope, Non-goals, Acceptance criteria (Given/When/Then), Dependencies, Risks and open questions, Requirements covered, Tests and verification, Documentation updates. Requirement IDs (F1, N1, D1 and so on) are defined in the [traceability section](#requirement-traceability).

## Stage 1: Working end-to-end product

### 000_project_foundation

**Outcome:** The architectural vision and the AI-assisted way of working are written down, and the full stack boots with one command and reports healthy, so every later spec has a reference and a running base.

**Scope:**
- Write `PROPOSED_SOLUTION.md` from `docs/INITIAL_PROMPT.md` and the steering files (vision, delivery philosophy, high-level architecture, stage plan).
- The ADR folder, `docs/adr/`, with the ADR template (context, options, decision, consequences, rejected alternatives) and an ADR index.
- The running AI-usage log, `docs/AI_WORKFLOW.md`, with the entry format (prompts, agents and steering used, corrections, verification) and the first entry.
- Maven project (Java 25) with a health endpoint and a test setup.
- Backend package layout with `domain` and `infrastructure` separation (domain has no dependency on infrastructure or frameworks).
- React + TypeScript app (Vite) with a placeholder page that shows backend health.
- Multi-stage Dockerfiles and `docker-compose.yml` with backend and frontend, healthchecks and dependencies between them.
- A `SOLUTION.md` skeleton with all required section headings.
- A README with the run and test commands.

**Non-goals:** No business logic, no mock providers, no database or cache containers. No technology decisions for persistence or cache.

**Acceptance criteria:**
- Given the repo, when `PROPOSED_SOLUTION.md` is read, then it states the fixed decisions, the real-time strategy, the search-scoped result set model and the deferred technology decisions.
- Given `docs/adr/` and `docs/AI_WORKFLOW.md`, when a later spec finishes, then a template and an entry format already exist to record its decisions and AI usage.
- Given a clean checkout, when `docker compose up --build` runs, then backend and frontend start and both pass their healthchecks.
- Given the stack is up, when the page loads, then it shows that the backend is healthy.
- Given the project, when `mvn test` runs, then the build and the smoke tests pass.

**Dependencies:** None.

**Risks and open questions:** Java 25 base image availability (check the Maven/JDK image versions). A framework choice (for example Spring Boot) is made here and recorded in an ADR, keeping the framework out of the domain. The vision must not drift from `INITIAL_PROMPT.md`. Keep it short. This spec combines documentation and technical setup, so keep it as two reviewable parts if it grows.

**Requirements covered:** N3 (partly), N1 (vision and module structure), D1 (test setup), D2 (partly).

**Tests and verification:** Backend context and health test. Frontend build. Compose smoke check with curl on the health URLs. Manual review that the fixed decisions and the three stages are present in `PROPOSED_SOLUTION.md` and that markdown links resolve.

**Documentation updates:** Creates `PROPOSED_SOLUTION.md`, `docs/AI_WORKFLOW.md`, `docs/adr/0000-template.md`, the `SOLUTION.md` skeleton (with the architecture and module section) and the README. ADR for the backend framework choice.

### 001_mock_provider_service

**Outcome:** Three independent mock GDS providers return the same deterministic flights in their own legacy formats.

**Scope:**
- One mock service image (Java, or the simplest suitable runtime, recorded in an ADR) with an env-configured format: Alpha = JSON list, Beta = deeply nested XML, Gamma = comma-separated string stream.
- An endpoint that accepts origin, destination and departure date.
- A seeded deterministic generator that produces a small fixed catalogue (about 5 to 10 airports and a few hundred flights). It includes connections, different prices per provider and some overlapping itineraries, plus a few intentionally invalid ones for later validation specs.
- Three containers in `docker-compose.yml` (alpha, beta, gamma) from the same image, with distinct ports and config.

**Non-goals:** No latency or failure simulation (spec 009). No 1M dataset (spec 016). No backend integration.

**Acceptance criteria:**
- Given the three containers are up, when each is called with origin, destination and date, then each returns only the matching flights in its own format.
- Given the same seed and request, when called twice, then the response is identical.
- Given an unknown route, when called, then the response is an empty, valid payload in the provider's format.

**Dependencies:** 000.

**Risks and open questions:** The formats must be realistic enough to make parsing non-trivial. The shared flight data must overlap between providers so dedup can be demonstrated later.

**Requirements covered:** F1 (mock side), N3 (partly).

**Tests and verification:** Unit tests for generator determinism and each format writer. Integration tests per format against the HTTP endpoint. Compose smoke call to the three ports.

**Documentation updates:** `SOLUTION.md` mock providers section (formats, config variables). ADR for the mock runtime choice. AI_WORKFLOW entry.

### 002_provider_adapters

**Outcome:** The backend can fetch and parse each provider's response into one common internal representation.

**Scope:**
- Domain model for a provider flight offer (minimal: airline, flight numbers/segments, departure and arrival times, origin, destination, price, currency, provider id).
- A provider port (a domain interface expressed in domain terms).
- Three infrastructure adapters (HTTP clients and parsers for JSON, XML and CSV-like data).
- Base URLs from configuration, wired at the composition root.

**Non-goals:** No concurrency orchestration (003). No dedup, markup or validation. No resilience.

**Acceptance criteria:**
- Given a running Alpha mock, when its adapter is called with a search, then it returns offers in the common model. The same holds for Beta and Gamma.
- Given the same underlying flight, when each adapter parses its response, then the common models agree on the flight identity fields.
- Given a malformed provider payload, when parsing, then a clear parsing error is raised and nothing is skipped silently.

**Dependencies:** 001.

**Risks and open questions:** The common model is the first domain decision, so keep it minimal and extend it in 007 and 008. Check that domain code does not import framework or parser types.

**Requirements covered:** F1, N1.

**Tests and verification:** Parser unit tests with fixture payloads for each format. Adapter integration tests against a stubbed HTTP server or the real mock. An architecture test (for example ArchUnit) that the domain does not depend on infrastructure.

**Documentation updates:** `SOLUTION.md` ports and adapters section and the common model description. AI_WORKFLOW entry.

### 003_concurrent_aggregation

**Outcome:** One search use case queries all three providers at the same time and returns the combined offers.

**Scope:**
- An application use case (SearchFlights) that calls the provider ports concurrently (Java 25 virtual threads, structured concurrency or an alternative, chosen by ADR) and merges the results.
- The result states which provider supplied each offer.

**Non-goals:** No timeouts, partial-failure handling or dedup (those are 007 and 010). No caching or persistence.

**Acceptance criteria:**
- Given three providers that each take one second, when a search runs, then total time is close to one second, not three.
- Given all providers respond, when a search runs, then the result contains the offers of all three with their provider labels.
- Given the use case, when tested, then it can be tested with fake provider ports and without HTTP.

**Dependencies:** 002.

**Risks and open questions:** The concurrency model (virtual threads, structured concurrency or CompletableFuture) is an ADR with trade-offs. Structured concurrency may still be a preview feature on Java 25, so verify before choosing.

**Requirements covered:** F1, N1.

**Tests and verification:** Use case unit tests with fake ports, including a timing/concurrency test. Integration test against the mocks.

**Documentation updates:** ADR on the concurrency model. `SOLUTION.md` real-time aggregation flow (first version, with a sequence diagram). AI_WORKFLOW entry.

### 004_basic_search_api

**Outcome:** An HTTP endpoint exposes the aggregated search.

**Scope:**
- A REST endpoint (for example `GET /api/itineraries?origin=&destination=&date=`) that calls the use case and returns JSON (offers, provider per offer).
- Request validation (IATA codes, ISO date) with clear 400 errors.
- API DTOs separate from domain objects.

**Non-goals:** No price or carrier filters, pagination, caching or persistence.

**Acceptance criteria:**
- Given the stack is up, when GET search is called with a valid origin, destination and date, then the response lists aggregated offers from the three mocks.
- Given invalid parameters, when called, then the API returns 400 with a descriptive error.
- Given no matching flights, when called, then it returns 200 with an empty list.

**Dependencies:** 003.

**Risks and open questions:** Keep the API contract versionable. Pagination and filters extend it in 013 and 014, so do not paginate yet.

**Requirements covered:** F4 (basic), N1.

**Tests and verification:** Controller/API tests. An end-to-end test against the compose stack (or Testcontainers/compose in CI).

**Documentation updates:** `SOLUTION.md` API section (endpoints and examples). AI_WORKFLOW entry.

### 005_configurable_mock_volume

**Outcome:** Developers choose how many itineraries each mock generates per day, from 1 to 1,000,000. A catalogue with a single itinerary makes manual checks and demos easy to follow, and wider ranges give more data.

**Scope:**
- Two mandatory environment variables on the mock service, `MOCK_MIN_ITINERARIES_PER_DAY` and `MOCK_MAX_ITINERARIES_PER_DAY`, that bound the number of itineraries (direct, connecting and invalid) generated for each catalogue day. The maximum is capped at 1,000,000, the upper bound of the assignment's volume.
- Startup validation with clear messages: a missing or blank variable (both are required, and the message names each missing one), non-integer, minimum below 1, maximum below minimum, maximum above the cap.
- Deterministic generation: the daily count and the itineraries of a day depend only on the seed, the date and the volume settings, so the three containers still hold identical catalogues and the same itinerary can be offered by several providers.
- A daily count of 1 yields one valid direct itinerary offered by all three providers at different prices. From a daily count of 10, the spec 001 coverage guarantees (direct, connecting, shared, all-provider, single-provider and each invalid defect kind) hold. Below 10 they are not required.
- Generation time and memory are linear in the number of itineraries, with flight numbers unique within a day for any count up to the cap.
- One generation path. The spec 001 generator (200 to 999 flights per day) is removed, so a mock started without both variables fails at startup. The compose stack sets both explicitly (1 and 1, with `MOCK_DAYS=1`), and the live tests and documented examples use the route that catalogue generates (`LIS` to `FCO` on 2026-01-01). The spec 001 range of 200 to 999 flights per day is superseded.

**Non-goals:** Making the backend, the payload transfer and the stack cope with 100,000 to 1,000,000 itineraries per day, and memory tuning of the mock containers (spec 016). Choosing which providers offer an itinerary. Configuring airports, carriers, connection ratio or defect counts. Latency and failure simulation (spec 009). Keeping a default or a legacy catalogue.

**Acceptance criteria:**
- Given both variables set to 1 and `MOCK_DAYS=1`, when the mocks start, then each catalogue holds exactly one valid direct itinerary, offered by all three providers at different prices.
- Given a minimum and a maximum, when the catalogue is generated, then every day holds a count between them (inclusive), and exactly that count when they are equal.
- Given the same seed, window and volume settings, when generated twice or in three containers, then the catalogues are identical.
- Given a missing, non-integer, below-minimum, inverted or over-cap setting, when the mock starts, then it fails with a message naming the variable.
- Given one or both variables missing or blank, when the mock starts, then it fails with a message naming each missing variable.
- Given the compose configuration, when the stack runs, then the backend live tests pass against the one-itinerary catalogue.
- Given both variables set to 2000 and `MOCK_DAYS=31`, when generated, then generation completes in under 10 seconds on a developer machine.

**Dependencies:** 001.

**Risks and open questions:** Each container holds every day in memory, so at 100,000 to 1,000,000 itineraries per day the limits are heap size and payload size. This spec documents them and records one measured run at the cap (duration and heap use) without solving them. Spec 016 handles those volumes. Flight number uniqueness within a day at large counts.

**Requirements covered:** F3 (generator side), F1 (mock side).

**Tests and verification:** Configuration parsing tests (unset, both set, one set, non-integer, below 1, inverted, over cap, whitespace). Property tests for the daily count range and at least one valid direct itinerary per day. Coverage guarantee tests for days of 10 or more. A single-itinerary test offered by all three providers. A 2000 per day, 31-day timing test and an on-demand measurement test at the cap, excluded from the default run.

**Documentation updates:** `SOLUTION.md` mock section (mandatory variables, cap, memory guidance, single-itinerary example, per-container catalogue generation) and Assumptions and trade-offs (cap and reason, heap guidance from 100,000 upwards, the threshold of 10, settings mandatory and the legacy generation removed). `ROADMAP.md` renumbering. AI_WORKFLOW entry.

### 006_minimal_search_page

**Outcome:** Milestone M1. A user can search from the browser and see real aggregated results.

**Scope:**
- One minimal React + TypeScript page with origin, destination and date inputs, a search button, and a results table (airline, flight numbers, times, price, provider).
- Simple loading and error text only.
- Calls the real backend through the frontend container or proxy.

**Non-goals:** No filters, pagination, styling effort, state libraries or routing.

**Acceptance criteria:**
- Given the stack is up, when the user enters a route and date and submits, then the table shows the aggregated flights from the three providers.
- Given the backend returns an error, when searching, then the page shows an error message.
- Given a route with no flights, when searching, then the page shows "no results".

**Dependencies:** 004.

**Risks and open questions:** Keep the frontend small because it is not the evaluation focus. Avoid time sinks.

**Requirements covered:** F5 (minimal), N3.

**Tests and verification:** A component test or two for the page states. One e2e smoke test (manual or Playwright) against the compose stack.

**Documentation updates:** `SOLUTION.md` frontend section (short). README demo steps for M1. AI_WORKFLOW entry.

## Stage 2: Complete the business requirements

### 007_cheapest_itinerary_with_markup

**Outcome:** Each itinerary appears once, at the cheapest provider price plus the OTA markup.

**Scope:**
- A deterministic itinerary identity key built from the ordered segments: carrier code, flight number, origin, destination and departure instant of each segment. Arrival time, carrier name, price and provider are not part of the key. Codes are already trimmed and upper-cased, and all times are UTC instants, so no further normalisation is needed.
- Deduplication that keeps only the cheapest offer per key and drops the others.
- A deterministic tie-break on equal prices: the provider earlier in the configured order (ALPHA, BETA, GAMMA) wins, then the offer seen first within that provider.
- A configurable markup (`pricing.markup-percent`, default 5), applied with `BigDecimal` and HALF_UP rounding to two decimals, and validated at startup.
- The domain result records the winning provider, the base price and the markup (provenance), ready for persistence.
- The search API keeps its flat list of offers. `price` becomes the final price including the markup, and each offer gains an `itineraryId` (the stable text form of the key). The base price and the markup are not exposed.
- The search page keeps its table and shows the final price.
- The number of dropped offers is logged once per search at debug level.

**Non-goals:** No currency conversion: all prices are in euros, an existing project assumption. No dynamic markup rules. No validation (008). No persistence. No tolerant or fuzzy matching. Cabin, fare class and baggage are not part of the identity, because the mock data does not provide them.

**Acceptance criteria:**
- Given Alpha and Beta return the same flights on the same departure times at 100 and 120, when aggregated, then one itinerary appears, from Alpha, with a displayed price of 105.
- Given the same flight numbers but different departure times, when aggregated, then two itineraries remain.
- Given a connecting itinerary with the same legs from two providers, when aggregated, then it appears once, at the cheaper price plus the markup.
- Given equal prices from two providers, when aggregated, then the tie-break is deterministic.
- Given a configured markup of 10%, when aggregated, then 10% is applied.

**Dependencies:** 003, 004, 006.

**Risks and open questions:** The identity is an exact match. Real providers may disagree on segment data, while the mocks do not (assumption A-09). The rounding mode is recorded in the docs. Exposing the base price would reveal the OTA margin, so it stays in the domain. The ADR records the identity key and its alternatives.

**Requirements covered:** F2 (dedup, cheapest, markup), N1.

**Tests and verification:** Domain unit tests for the equal, different-departure, connection, tie and rounding cases. Property-style tests for key stability and for one cheapest offer per key. Integration through the search use case. API test for the final price and `itineraryId`.

**Documentation updates:** ADR on itinerary identity and deduplication. `SOLUTION.md` domain model, deduplication and pricing rules, and the search API contract. AI_WORKFLOW entry.

### 008_itinerary_validation

**Outcome:** Impossible itineraries never reach the user.

**Scope:**
- Domain validation rules that remove dead legs (for example segments that do not form a continuous route, arrival before departure, origin equals destination) and invalid connections (layover too short or too long, mismatched airports, overlapping times).
- Rules are separate, named and testable.
- The mock catalogue includes cases for each rule (added to the mock if needed).
- Rejected-itinerary counts are logged or exposed for diagnosis.

**Non-goals:** No airline-specific minimum connection time tables. No visa or baggage rules.

**Acceptance criteria:**
- Given an itinerary whose second leg departs before the first arrives, when aggregated, then it is excluded.
- Given a connection with a layover under the configured minimum, when aggregated, then it is excluded.
- Given a valid connection, when aggregated, then it is kept.

**Dependencies:** 007.

**Risks and open questions:** The exact minimum and maximum layover thresholds (configurable, with documented defaults).

**Requirements covered:** F2 (filter dead legs and invalid connections), N1.

**Tests and verification:** Unit tests per rule, with boundary values for the layover thresholds. Integration test with the invalid mock data.

**Documentation updates:** `SOLUTION.md` validation rules section. AI_WORKFLOW entry.

### 009_mock_latency_and_failures

**Outcome:** The mocks behave like real unreliable GDS systems, so resilience can be demonstrated and tested.

**Scope:**
- Per-container configuration of the minimum latency, the maximum latency (random in range, 100 to 5000 ms in the demo profile), the percentage of HTTP 500 responses, and a seed so behaviour can be reproduced. The fault seed is `MOCK_FAULT_SEED` (default 42), separate from `MOCK_SEED`: `MOCK_SEED` fixes the catalogue and must be equal in the three containers, while `MOCK_FAULT_SEED` can differ per container so each provider fails on different requests.
- Compose profiles or env presets (for example "demo" with realistic values and "test" with zero latency and deterministic failures).

**Non-goals:** No backend resilience logic yet (010). No other failure types, unless trivial (for example a malformed payload) and clearly optional.

**Acceptance criteria:**
- Given min=200 and max=800, when 100 calls are made, then all latencies lie in the range.
- Given a 30% failure rate and a fixed seed, when the same sequence of calls is made twice, then the same calls fail.
- Given defaults (no config), when called, then there is no added latency and no failures.

**Dependencies:** 001.

**Risks and open questions:** Seeded randomness versus concurrent requests. The sequence must stay deterministic under concurrent calls, or the docs must state what is guaranteed.

**Requirements covered:** N2 (test support), F1.

**Tests and verification:** Mock unit tests for the latency bounds and the failure ratio with a seed. Integration check of 500 responses.

**Documentation updates:** `SOLUTION.md` mock configuration table. README demo profile. AI_WORKFLOW entry.

### 010_provider_resilience_gaps

**Outcome:** The resilience behaviour already built in specs 002 to 004 is proven against the unreliable mocks, the remaining policy decisions are recorded, and the "every provider failed" case is reported clearly.

**Already delivered (do not redo):** Per-search configurable provider timeout (`search.provider-timeout`) with startup validation. Independent handling of failures, timeouts and unexpected exceptions per provider, with cancellation of slow calls and a bounded search time. Partial offers from the healthy providers. Provider statuses (`SUCCESS`, `FAILED`, `TIMED_OUT`) with elapsed time in the API response. Failure logging with provider, outcome, elapsed time and cause (specs 003 and 004). Mock latency and 500 errors (spec 009).

**Scope:**
- An ADR on the resilience policy: retries (default: no retry, or one bounded retry) and circuit breaking (explicitly evaluated, adopted only if justified), plus the timeout model already in place (one shared deadline per search) as the baseline.
- Per-provider outcome metrics (success, failure and timeout counts and latency), if the ADR finds that logging alone is not enough.
- The behaviour when every provider fails or times out: today the API answers 200 with no offers and no `SUCCESS` status. Decide and implement a clear response (for example 503 with the provider statuses), and record it in the ADR.
- Integration tests of the real search against the 009 mocks with failures and latency enabled.

**Non-goals:** No rewrite of the timeout or partial-result logic from 003 and 004. No caching of failures. No stale fallback (spec 015). No distributed resilience tooling.

**Acceptance criteria:**
- Given Beta is configured to always return 500, when a search runs against the mocks, then results from Alpha and Gamma are returned and Beta is reported as `FAILED`.
- Given Gamma is configured slower than the timeout, when a search runs against the mocks, then the response returns within the timeout plus a small margin and Gamma is reported as `TIMED_OUT`.
- Given all providers fail or time out, when a search runs, then the API returns the agreed clear error response with the provider statuses and does not hang.
- Given the ADR, when read, then it states the retry and circuit breaker decisions with the alternatives considered.

**Dependencies:** 003, 004, 009.

**Risks and open questions:** Whether a 503 for "all providers failed" fits clients that expect the 200 contract from 004 (the 004 spec deferred this decision to 010). Whether metrics are needed at all before a monitoring stack exists. Retries amplify load.

**Requirements covered:** N2, F1.

**Tests and verification:** Integration tests against the mocks configured for failures and latency, covering partial failure, timeout and total failure. A test proving that total search latency is bounded by the timeout plus a small margin. Existing use case tests stay green.

**Documentation updates:** ADR on resilience policy (retries, circuit breaker, all-providers-failed response). `SOLUTION.md` resilience and failure handling section, describing what specs 003, 004 and 010 together deliver. AI_WORKFLOW entry.

### 011_route_column

**Outcome:** Each result shows its full route, such as `LIS → AMS → FCO`, so itineraries with connections are easy to read.

**Scope:**
- Frontend: a route column, placed first in the results table, built from the segments of each itinerary. It shows the origin of the first segment followed by the destination of every segment, joined with arrows. A direct itinerary shows `LIS → FCO`. An itinerary with a connection shows `LIS → AMS → FCO`. If two consecutive segments do not join (not expected, because spec 008 filters them out), every segment is shown as its own origin and destination pair, separated by a comma.
- The existing columns stay.
- The route text is a pure function next to the other table formatters.

**Non-goals:** No change to the search API, the search parameters or the response fields: `origin`, `destination` and `date` stay mandatory. No backend change. No change to the mocks. No pagination, result cap or streaming (specs 013 and 016). No new filters (spec 014).

**Acceptance criteria:**
- Given an itinerary with the segments LIS to AMS and AMS to FCO, when it is shown, then the route column reads `LIS → AMS → FCO`.
- Given a direct itinerary, when it is shown, then the route column reads `LIS → FCO`.
- Given segments that do not join, when shown, then each segment appears as its own `origin → destination` pair, separated by a comma.
- Given the results table, when it is shown, then the existing columns are still present.

**Dependencies:** 006, 007.

**Risks and open questions:** None significant. The table has no origin or destination columns today, so the route column is added and replaces nothing.

**Requirements covered:** F5.

**Tests and verification:** Frontend tests for the route text (direct, with a connection, non-joining segments, and a seeded property test over generated segment lists) and for the table showing the route and its existing columns.

**Documentation updates:** `SOLUTION.md` frontend section (route column and the rule for non-joining segments). AI_WORKFLOW entry.

### 012_cached_search_results

**Outcome:** A repeated search with the same date, origin and destination is served from a stored result set without calling the providers, until its TTL expires. The decision to use Postgres as the result store is recorded in an ADR.

**Decision and reasons (agreed with the author on 2026-12-12, written into the ADR as the first task of this spec):**
- The workload is many large sets. A cached search can hold up to 1M offers, and every distinct date and route is its own set. In Redis every cached set and its index live in RAM, so memory, not TTL, becomes the limit as more routes are cached. Postgres keeps the sets on disk and caches only the pages being read.
- The core query is native in Postgres: filter by max price and carrier, sort by price then id, keyset page. That is one composite index and a row comparison, `(price, id) > (?, ?)`. Redis needs a composite sort key, because `FT.SEARCH` sorts by one field and pages by offset.
- The weakness of Postgres is small and well understood: no native TTL. It is covered by an `expires_at` check on read and a cleanup job, and the cost of deleting large sets by partitioning by creation time (016). The weakness of Redis, RAM growing with cached volume, scales with the assignment's 1M target.
- The assignment asks for the data modelling and the pagination up to 1M rows to be justified. A relational schema, an ER diagram, `EXPLAIN` plans and a keyset index make that justification concrete.
- One store, one technology. Redis would only win by replacing Postgres. Running both adds a second system without a measured need.
- Redis would be the better choice if result sets were small (thousands of offers), if expiry had to be precise to the second at high request rates, or if RAM were not a constraint. None of these is the profile of this assignment.

**Scope:**
- The ADR on the result store, written from the reasons above, with no spike. It lists what is stored (search-scoped result sets after deduplication, validation and markup, provenance and provider statuses), the access patterns (key lookup, filters by max price and carrier, sort by price then id, keyset pagination, bulk write of up to 1M rows, TTL expiry) and the options considered: Postgres; Redis with the Redis Query Engine (Redis 8, or Redis Stack before it); Postgres plus Redis; an embedded database; and an in-process cache. It states how the store stays behind a domain port, and records that the stored result set is the cache and only avoids provider calls. The Postgres numbers are measured by this spec and 016, and are added to the ADR as they become available.
- A domain port for the result store, expressed in domain terms: find a ready result set by key, save a result set, read a bounded first page. A Postgres adapter in the infrastructure layer, wired at the composition root. A cache-aside flow in the search path, as a decorator over the search port as described in `architecture.md`. Configuration to enable or disable the store.
- The data model, designed here:
  - `result_set`: id, the normalised key (date, origin, destination), status (`building` or `ready`), `created_at`, `expires_at`, a partial flag, the provider statuses and the offer count.
  - `offer`: `result_set_id`, id, final price, base price, markup, winning provider, itinerary id, carriers and segments. The primary key is (`result_set_id`, id).
  - The keyset index on (`result_set_id`, price, id) is created now, because the sort order is already known.
  - How "carrier" is stored for itineraries with several carriers (an array column with a GIN index, or an `offer_carrier` table), so that spec 014 can filter on it. The carrier index itself is added in 014.
  - Migrations with a migration tool, and an ER diagram in `SOLUTION.md`.
- The cache key is date + origin + destination. All three are mandatory search parameters (spec 011 kept them mandatory), so the key normalises case and format only. If optional filters come back later, absent values need their own key so a broader search is never mixed with a route search.
- TTL: `expires_at` is checked on read, and an expired set is treated as a miss. A cleanup job deletes expired sets. This is maintenance of stored results, not scheduled provider ingestion. Defaults: 5 minutes for complete sets and 30 seconds for partial sets, both configurable.
- Miss path: aggregate as today (deduplication, validation, markup), bulk-insert the set, mark it ready and return the first page.
- Interim response bound until spec 013: only the first N offers, ordered by price then id, with N configurable (default 25, the same as the page size of spec 013) and no cursor yet.
- Partial results (one or more providers `FAILED` or `TIMED_OUT`) are stored with the shorter TTL, and their provider statuses are stored and returned with the result.
- A Postgres container in `docker-compose.yml` with a healthcheck. The backend depends on it.

**Non-goals:** No spike comparing technologies. No cursor pagination (013). No max price or carrier filters (014). No stampede protection or stale serving (015). No streaming or large-volume work (016). No index tuning (016). No second technology.

**Acceptance criteria:**
- Given the ADR, when read, then it lists the requirements, the options with their trade-offs, why Postgres was chosen over Redis with the Query Engine, under which conditions Redis would be the better choice, and how a technology change is contained by the port.
- Given a search was done, when the same search is repeated within the TTL, then no provider is called and the same result set is used.
- Given the TTL expired, when the same search runs again, then the providers are called again and a new set is stored.
- Given different parameters (another date or another origin), when searched, then a different key is used.
- Given the same route in a different case (`lis` and `LIS`), when searched, then the same key is used.
- Given a provider failed, when the search completes, then the partial set is stored with the shorter TTL and the provider statuses are returned.
- Given a result with more than N offers, when returned, then only the first N, ordered by price then id, are in the response.
- Given the stack starts from scratch, when `docker compose up --build` runs, then the database starts, migrations apply and the app is healthy.
- Given the store is disabled, when searching, then behaviour equals spec 011.

**Dependencies:** 010, 011.

**Risks and open questions:**
- The decision is taken without a spike, so the RAM argument against Redis rests on an estimate (roughly 0.5 to 1 GB per 1M offers, multiplied by the number of distinct cached routes). Redis with the Query Engine is a viable alternative, not a weak one: native TTL (expired documents leave the index), filters by price (`NUMERIC`) and by carrier (`TAG`, matching any carrier of an itinerary), and keyset paging through a composite sortable field (for example price in cents × 10^7 + rank). It is rejected for RAM per cached set, the extra keyset complexity, the cost of 1M index deletions when a large set expires, and a result set being 1M separate keys that need a meta key to mark them ready. The ADR states the estimate as unmeasured.
- Staleness from caching the final result: the markup and the validation thresholds are baked into the stored set, so a config change only takes effect after the TTL expires. This is accepted, and recorded as an assumption in the Assumptions and trade-offs section of `SOLUTION.md`.
- The trade-off of the shorter TTL for partial results:
  - Benefit: a transient provider failure heals quickly, instead of serving a degraded result for the full 5 minutes.
  - Cost: while a provider stays down, every key re-aggregates once every 30 seconds. Each re-aggregation calls all three providers again, not only the failed one, and can wait up to the provider timeout (default 6 s). That adds provider load and latency spikes, rewrites a possibly large set, and the result can flap between partial and complete between requests. Keys that expire at the same moment can cause a herd, which spec 015 handles.
  - A TTL that is too short defeats the cache, and one that is too long hides recovery. Both values are configurable.
  - Alternatives rejected for now: not caching partial results (every search then hits the failing provider), and re-querying only the failed provider and merging its offers into the stored set (more complexity; a possible future improvement).
- Write volume per miss (up to 3M offers read and 1M stored) until spec 016.
- The cleanup cost of deleting large sets. Partitioning by creation time is evaluated in spec 016.

**Requirements covered:** F3, D2, D3, N3, N1.

**Tests and verification:** A review of the ADR against the access patterns. Repository integration tests against a real Postgres (Testcontainers). A migration test. Key normalisation unit tests. TTL tests with a controllable clock, including the partial-result TTL. Integration tests that count provider calls against the mocks.

**Documentation updates:** ADR on the result store (Postgres over Redis). `SOLUTION.md` persistence and caching sections: the decision, data model (schema, ER diagram, provenance) and caching strategy (key, TTL, expiry and cleanup). The Assumptions and trade-offs entries for staleness and for the partial-result TTL. A further ADR for the schema decisions if they are material (for example the carrier modelling). AI_WORKFLOW entry.

### 013_keyset_pagination

**Outcome:** Users page through large result sets quickly and predictably.

**Scope:**
- A fixed result order: price ascending, then id as the unique tie-breaker. It is already used by the interim first-N bound of spec 012 and by the keyset index. It is not user-selectable.
- Keyset (cursor) pagination with an opaque cursor, replacing the interim first-N bound of spec 012.
- A limited, configurable page size, default 25 entries.
- An ADR comparing keyset and offset. An offset implementation or benchmark is kept only as evidence.
- The keyset reasoning, written into the ADR and the `SOLUTION.md` pagination section: a stored result set is immutable, so the usual argument that rows change while paging does not apply. The real reasons are that `OFFSET n` scans and discards n rows, so deep pages at 1M rows get slow, and that keyset needs no count of all rows. The cost is that users can only go to the next or previous page, not jump to page N.
- The total count: omit, approximate or make optional. Decide and record it.

**Non-goals:** No user-selectable sort order. A single fixed order keeps one keyset index and one cursor shape. No filters (014).

**Acceptance criteria:**
- Given 1,000 results and the default page size of 25, when pages are requested via the cursor, then 40 pages return every item exactly once in a stable order.
- Given a deep page request, when measured, then its latency does not grow with depth.
- Given an invalid or tampered cursor, when sent, then the API responds with 400.
- Given an expired result set, when its cursor is used, then the API responds with a clear error or restarts the search, as decided and recorded in the spec.

**Dependencies:** 012.

**Risks and open questions:** The total count is expensive. A cursor can outlive the TTL of its result set, so its behaviour must be defined. The keyset index from 012 must match the sort key and the tie-breaker (016 refines it). Allowing other sort orders later would need an index per order and a cursor bound to the order, the same constraint as for filters in 014.

**Requirements covered:** F4 (optimised pagination), D3, F3.

**Tests and verification:** Pagination correctness tests (no gaps or duplicates, ties on price). A benchmark comparing keyset and offset on a stored set large enough to show the difference.

**Documentation updates:** ADR on keyset versus offset. `SOLUTION.md` pagination section, with the keyset reasoning. AI_WORKFLOW entry.

### 014_search_filters_and_ui

**Outcome:** Milestone M2. Users can filter by max price and carrier before pagination, and the minimal UI exposes filters and paging, so the whole functional API is usable from the browser.

**Scope:**
- `maxPrice` and `carrier` (one or several) filters, executed in the database over the stored result set and applied before the keyset cursor.
- Filters use the final price, with the markup included.
- A carrier index that matches the keyset order (for example `result_set_id`, carrier, price, id), following the carrier modelling decided in 012.
- API validation of both filters.
- Filters are not part of the cache key, so one stored set serves every filter combination. Origin, destination and date stay the mandatory search parameters.
- Extend the minimal page with max price and carrier inputs.
- A next and previous page control using the cursor.
- Basic loading, empty and error states.
- A partial-provider notice (which provider failed), shown for cached partial results too.
- Display of the final price and the provider.
- No design effort.

**Non-goals:** No index tuning beyond the carrier index (016). No new search parameters. No comparison features, charts, routing or state libraries.

**Acceptance criteria:**
- Given a result set with prices 100, 200 and 300, when `maxPrice=200` is requested, then only the first two are returned.
- Given offers from carriers AA and BB, when `carrier=AA`, then only AA itineraries are returned. Whether any segment carrier matches, or only the first, is decided and recorded.
- Given a filter that matches nothing, when requested, then an empty page is returned and not an error.
- Given filters and more matches than the page size, when paging, then filters apply before paging, so every page is full except the last.
- Given a stored set, when different filters are requested for the same search, then no provider is called.
- Given results, when the user sets max price and carrier, then the table shows only matching itineraries.
- Given more results than the page size, when the user clicks next, then the following page loads, and previous returns to it.
- Given one provider failed, when results are shown (fresh or cached), then the page tells the user which one.

**Dependencies:** 010, 011, 012, 013.

**Risks and open questions:** The carrier semantics for itineraries with connections. The cursor must encode or be bound to the filters, so a cursor from one filter cannot be reused with another. Keep the frontend effort bounded because it is not the evaluation focus. Build the API first and the UI on top, so the spec can be delivered in two reviewable steps.

**Requirements covered:** F4, F5, N2 (visible).

**Tests and verification:** Repository integration tests per filter and for combinations with paging. API tests, including invalid filter values. Component tests for filters, paging and the partial notice. Manual or Playwright e2e on the compose stack.

**Documentation updates:** `SOLUTION.md` search API filters section and frontend section update. README demo steps for M2. AI_WORKFLOW entry.

## Stage 3: Scalability and optimisation

### 015_cache_stampede_and_stale_policy

**Outcome:** The system stays stable when many users run the same search at once or when providers fail.

**Scope:**
- Single flight per key: concurrent identical searches share one aggregation, for example through a `building` status row or an advisory lock in the database.
- Errors are not stored: a search where every provider failed leaves no result set.
- Stale sets are served only under an explicit policy recorded in an ADR: when, for how long, and flagged in the response.
- The expiry herd for partial sets (30-second TTL from 012) is addressed here.

**Non-goals:** No new infrastructure beyond the Postgres store from 012.

**Acceptance criteria:**
- Given 50 concurrent identical searches on a cold store, when run, then each provider is called once.
- Given the providers fail and a stale set exists within the allowed stale window, when searched, then the stale set is served and marked as stale.
- Given a failure with no stale set, when searched, then the normal partial or error response is returned.
- Given every provider failed, when the search completes, then no result set is stored.

**Dependencies:** 012, 010.

**Risks and open questions:** Lock and wait timeouts. Single flight is per instance unless the lock is database-based, so state the limitation. A long miss at large volumes (spec 016) keeps waiting requests blocked for longer.

**Requirements covered:** N2, F3, D4.

**Tests and verification:** Concurrency tests (provider call counting under parallel load). Failure-injection tests with the mocks.

**Documentation updates:** ADR on the stale and stampede policy. `SOLUTION.md` caching section and the limitation on multi-instance behaviour. AI_WORKFLOW entry.

### 016_performance_tuning_and_validation

**Outcome:** The system handles up to 1M offers per mock on the cache-miss path with bounded memory, the cache-hit path stays fast at that size, queries and writes are tuned from measurements, and there is evidence that the system meets the volume target, with an honest list of limits.

**Scope:** The work is one measure, tune, re-measure loop, done in this order:
- (a) A repeatable benchmark and load-test harness (for example k6, Gatling, JMeter or a simple script) with defined search patterns and data volumes (100k to 1M). The target numbers are defined up front and agreed with the author before any tuning.
- (b) Large-volume backend work on the cache-miss path (fetch, parse, deduplicate, validate, mark up and store up to 1M offers per mock):
  - Reuse the volume settings from spec 005, `MOCK_MIN_ITINERARIES_PER_DAY` and `MOCK_MAX_ITINERARIES_PER_DAY`, which already accept up to 1,000,000 itineraries per day. No new mock volume variables. Volume profiles (100k, 1M) are compose presets of those settings.
  - Streaming parsers in the backend adapters, replacing the read-the-whole-body-into-a-`String` behaviour (A-15). Streamed mock responses and mock container memory sized for the large profiles, if the measurements show they are needed.
  - Batched bulk inserts into Postgres, and a defined memory bound on the miss path.
  - A first-page target on the cache-hit path.
  - Document the interaction between the provider timeout from 010 and the miss time at this size.
- (c) Tuning from measurements, not assumptions:
  - Capture the real query patterns (key lookup, filter + sort + keyset, bulk insert, cleanup).
  - Justify indexes from execution plans (`EXPLAIN`, before and after), and remove indexes that do not pay off.
  - Tune bulk writes and connection pool sizing.
  - Evaluate cleanup of expired sets, including partitioning by creation time so they can be dropped quickly.
- (d) Validation at 100k to 1M volumes: provider aggregation latency, search latency (p50, p95, p99), cache hit rate, miss time, persistence read and write timings and resource use. Identify bottlenecks and, only when the data justifies it, apply targeted fixes. Write up the results with the environment description and an honest list of limits.

**Non-goals:** No new product features. No technology switch and no sharding, unless the measurements demand it (then record it in an ADR). No distributed processing. No premature optimisation or new infrastructure without evidence. No production capacity claims beyond what was measured.

**Acceptance criteria:**
- Given the load-test scripts, when run against the compose stack, then they produce a report with latency percentiles, cache hit rate, miss time and persistence timings.
- Given a mock configured with 1M itineraries per day through the 005 settings, when searched for a date and route, then only the matching subset is returned.
- Given a 1M-offer result, when the backend aggregates and stores it on a miss, then memory stays within a defined bound and the search completes, with the miss time recorded.
- Given that set is stored, when the same search runs again, then the first page is served from the store within the documented target.
- Given a 1M-row result set, when a filtered, keyset-paginated query runs, then its execution plan uses the intended index and its latency meets the documented target.
- Given a bulk insert of 1M offers, when measured before and after tuning, then the improvement is recorded.
- Given expired result sets, when cleanup runs, then they are removed and the cost is recorded.
- Given 100k and 1M volumes, when tested, then the results are recorded, and for each bottleneck that is fixed the before and after numbers are recorded.
- Given the "small" profile, when started, then behaviour equals the earlier specs.

**Dependencies:** 010, 012, 013, 015.

**Risks and open questions:** The provider timeout from 010 versus the miss time at this size, so document their interaction. The assumption that a mock returns one full streamed response may need provider-side paging if parsing is too slow. Mock heap and the number of days held in memory at 100,000 and more per day, as documented in 005. The index set must balance read speed and bulk write cost. A laptop-bound test environment limits conclusions, so state it. The targets must be defined with the author.

**Requirements covered:** F3, F4, N2, D3, D4.

**Tests and verification:** Streaming parser tests. A batch insert test. A memory-bound integration test with a large profile (may be tagged slow). `EXPLAIN`-based checks recorded in the docs. The repeatable load-test run itself, by script. Integration tests still pass.

**Documentation updates:** `SOLUTION.md` performance and scalability section (large volume handling, indexing, query plans, cleanup, tuning results, the numbers and the environment, and the interplay with timeouts) and the 012 ADR with the measured Postgres numbers. AI_WORKFLOW entry.

## Stage 4: Revenue management pricing rules

These two specs come from a requirements update by the revenue management team, after Milestone M3. They extend the pricing of spec 007 (cheapest offer plus markup). Both use static reference data in the backend and configuration properties read at startup, and neither changes the mocks, the provider adapters, the API shape or the frontend. The combined final price is `round_HALF_UP(base × (1 + applied markup / 100)) + surcharge`.

### 017_dynamic_fuel_surcharge_blocklist

**Outcome:** An itinerary whose origin airport is in a blocked country costs a flat EUR 45 more. The blocked-country list is a configuration property.

**Scope:**
- Domain ports `AirportDirectory` (IATA code to ISO country) and `BlockedCountries`, and a pure rule `FuelSurchargePolicy`: a flat fee, charged once per itinerary, triggered only by the origin of the first segment, and added after the markup (the fee is not marked up).
- Airport reference data in a classpath CSV (`reference/airports.csv`) with the 12 mock airports, validated at startup.
- Settings `pricing.fuel-surcharge.blocked-countries` (a list of ISO alpha-2 codes, empty by default) and `pricing.fuel-surcharge.amount` (45.00 by default), validated at startup. A change needs a restart.
- `PricedItinerary` gains a `surcharge`. The `offer` table gains a `surcharge` column through a new additive migration, `V2__offer_surcharge.sql`.
- The API still returns only the final price, which includes the surcharge.

**Non-goals:** No admin endpoint, no database-backed blocklist, no polled feed, no refresh without a restart. No per-segment or per-airport surcharge, and no surcharge for connection or destination airports. No cache invalidation: stored sets keep their prices until their TTL. No change to the mocks, the provider adapters or the frontend. Not the budget carrier markup (018).

**Acceptance criteria:**
- Given `PT` is blocked and an itinerary starts at `LIS`, when searched, then its price is exactly 45.00 higher than with an empty blocklist.
- Given an itinerary that only connects through, or arrives at, a blocked country, when searched, then no surcharge is added.
- Given an airport that the reference file does not know, when searched, then no surcharge is added and one warning is logged for that code.
- Given base 100.00, markup 5% and a blocked origin, when priced, then the final price is 150.00.
- Given an invalid country code or amount in the settings, when the backend starts, then it fails with a message naming the setting and the value.
- Given a result set that is stored and read back, when read, then base price, markup, surcharge and final price are unchanged.

**Dependencies:** 007, 008, 012.

**Risks and open questions:** A blocklist change is visible only after a restart and after stored sets expire (accepted, recorded in the ADR). The surcharge is in euros, in line with the single-currency assumption. The airport file must cover every airport the providers can return, or the surcharge is skipped with a warning.

**Requirements covered:** F2 (pricing rules), N1.

**Tests and verification:** Unit and seeded property tests of the rule and the final price formula. Reference file and configuration tests. A Testcontainers store round trip and a migration check. API tests for the 45.00 difference and for the absence of the surcharge in the JSON. `ArchitectureTest` unchanged.

**Documentation updates:** ADR `0016-fuel-surcharge-and-country-blocklist.md` (rule, reference data source, blocklist source, rejected alternatives, restart and staleness trade-offs). `SOLUTION.md` pricing rules and the `offer` table. AI_WORKFLOW entry.

### 018_budget_carrier_markup

**Outcome:** An itinerary with at least one Budget Carrier segment is marked up 12% instead of 5%.

**Scope:**
- Domain port `CarrierDirectory` (carrier code to `BUDGET` or `FULL_SERVICE`) and a pure rule `MarkupPolicy`: one budget segment anywhere gives the budget markup, which replaces the standard markup.
- Carrier reference data in a classpath CSV (`reference/carriers.csv`) with the 8 mock carriers (`FR`, `U2` and `VY` are budget), validated at startup. The CSV reading code shared with 017 moves into a small helper.
- Setting `pricing.budget-markup-percent` (12 by default) next to `pricing.markup-percent` (5 by default), both validated from 0 to 100 at startup. A change needs a restart.
- `SearchFlights` takes a `MarkupPolicy` instead of a single `Markup`. `PricedItinerary` and the store already record the applied markup per itinerary, so no schema change.

**Non-goals:** No markup per route, provider or date. No blended markup for mixed itineraries. No admin endpoint, no database-backed carrier types and no refresh without a restart. No cache invalidation. No change to the mocks, the provider adapters, the API shape or the frontend. Not the fuel surcharge (017).

**Acceptance criteria:**
- Given an itinerary flown only by `IB` with base 100.00, when priced, then the final price is 105.00.
- Given an itinerary flown only by `FR` with base 100.00, when priced, then the final price is 112.00 and the stored markup is 12.
- Given an itinerary with an `IB` segment and an `FR` segment, when priced, then the 12% markup applies.
- Given an `FR` itinerary from a blocked origin with base 100.00, when priced, then the final price is 157.00 (the surcharge is not marked up).
- Given a carrier that the reference file does not know, when priced, then it counts as not budget and one warning is logged for that code.
- Given an invalid `pricing.budget-markup-percent`, when the backend starts, then it fails with a message naming the setting and the value.

**Dependencies:** 017.

**Risks and open questions:** The compose demo catalogue has one itinerary, and its carrier decides whether the 12% case is visible there. Task 4.3 checks it and plans a larger demo catalogue or a stub provider if needed. A budget markup lower than the standard one is allowed because it is a business decision. A carrier change or percentage change is visible only after a restart and after stored sets expire.

**Requirements covered:** F2 (markup), N1.

**Tests and verification:** Unit and seeded property tests of the policy and of the combined final price formula. Reference file and configuration tests. A Testcontainers test that one set holds mixed markups. API tests for the 112.00 price and the absence of the markup in the JSON. `ArchitectureTest` unchanged.

**Documentation updates:** ADR `0017-budget-carrier-markup.md` (any-segment rule, rejected alternatives for mixed itineraries, carrier data source, trade-offs). `SOLUTION.md` pricing rules and the Markup assumption. AI_WORKFLOW entry.

## Requirement traceability

Requirement IDs extracted from `docs/ASSIGNMENT.md`:

| ID | Requirement |
|---|---|
| F1 | Multi-provider integration: query the 3 mock APIs simultaneously (JSON, nested XML, CSV-like). |
| F2 | Aggregation and deduplication: identify identical itineraries, select the cheapest, apply the default 5% markup, filter dead legs and invalid connections. |
| F3 | High-volume optimisation: 100,000 to 1,000,000 flight combinations daily. |
| F4 | Search API: filtering by origin, destination, max price and carrier; optimised pagination (keyset vs offset justified). |
| F5 | Frontend dashboard: search, filter and visualise itineraries. |
| N1 | Clean Architecture / DDD: domain isolated from frameworks, network clients and the database. |
| N2 | Resiliency: artificial latency of 100 to 5000 ms and occasional 500s; do not block or fail entirely. |
| N3 | Dockerization: backend, frontend and database/cache boot with `docker compose up --build`. |
| D1 | Git repository with complete source and a comprehensive test suite (unit and integration). |
| D2 | `SOLUTION.md`: architectural decisions and AI tools used (prompts or agent systems). |
| D3 | `SOLUTION.md`: data modelling and pagination justification up to 1M rows. |
| D4 | `SOLUTION.md`: system limitations and trade-offs. |

Mapping to iterations:

| Requirement | Iterations | Notes |
|---|---|---|
| F1 | 001, 002, 003, 005, 009, 010 | Mocks, adapters, concurrency, configurable mock volume, failure simulation, resilience. |
| F2 | 007, 008, 017, 018 | Dedup with cheapest and markup, validation, then the revenue management pricing rules (fuel surcharge, budget carrier markup). |
| F3 | 005, 012, 013, 015, 016 | Mock volume settings, result store and cache, pagination, stampede, large volumes, tuning, measurement. |
| F4 | 004, 013, 014, 016 | Basic API, keyset pagination, filters, indexes. |
| F5 | 006, 011, 014 | Minimal page, route column, then filters and paging in 014. |
| N1 | 000, 002, 003, 007, 008, 012, 017, 018 | Architecture test in 002. Each spec keeps domain rules framework-free, and the store stays behind a port. |
| N2 | 009, 010, 014, 015, 016 | Failure simulation, resilience, visible partial results, stale policy, miss time versus timeouts, measurement. |
| N3 | 000, 001, 006, 012 | Compose stack grows with each spec (Postgres from 012). |
| D1 | 000 (test setup), every spec (tests) | |
| D2 | 000, every spec (AI_WORKFLOW and ADR entries), 012 | Final `SOLUTION.md` written outside the spec flow. |
| D3 | 012, 013, 016 | |
| D4 | 012 (assumptions and trade-offs), 015, 016 | Limitations are also noted by each spec. |

Every spec maps to at least one requirement.

## Global risks

- One-way-door technology choice for the result store, taken without a spike. Mitigated by the ADR in 012, the port, and the measurements of 012 and 016.
- Large responses before pagination: bounded by the interim first-N limit in 012 and by keyset pagination in 013.
- Cached results are stale until their TTL expires, including after a markup or validation config change (012).
- Partial results with a short TTL re-aggregate often while a provider stays down (012, 015).
- 1M-row streaming memory and miss time (016).
- Performance evidence is laptop-bound (016).
- Scope creep in the frontend. Keep it minimal.
- Documentation drift. Mitigated by per-spec doc updates.
- Java 25 feature maturity (for example the preview status of structured concurrency). Verify in 003.

## Change log

| Date | Change | Reason |
|---|---|---|
| 2026-12-11 | Initial roadmap approved (24 specs: 000 to 023). | Planning session. |
| 2026-12-11 | Made the running AI-usage log (`docs/AI_WORKFLOW.md`) an explicit part of every spec's definition of done, recording prompts, agents and steering used, and corrections. | Author request: the AI workflow is a main evaluation focus. |
| 2026-12-11 | Added the `domain`/`infrastructure` package layout, the ADR folder and the AI-usage log to the project foundation scope. | Author request. |
| 2026-12-11 | Merged `000_proposed_solution_and_ai_workflow` and `001_project_foundation` into `000_project_foundation`. All later specs shifted down by one (now 000 to 022, 23 specs). No spec folders existed yet, so no existing spec number was reused. | Author request: one foundation spec. |
| 2026-12-11 | Amended `001_mock_provider_service`: `origin`, `destination` and `date` are all optional filters (none set returns the whole catalogue), and the catalogue is a dated window of days (`MOCK_START_DATE`, `MOCK_DAYS`) with 200 to 999 flights per day instead of a repeating daily schedule. The 100k to 1M flights per day volume stays in `019_large_dataset_mocks`, which builds on the per-day generation. | Author request: the mocks hold several days of distinct flights, and every filter may be omitted. |
| 2026-12-11 | Inserted `005_configurable_mock_volume` as spec 005 in Stage 1 (`MOCK_MIN_ITINERARIES_PER_DAY` and `MOCK_MAX_ITINERARIES_PER_DAY`, 1 to 1,000,000 itineraries per day). Every later spec shifted up by one (`005_minimal_search_page` is now 006, up to `022_solution_report_final`, now 023; 25 specs, 000 to 023). `019_large_dataset_mocks` is now `020_large_dataset_mocks`: it reuses the two volume settings, which already accept up to 1,000,000 per day, and focuses on the backend, payload transfer and stack handling those volumes. Stage ranges became 000 to 006, 007 to 016 and 017 to 023. Earlier change-log rows keep the numbers valid when they were written. No existing spec folder number was reused: folders 000 to 005 exist and only specs not yet created were renumbered. | Author request: developers need to choose the mock data volume, from a single itinerary for manual checks up to the assignment's 1M. |
| 2026-12-11 | Reconciled `006_minimal_search_page` with what was delivered. The entry stays valid (one minimal React page, a table of offers with airline, flight numbers, times, price and provider, loading, error and "no results" text, same-origin call to the real backend, README M1 demo steps, one on-demand e2e smoke check). Differences to note: (1) the page also shows a provider warning naming each provider whose status is not `SUCCESS`, shown together with any partial offers, and "No results" appears only when there are no offers and every provider is `SUCCESS`; (2) the form only validates empty fields on the client; (3) times are shown in UTC; (4) a newer search aborts and supersedes the previous request; (5) the smoke check ran through the `playwright-cli` skill, adds no dependency and is outside `npm test`; (6) the README gives a Known_Route confirmed against the three mocks. Scope, order and dependencies are unchanged. | Spec 006 delivery check (task 8.5): the roadmap entry did not mention the provider warning or the refined empty-state rule that the spec added. |
| 2026-12-11 | Amended `005_configurable_mock_volume`: `MOCK_MIN_ITINERARIES_PER_DAY` and `MOCK_MAX_ITINERARIES_PER_DAY` are now mandatory, there is a single generation path, and a mock without both fails at startup. The legacy generator is removed, so the spec 001 range of 200 to 999 flights per day is superseded. The compose stack sets both to 1 with `MOCK_DAYS=1` (demo route `LIS` to `FCO` on 2026-01-01). Spec 020 is unaffected: it still reuses the two settings. | Author request: remove the hidden default and the second generator, so the catalogue is always explicit. |
| 2026-12-11 | Merged `007_itinerary_identity_and_dedup` and `008_cheapest_offer_and_markup` into `007_cheapest_itinerary_with_markup`. Identical itineraries are now reduced to the cheapest offer, with the markup applied, instead of being grouped with every provider offer attached. The search API keeps its flat list of offers: `price` becomes the final price and each offer gains an `itineraryId`, while the base price and the markup stay in the domain. Every later spec shifted down by one (`009_itinerary_validation` is now 008, up to `023_solution_report_final`, now 022; 23 specs, 000 to 022). Stage ranges became 000 to 006, 007 to 015 and 016 to 022. Earlier change-log rows keep the numbers valid when they were written. No existing spec folder number was reused: folders 000 to 006 exist, and a first attempt at 007 was never committed. | Author request: deduplication without the cheapest choice does not make sense on its own, and the assignment defines identical itineraries as reduced to the cheapest one, not as grouped offers. |
| 2026-12-12 | Clarified `009_mock_latency_and_failures`: the seed that reproduces latency and failures is `MOCK_FAULT_SEED` (default 42), separate from `MOCK_SEED`. | `MOCK_SEED` fixes the catalogue and must be equal in the three containers, so reusing it for faults would make every provider fail on the same requests. A separate seed lets each mock fail differently. |
| 2026-12-12 | Shrank `010_provider_resilience` to `010_provider_resilience_gaps`. Timeouts, partial results, provider statuses and failure logging were already delivered by specs 003 and 004. 010 keeps the retry/circuit breaker ADR, optional metrics, the all-providers-failed response and integration tests against the 009 mocks. | Author request, after finding that most of 010 already exists. |
| 2026-12-12 | Inserted `011_optional_route_and_route_column` after 010: `origin` and `destination` become optional in the backend search API (only `date` is mandatory), and the results table shows the full route of each itinerary, for example `LIS → AMS → FCO`. Every later spec shifted up by one (`011_persistence_decision` is now 012, up to `022_solution_report_final`, now 023; 24 specs, 000 to 023). `014_search_filters` keeps max price and carrier as its own filters, because origin and destination are already optional search parameters. Stage ranges became 000 to 006, 007 to 016 and 017 to 023. Earlier change-log rows keep the numbers valid when they were written. No existing spec folder number was reused: folders 000 to 010 exist and only specs not yet created were renumbered. | Author request: date-only searches and a readable route for itineraries with connections. |
| 2026-12-12 | Reduced `011_optional_route_and_route_column` to `011_route_column`: `origin`, `destination` and `date` stay mandatory, and the spec only adds the route column to the results table. The implementation of the optional filters was dropped and the spec restarted. References to optional filters in specs 014, 015, 018 and 020, the requirement table and the risks were removed. | Author request: the search contract stays as agreed after spec 010, and the optional filters carried a large-volume risk with no cap until later specs. |
| 2026-12-12 | Merged the persistence and cache specs into one result store: replaced `012_persistence_decision`, `013_search_result_persistence`, `017_cache_decision_and_port` and `018_search_result_caching` with `012_result_store_decision` and `013_cached_search_results`. Moved keyset pagination before filters (`014_sorting_and_keyset_pagination`, `015_search_filters`) and moved large dataset mocks to `017_large_dataset_mocks`. Later specs shifted down (`019_cache_stampede_and_stale_policy` is now 018, up to `023_solution_report_final`, now 021; 22 specs, 000 to 021). Stage 3 is renamed "Scalability and optimisation" and covers 017 to 021. Direction: Postgres, key date + origin + destination, TTL 5 minutes for complete sets and 30 seconds for partial sets, partial results cached with the shorter TTL and their provider statuses. The keyset reasoning, the staleness assumption and the partial-TTL trade-off are recorded in 013 and 014. Earlier change-log rows keep the numbers valid when they were written. No existing spec folder number was reused: folders 000 to 011 exist and only specs not yet created were renumbered. | Author request: persistence and cache are one result store with a TTL, and the scalability work to 1M results per mock should follow it. |
| 2026-12-12 | Set the page size to 25 entries: the default page size of `014_sorting_and_keyset_pagination` and the interim first-page bound of `013_cached_search_results` (previously 1000). Both stay configurable. | Author decision. |
| 2026-12-12 | Confirmed Postgres as the result store and recorded why in `012_result_store_decision`. Redis with the Redis Query Engine was reconsidered and corrected as a viable option (native TTL, price and carrier filters, keyset through a composite sort key). It is rejected for RAM per cached set, the extra keyset complexity and a second technology. The 012 spike also measures the Redis memory for 1M offers. | Author review of the Redis option, then author decision. |
| 2026-12-12 | Dropped `012_result_store_decision` and folded its ADR into the result store spec, renamed `012_cached_search_results` (the ADR on Postgres over Redis is its first task, with no spike). Every later spec shifted down by one with no gap (`014_sorting_and_keyset_pagination` is now 013, up to `021_solution_report_final`, now 020; 21 specs, 000 to 020). Stage ranges became 000 to 006, 007 to 015 and 016 to 020. Earlier change-log rows keep the numbers valid when they were written. No spec number was reused: the `012_result_store_decision` folder was a draft that was never committed and has been removed. | Author decision: Postgres is already decided, so a separate decision spec adds no value beyond its ADR. |
| 2026-12-13 | Renamed `013_sorting_and_keyset_pagination` to `013_keyset_pagination`. The fixed order (price, then id) already comes from 012, and the assignment does not ask for user-selectable sorting. The spec is now about the cursor, the page size, cursor expiry and the total count. | Author decision. |
| 2026-12-13 | Merged `014_search_filters` and `015_page_filters_pagination_states` into `014_search_filters_and_ui` (Milestone M2): the filters API and the UI that exposes filters and paging are one spec, because neither is useful without the other. Every later spec shifted down by one (`016_large_dataset_mocks` is now 015, up to `020_solution_report_final`, now 019; 20 specs, 000 to 019). Stage ranges became 000 to 006, 007 to 014 and 015 to 019. Earlier change-log rows keep the numbers valid when they were written. No existing spec folder number was reused: folders 000 to 013 exist and only specs not yet created were renumbered. | Author request: filters without the UI, or the UI without filters, do not make sense on their own. |
| 2026-12-13 | Dropped `015_large_dataset_mocks` as a standalone spec and merged `017_database_optimisation` and `018_performance_validation` with its backend work into `016_performance_tuning_and_validation`: one benchmark harness first, then streaming parsers, batched bulk inserts and the memory bound on the miss path, then tuning from measurements, then validation at 100k to 1M. `016_cache_stampede_and_stale_policy` became 015 and `019_solution_report_final` became 017. Stage 3 is now 015 to 017 (18 specs, 000 to 017). Stage ranges became 000 to 006, 007 to 014 and 015 to 017. Earlier change-log rows keep the numbers valid when they were written. No existing spec folder number was reused: folders 000 to 014 exist and only specs not yet created were renumbered. | Author request: the 1M mock volume is already covered by the 005 settings and was run manually, so a mock spec added nothing. Tuning and validation are one measurement loop that needs one harness. |
| 2026-12-13 | Dropped `017_solution_report_final`. Stage 3 is now 015 and 016 (17 specs, 000 to 016). The final `SOLUTION.md` (shorter, three sections as in the assignment) and the README were written directly, without a spec. No spec folder 017 ever existed, so no number was reused. | Author decision: the final report is documentation, not a feature, so it does not need the spec flow. |
| 2026-12-15 | Added Stage 4 (revenue management pricing rules) with two specs after M3: `017_dynamic_fuel_surcharge_blocklist` (a flat EUR 45 fee, charged once per itinerary and added after the markup, when the origin airport is in a country on a blocklist set by `pricing.fuel-surcharge.blocked-countries`) and `018_budget_carrier_markup` (12% instead of 5% when any segment is flown by a Budget Carrier, setting `pricing.budget-markup-percent`). 19 specs, 000 to 018. The spec 007 non-goal "no dynamic markup rules" is superseded: 017 adds a rule-based surcharge and 018 makes the markup depend on the carriers of the itinerary. Airport countries and carrier types are static classpath reference data, and the mocks, providers, API shape and frontend do not change. A blocklist, carrier or percentage change needs a restart, and stored result sets keep their prices until their TTL. No existing spec number was reused. | Requirements update from the revenue management team. Author decisions: static reference data, blocklist as a property, origin airport triggers the fee, one budget segment is enough, and the cache is not invalidated. |
