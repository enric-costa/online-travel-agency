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
- Persistence model: **search-scoped result sets**. A cache-miss search aggregates live and persists the normalised, deduplicated offers under a search/result-set id, with provider provenance. Filtering and pagination run over that stored set. The database is the source of truth. The cache only avoids provider calls and never replaces aggregation logic.
- Persistence and cache technologies are NOT decided. They are decided in specs 012 and 017 through ADRs that compare options and choose the simplest one that meets the requirements.
- No microservices, brokers or distributed processing without demonstrated need. No speculative abstractions.
- Assumptions to validate: (1) for large datasets a mock returns one full response that the backend streams and bounds (spec 020); (2) the database is the source of truth and the cache is only an optimisation.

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
- **Stage 2 (specs 007 to 016): all business requirements.** Milestone M2: dedup, cheapest offer, markup, validation, resilience, persistence, filters, keyset pagination and a minimal UI.
- **Stage 3 (specs 017 to 023): caching, scale and optimisation.** Milestone M3: caching, large-volume handling, database tuning, performance validation and the final report.

```mermaid
flowchart LR
  subgraph S1[Stage 1: end-to-end]
    A000[000] --> A001[001] --> A002[002] --> A003[003] --> A004[004] --> A005[005] --> A006[006 M1]
  end
  subgraph S2[Stage 2: business rules]
    B007[007] --> B008[008]
    B009[009] --> B010[010] --> B011[011] --> B012[012] --> B013[013] --> B014[014] --> B015[015] --> B016[016 M2]
  end
  subgraph S3[Stage 3: scale]
    C017[017] --> C018[018] --> C019[019] --> C020[020] --> C021[021] --> C022[022] --> C023[023 M3]
  end
  A006 --> B007
  B016 --> C017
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
| 012 | `012_persistence_decision` | A documented, evidence-based choice of persistence technology. |
| 013 | `013_search_result_persistence` | Each search's offers are stored as a result set with provenance and can be read back. |
| 014 | `014_search_filters` | Users can filter by max price and carrier, alongside the origin, destination and date. |
| 015 | `015_sorting_and_keyset_pagination` | Users page through large result sets quickly and predictably. |
| 016 | `016_page_filters_pagination_states` | Milestone M2: the minimal UI exposes the whole functional API. |
| 017 | `017_cache_decision_and_port` | A documented cache technology decision and an abstraction that keeps the domain independent of it. |
| 018 | `018_search_result_caching` | Repeated equivalent searches are served without calling the providers. |
| 019 | `019_cache_stampede_and_stale_policy` | The system stays stable under concurrent identical searches and provider failures. |
| 020 | `020_large_dataset_mocks` | The system is exercised at the assignment's volumes (100k to 1M). |
| 021 | `021_database_optimisation` | Queries and writes are tuned from measurements. |
| 022 | `022_performance_validation` | Evidence that the system meets the volume target, and an honest list of limits. |
| 023 | `023_solution_report_final` | Milestone M3: `SOLUTION.md` is the complete deliverable required by the assignment. |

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

**Non-goals:** No latency or failure simulation (spec 009). No 1M dataset (spec 020). No backend integration.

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

**Risks and open questions:** Keep the API contract versionable. Pagination and filters extend it in 014 and 015, so do not paginate yet.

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

**Non-goals:** Making the backend, the payload transfer and the stack cope with 100,000 to 1,000,000 itineraries per day, and memory tuning of the mock containers (spec 020). Choosing which providers offer an itinerary. Configuring airports, carriers, connection ratio or defect counts. Latency and failure simulation (spec 009). Keeping a default or a legacy catalogue.

**Acceptance criteria:**
- Given both variables set to 1 and `MOCK_DAYS=1`, when the mocks start, then each catalogue holds exactly one valid direct itinerary, offered by all three providers at different prices.
- Given a minimum and a maximum, when the catalogue is generated, then every day holds a count between them (inclusive), and exactly that count when they are equal.
- Given the same seed, window and volume settings, when generated twice or in three containers, then the catalogues are identical.
- Given a missing, non-integer, below-minimum, inverted or over-cap setting, when the mock starts, then it fails with a message naming the variable.
- Given one or both variables missing or blank, when the mock starts, then it fails with a message naming each missing variable.
- Given the compose configuration, when the stack runs, then the backend live tests pass against the one-itinerary catalogue.
- Given both variables set to 2000 and `MOCK_DAYS=31`, when generated, then generation completes in under 10 seconds on a developer machine.

**Dependencies:** 001.

**Risks and open questions:** Each container holds every day in memory, so at 100,000 to 1,000,000 itineraries per day the limits are heap size and payload size. This spec documents them and records one measured run at the cap (duration and heap use) without solving them. Spec 020 handles those volumes. Flight number uniqueness within a day at large counts.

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

**Non-goals:** No rewrite of the timeout or partial-result logic from 003 and 004. No caching of failures. No stale fallback (spec 019). No distributed resilience tooling.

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

**Non-goals:** No change to the search API, the search parameters or the response fields: `origin`, `destination` and `date` stay mandatory. No backend change. No change to the mocks. No pagination, result cap or streaming (specs 015 and 020). No new filters (spec 014).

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

### 012_persistence_decision

**Outcome:** A documented, evidence-based choice of persistence technology before any persistence code.

**Scope:**
- An ADR that lists what must be persisted (search-scoped result sets, offers, provenance) and the access patterns (filter by max price and carrier, sort, keyset pagination, up to 1M rows per result set).
- Candidates (for example a relational DB such as PostgreSQL, an embedded DB, a document or key-value store), judged on query and indexing support, bulk insert throughput, operational cost in docker compose, and testability (Testcontainers).
- A small spike or benchmark may back the choice.
- The conclusion picks the simplest technology that meets the requirements.

**Non-goals:** No production persistence code. No cache decision.

**Acceptance criteria:**
- Given the ADR, when read, then it lists the requirements, at least three options with trade-offs, and a justified decision.
- Given the decision, when read, then it states how a later change of technology is contained (repository port).
- Given the open assumption (database as source of truth), when the ADR is complete, then it is confirmed or amended.

**Dependencies:** 010, 011 (so the search flow is stable).

**Risks and open questions:** Avoid a decision driven by familiarity alone. An early spike keeps it honest.

**Requirements covered:** F3, D3, N1.

**Tests and verification:** Spike results (if any) attached. Review of the ADR against the access patterns.

**Documentation updates:** ADR on persistence. `SOLUTION.md` persistence decision section (first version). AI_WORKFLOW entry.

### 013_search_result_persistence

**Outcome:** Each search's final offers are stored as a result set with provenance and can be read back.

**Scope:**
- A repository port in the domain (save a result set, read by id).
- An infrastructure adapter for the chosen technology.
- Schema and migrations (via a migration tool).
- A data model for result set, itinerary and offers, with provider provenance and prices (base and final).
- A database container in docker-compose with a healthcheck.
- The search flow persists the aggregated result and returns a result set id.
- A bulk insert path.

**Non-goals:** No filter, sort or pagination queries (014, 015). No cache. No background jobs.

**Acceptance criteria:**
- Given a successful search, when it completes, then a result set with its offers and provenance is stored and its id is returned.
- Given a stored result set id, when read back, then the same itineraries and prices are returned.
- Given the stack is started from scratch, when `docker compose up --build` runs, then the database starts, migrations apply and the app is healthy.

**Dependencies:** 012.

**Risks and open questions:** Write volume per search of up to 1M rows (bulk and batch inserts, revisited in 021). Result set retention and cleanup policy (TTL-based deletion, to be defined; this may be scheduled maintenance, which is not ingestion).

**Requirements covered:** F3, D3, N3, N1.

**Tests and verification:** Repository integration tests against the real database (Testcontainers). Migration test. End-to-end search that stores and reads back.

**Documentation updates:** `SOLUTION.md` data model and persistence section (schema, ER diagram, provenance). AI_WORKFLOW entry.

### 014_search_filters

**Outcome:** Users can filter by max price and carrier, alongside the origin, destination and date.

**Scope:**
- Filter criteria in the search API and the repository port.
- Max price and carrier (one or several) filters executed in the persistence layer over the result set.
- Origin and destination stay mandatory search parameters. Decide here whether they are also applied as filters over a stored result set.
- Consistent filter semantics (final price including markup).
- API validation.

**Non-goals:** No pagination or sorting changes (015). No index tuning (021).

**Acceptance criteria:**
- Given a result set with prices 100, 200 and 300, when maxPrice=200 is requested, then only the first two are returned.
- Given offers from carriers AA and BB, when carrier=AA, then only AA itineraries are returned.
- Given a filter that matches nothing, when requested, then an empty page is returned and not an error.

**Dependencies:** 013.

**Risks and open questions:** Filtering on a result set id (re-query) versus a new search with filters. Cache and hit semantics are clarified in 018. Decide the API shape here and record it.

**Requirements covered:** F4.

**Tests and verification:** Repository integration tests per filter and for combinations. API tests.

**Documentation updates:** `SOLUTION.md` search API filters section. AI_WORKFLOW entry.

### 015_sorting_and_keyset_pagination

**Outcome:** Users page through large result sets quickly and predictably.

**Scope:**
- Deterministic sorting (default price ascending, with a unique tie-breaker such as the itinerary id).
- Keyset (cursor) pagination with an opaque cursor.
- For comparison, an offset implementation or benchmark kept only as evidence.
- An ADR with the measured or argued trade-offs (performance at depth, stability under concurrent writes, no random page jump, total count cost) and the justified choice.
- A limited, configurable page size.

**Non-goals:** No multi-column user-selectable sort beyond what the ADR justifies. No cache.

**Acceptance criteria:**
- Given 1,000 results and page size 100, when pages are requested via the cursor, then every item appears exactly once in a stable order.
- Given a deep page request, when measured, then its latency does not grow with depth (keyset).
- Given an invalid or tampered cursor, when sent, then the API responds with 400.

**Dependencies:** 014.

**Risks and open questions:** The total count is expensive (decide: omit, approximate or optional). The composite index needs the sort key and the tie-breaker (021 refines it).

**Requirements covered:** F4 (optimised pagination), D3, F3.

**Tests and verification:** Pagination correctness tests (no gaps or duplicates, ties). A benchmark comparing keyset and offset on a seeded dataset large enough to show the difference.

**Documentation updates:** ADR on keyset versus offset. `SOLUTION.md` pagination section. AI_WORKFLOW entry.

### 016_page_filters_pagination_states

**Outcome:** Milestone M2. The minimal UI exposes the whole functional API.

**Scope:**
- Extend the minimal page with max price and carrier inputs.
- A "next page" control using the cursor.
- Basic loading, empty and error states.
- A partial-provider notice (which provider failed).
- Display of the base and final price and the provider.
- No design effort.

**Non-goals:** No comparison features, charts, routing or state libraries.

**Acceptance criteria:**
- Given results, when the user sets max price and carrier, then the table shows only matching itineraries.
- Given more results than the page size, when the user clicks next, then the following page loads.
- Given one provider failed, when results are shown, then the page tells the user which one.

**Dependencies:** 010, 011, 014, 015.

**Risks and open questions:** Keep the effort bounded because the frontend is not the evaluation focus.

**Requirements covered:** F5, N2 (visible).

**Tests and verification:** Component tests for filters, paging and the partial notice. Manual or Playwright e2e on the compose stack.

**Documentation updates:** `SOLUTION.md` frontend section update. README demo steps for M2. AI_WORKFLOW entry.

## Stage 3: Caching, scalability and optimisation

### 017_cache_decision_and_port

**Outcome:** A documented cache technology decision and a cache abstraction that keeps the domain independent of it.

**Scope:**
- An ADR comparing options (for example an in-process cache, a distributed cache, the database itself) on freshness, memory, operational cost, multi-instance behaviour and fit with the persistence model.
- The cache port in domain terms, and a decorator implementing the search/result-set port (as described in `architecture.md`), with a no-op or in-memory first implementation.
- Configuration to enable or disable caching.

**Non-goals:** No cache keys, TTL policy or stampede handling (018, 019).

**Acceptance criteria:**
- Given the ADR, when read, then it compares at least three options and picks one with reasons.
- Given caching is disabled, when searching, then behaviour equals the previous specs.
- Given the decorator, when tested, then it can wrap any implementation of the search port.

**Dependencies:** 016.

**Risks and open questions:** Whether the cache stores the result set id mapping or the result itself. The default assumption is that the cache is a pointer to the persisted result set.

**Requirements covered:** F3, N1, D2.

**Tests and verification:** Decorator unit tests with fake delegates. The compose stack passes with the cache enabled and disabled.

**Documentation updates:** ADR on cache technology. `SOLUTION.md` caching section (first version). AI_WORKFLOW entry.

### 018_search_result_caching

**Outcome:** Repeated equivalent searches are served without calling the providers.

**Scope:**
- A cache key derived from the normalised search parameters (origin, destination and date). Filters and cursors are applied afterwards, over the result set.
- TTL and freshness policy by configuration.
- Cache hit and miss metrics and logs.
- Invalidation (explicit and by TTL).
- Only successful results are cached, and per the ADR possibly partial ones.

**Non-goals:** No stampede protection or stale serving (019).

**Acceptance criteria:**
- Given a search was done, when the same search is repeated within the TTL, then no provider is called and the same result set is used.
- Given the TTL expired, when searched again, then the providers are called again.
- Given different parameters (for example another date), when searched, then a different key is used.
- Given a search without origin or destination, when repeated, then it uses its own key and is not mixed with searches that have them.

**Dependencies:** 017.

**Risks and open questions:** Whether partial results are cached, and for how long. Key normalisation errors (case, ordering, absent values) lead to misses.

**Requirements covered:** F3, D2.

**Tests and verification:** Key normalisation unit tests. Integration tests counting provider calls with the mocks. TTL tests with a controllable clock.

**Documentation updates:** `SOLUTION.md` caching strategy, key design, TTL and invalidation. AI_WORKFLOW entry.

### 019_cache_stampede_and_stale_policy

**Outcome:** The system stays stable when many users run the same search at once or when providers fail.

**Scope:**
- Single-flight: one provider aggregation per key, while concurrent identical requests wait on it.
- Behaviour on provider failures (do not cache errors, shorter TTL for partial results).
- An explicit policy for serving stale results (when, for how long, flagged in the response), recorded in an ADR.

**Non-goals:** No new infrastructure beyond what 017 selected.

**Acceptance criteria:**
- Given 50 concurrent identical searches on a cold cache, when run, then each provider is called once.
- Given the providers fail and a stale result exists within the allowed stale window, when searched, then the stale result is served and marked as stale.
- Given a failure with no stale result, when searched, then the normal partial or error response is returned.

**Dependencies:** 018, 010.

**Risks and open questions:** Lock and wait timeouts. Single-flight is per instance unless a distributed approach is chosen, so state the limitation.

**Requirements covered:** N2, F3, D4.

**Tests and verification:** Concurrency tests (call counting under parallel load). Failure-injection tests with the mocks.

**Documentation updates:** ADR on the stale and stampede policy. `SOLUTION.md` limitations on multi-instance behaviour. AI_WORKFLOW entry.

### 020_large_dataset_mocks

**Outcome:** The system is exercised at the volumes in the assignment.

**Scope:**
- Reuses the volume settings introduced in spec 005, `MOCK_MIN_ITINERARIES_PER_DAY` and `MOCK_MAX_ITINERARIES_PER_DAY`, which already accept up to 1,000,000 itineraries per day. This spec adds no new volume settings and does not change how the mock chooses the daily count. It focuses on the backend, the payload transfer and the stack handling those volumes.
- The mock streams the response in each format without loading everything in memory, and its container memory is sized for the large profiles. The catalogue is still narrowed by origin and destination.
- The backend adapters parse in streaming mode, and persistence bulk-inserts in batches with bounded memory.
- Data volume profiles (100k, 1M), expressed as compose presets of the 005 settings.

**Non-goals:** No new product features. No distributed processing. No new mock volume variables.

**Acceptance criteria:**
- Given a mock configured with 1M itineraries per day through the 005 settings, when searched for a date and route, then only the matching subset is returned, streamed.
- Given a 1M-row result, when the backend aggregates and persists it, then memory stays within a defined bound and the search completes.
- Given the "small" profile, when started, then behaviour equals the earlier specs.

**Dependencies:** 005, 011, 013, 015.

**Risks and open questions:** Assumption 1 (one full streamed response) may need provider-side paging if parsing is too slow. The time budget per search at this size interacts with the provider timeouts from 010, so document it. Mock heap and the number of days held in memory at 100,000 and more per day, as documented in 005.

**Requirements covered:** F3, N2, D3.

**Tests and verification:** Streaming parser tests. A memory-bound integration test with a large profile (may be tagged slow). Batch insert test.

**Documentation updates:** `SOLUTION.md` large volume handling and its interplay with timeouts. AI_WORKFLOW entry.

### 021_database_optimisation

**Outcome:** Queries and writes are tuned from measurements, not assumptions.

**Scope:**
- Capture the real query patterns (filter + sort + keyset).
- Add and justify indexes (for example a composite index matching filter and sort columns).
- Analyse execution plans (before and after).
- Tune batch and bulk writes and connection pool sizing.
- Retention and cleanup of old result sets.
- Remove indexes that do not pay off.

**Non-goals:** No technology switch. No sharding or partitioning unless the measurements demand it (then record it in an ADR).

**Acceptance criteria:**
- Given a 1M-row result set, when a filtered, keyset-paginated query runs, then its execution plan uses the intended index and its latency meets the documented target.
- Given a bulk insert of 1M offers, when measured before and after tuning, then the improvement is recorded.
- Given old result sets beyond retention, when cleanup runs, then they are removed.

**Dependencies:** 020.

**Risks and open questions:** The index set must balance read speed and bulk write cost. The targets must be defined with the author.

**Requirements covered:** F3, F4, D3.

**Tests and verification:** EXPLAIN-based checks recorded in the docs. Repeatable benchmark scripts. Integration tests still pass.

**Documentation updates:** `SOLUTION.md` indexing, query plans and tuning results. AI_WORKFLOW entry.

### 022_performance_validation

**Outcome:** Evidence that the system meets the volume target, and an honest list of limits.

**Scope:**
- A repeatable load-test setup (for example k6, Gatling, JMeter or a simple harness) with defined search patterns and data volumes (100k to 1M).
- Measure provider aggregation latency, search latency (p50, p95, p99), cache hit rate, persistence write and read performance, and resource use.
- Identify bottlenecks and, only when the data justifies it, apply targeted fixes.
- Write up the results with the environment description.

**Non-goals:** No premature optimisation or new infrastructure without evidence. No production capacity claims beyond what was measured.

**Acceptance criteria:**
- Given the load-test scripts, when run against the compose stack, then they produce a report with latency percentiles, cache hit rate and persistence timings.
- Given 100k and 1M volumes, when tested, then the results are recorded.
- Given a bottleneck is found, when a fix is applied, then before and after numbers are recorded.

**Dependencies:** 018, 019, 021.

**Risks and open questions:** A laptop-bound test environment limits conclusions, so state it. Define the target numbers up front.

**Requirements covered:** F3, N2, D3, D4.

**Tests and verification:** The load-test run itself, repeatable by script.

**Documentation updates:** `SOLUTION.md` performance and scalability section with the numbers and the environment. AI_WORKFLOW entry.

### 023_solution_report_final

**Outcome:** Milestone M3. `SOLUTION.md` is the complete deliverable required by the assignment.

**Scope:**
- Consolidate and edit `SOLUTION.md`: architecture and component responsibilities; hexagonal modules and boundaries; domain and data model; provider integration and aggregation flow; resilience; persistence; caching with TTL and invalidation; pagination trade-offs (keyset vs offset up to 1M rows); performance; limitations and trade-offs.
- AI tools, agents, prompts and workflows, consolidated from `docs/AI_WORKFLOW.md`, with the learnings: what worked, what the AI got wrong, how the work was verified.
- Update `PROPOSED_SOLUTION.md` pointers.
- Final README with run and test instructions.
- Confirm that a clean `docker compose up --build` and the full test suite work.

**Non-goals:** No new features.

**Acceptance criteria:**
- Given the final repo, when a reviewer reads `SOLUTION.md`, then every required topic in the assignment's delivery section is covered and consistent with the code.
- Given a clean clone, when `docker compose up --build` runs, then the full stack boots.
- Given the traceability table, when checked, then every requirement points to implemented and documented behaviour.

**Dependencies:** All previous specs.

**Risks and open questions:** Documentation drift (mitigated by the per-spec doc updates). The ADR index must be complete.

**Requirements covered:** D1, D2, D3, D4, N1, N3.

**Tests and verification:** Full test suite run. Clean-clone compose boot. Doc review checklist against section 4 of `ASSIGNMENT.md`.

**Documentation updates:** Final `SOLUTION.md`, README and ADR index.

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
| F2 | 007, 008 | Dedup with cheapest and markup, validation. |
| F3 | 005, 012, 013, 015, 017, 018, 019, 020, 021, 022 | Mock volume settings, persistence, cache, volume, tuning, measurement. |
| F4 | 004, 014, 015, 021 | Basic API, filters, keyset pagination, indexes. |
| F5 | 006, 011, 016 | Minimal page, route column, then filters and paging. |
| N1 | 000, 002, 003, 007, 008, 012, 017 | Architecture test in 002. Each spec keeps domain rules framework-free. |
| N2 | 009, 010, 016, 019, 020, 022 | Failure simulation, resilience, visible partial results, stale policy, volume and timeouts, measurement. |
| N3 | 000, 001, 006, 013, 023 | Compose stack grows with each spec. Final clean-clone check in 023. |
| D1 | 000 (test setup), every spec (tests), 023 (full run) | |
| D2 | 000, every spec (AI_WORKFLOW and ADR entries), 017, 023 | |
| D3 | 012, 013, 015, 020, 021, 022, 023 | |
| D4 | 019, 022, 023 (limitations noted by each spec) | |

Every spec maps to at least one requirement.

## Global risks

- One-way-door technology choices (persistence, cache). Mitigated by decision specs 012 and 017, ADRs and ports.
- 1M-row streaming memory and time (spec 020).
- Performance evidence is laptop-bound (spec 022).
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
