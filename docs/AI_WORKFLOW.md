# AI Workflow Log

This file records how AI tools were used on this project. It is written as the work happens, one entry per spec, and not reconstructed at the end. Adding an entry is part of the definition of done of every spec.

## Entry format

Copy the template below to the end of this file and fill every field. Use the spec folder name as the title.

```markdown
## Entry NNN: short_name

### Spec
The spec folder (`.kiro/specs/NNN_short_name/`) and a one-line summary of its outcome.

### Prompts used
The prompts that drove the work, in order. Quote short prompts. For long prompts, summarise them and link to the file that holds them.

### Agents and steering involved
The agents, sub-agents and steering files that took part (for example `.kiro/steering/architecture.md`), and what each contributed.

### What the AI got wrong and how it was corrected
Each mistake, hallucination or unwanted deviation, how it was noticed, and how it was fixed. Write "Nothing found" only if the output was actually checked.

### How the output was verified
The checks that were actually run (tests, builds, smoke checks, link checks, manual review) and their results. State what was not verified.
```

## Entries

## Entry 000: project_foundation

### Spec
`.kiro/specs/000_project_foundation/`. Documentation (vision, ADRs, report skeleton, AI log format), a Spring Boot backend with `GET /api/health`, a Vite React frontend with a health page, and a Docker Compose stack, with no business logic.

### Prompts used
- Spec creation: a prompt asking for the spec of the project foundation, based on `docs/ASSIGNMENT.md`, `docs/INITIAL_PROMPT.md` and `ROADMAP.md`. It went through the requirements, design and tasks documents, which were reviewed and adjusted before execution.
- Execution: an orchestrated "run all tasks" prompt on spec 000. The orchestrator dispatched one `spec-task-execution` sub-agent per task (or wave of tasks) following the task dependency graph in `tasks.md`.
- Task 8.1 (this entry) was a task prompt that listed the real incidents of the run so that the entry reflects what happened.

### Agents and steering involved
- `spec-task-execution` sub-agents implemented each task and reported back. The orchestrator owned task status and sequencing.
- `.kiro/steering/architecture.md`: domain and infrastructure split, used for the `com.ota.domain` and `com.ota.infrastructure.web` layout and the ArchUnit rule.
- `.kiro/steering/engineering.md`: simplicity, small increments and verification before reporting.
- `.kiro/steering/spec_convention.md`: spec naming `NNN_short_name`.
- `.kiro/steering/git.md`: work on `main`, commit prefix `000`, no commits unless asked. No commit was made during the run.
- `AGENTS.md`: workspace-only guidance, global agents and steering ignored.

### What the AI got wrong and how it was corrected
- Frontend healthcheck used `localhost`. Inside the container it resolved to IPv6 and the check failed, so the frontend stayed unhealthy. It was noticed when compose reported the container as not healthy. Fixed by using `127.0.0.1`.
- The ADR template contained a placeholder link that did not resolve. It was caught by the markdown link check (task 7.3) and fixed.
- The ArchUnit package-exists test relied on `package-info.java`, but no `package-info.class` is generated for an annotation-free package-info. The test now checks that the source file exists.
- The command to stop the backend container in task 7.2 was blocked until the user allowed it. It was run after approval, and the stack was restored afterwards.
- No browser was available, so the unavailable state of the page could not be opened visually. It was verified through the proxied `/api/health` returning 502 with the backend stopped, and through the component tests for the unavailable state.

### How the output was verified
- `mvn test` in `backend/`: 6 tests passed (context, health 200 and `UP`, wrong method 405, architecture rules).
- `npm test` in `frontend/`: 6 tests passed (loading, healthy and the unavailable cases).
- `npm run build` in `frontend/`: succeeded.
- `docker compose up --build`: both containers reached healthy.
- `curl` on the backend health URL and on the proxied frontend health URL returned `{"status":"UP"}`. With the backend stopped, the proxied URL returned 502.
- Markdown link check across the documents: all links resolve after the template fix.
- Manual review of the documents against the requirements: no persistence or cache technology chosen, no business logic or mock provider.
- Not verified: the page rendered in a real browser, since none was available. The final re-run of tests and smoke check is task 8.2.

## Entry 001: mock_provider_service

### Spec
`.kiro/specs/001_mock_provider_service/`. A standalone `mock/` service that serves a deterministic flight and hotel catalogue as three provider mocks in three formats (JSON, XML and CSV), with a Dockerfile and compose wiring, a README with `curl` commands, and this log entry.

### Prompts used
- Spec creation: a prompt asking for the spec of the mock provider service, based on `docs/ASSIGNMENT.md`, `ROADMAP.md` and the foundation from spec 000. It went through requirements, design and tasks, which were reviewed before execution.
- Execution: an orchestrated "run all tasks" prompt on spec 001. The orchestrator dispatched one `spec-task-execution` sub-agent per task (or wave of independent tasks) following the dependency graph in `tasks.md`.
- Task 9.4 (this entry) was a task prompt that listed the real incidents of the run so that the entry reflects what happened.

### Agents and steering involved
- `spec-task-execution` sub-agents implemented each task and reported back. The orchestrator owned task status and sequencing.
- `.kiro/steering/architecture.md`: `com.ota.mock.domain` and `com.ota.mock.infrastructure` split, enforced by `ArchitectureTest` (domain may not depend on infrastructure, Spring, Jackson or `javax.xml` / `jakarta.xml`).
- `.kiro/steering/engineering.md`: simplicity, small increments, verification before reporting.
- `.kiro/steering/spec_convention.md`: spec naming `NNN_short_name`.
- `.kiro/steering/git.md`: work on `main`, commit prefix `001`, no commits unless asked. No commit was made during the run.
- `AGENTS.md`: workspace-only guidance, global agents and steering ignored.

### What the AI got wrong and how it was corrected
- A sub-agent assumed in `FlightSearch` that the first segment of a flight has `dayOffset` 0. It was flagged during the run and checked against the catalogue generator. The generator does produce 0 for the first segment, so no change was needed.
- The first Maven run failed during a wave of parallel edits and the cause was never explained. A re-run passed without any change, so it is likely related to files being edited concurrently, but this was not confirmed.
- The XML writer does not handle XML-illegal control characters or carriage returns. This is a known limitation and not fixed. The catalogue never produces such characters, and the tests avoid them.
- `MOCK_FORMAT` and `MOCK_PROVIDER_ID` are parsed leniently (case-insensitive, trimmed), which is more permissive than the spec text required. It was kept because it is harmless and covered by tests, but it is a deviation from the strict reading.

### How the output was verified
- `mvn test` in `mock/`: 2183 tests passed.
- `docker compose` smoke check: all five containers reached healthy, the three mocks served their formats (JSON, XML and CSV), repeated requests returned identical bytes (deterministic), and invalid parameters returned 400.
- Not verified: the XML writer with control characters or CR, which is a known gap. The first failed Maven run was not diagnosed.

### Amendment: optional filters and a dated catalogue window

#### Change request
After the first run the author asked for two changes: "all origin, destination and date could be nullable" and "The catalogue is not a daily schedule, mocks may have multiple days and each day from 100000 to 1000000 when it's at scale."

Decisions confirmed with the author through questions:
- Amend spec 001 now. The 100k to 1M volume and the streaming stay in spec 019.
- A request with no filters returns the whole catalogue.
- The catalogue covers a configurable window: `MOCK_START_DATE` (default 2026-01-01) and `MOCK_DAYS` (default 7, range 1 to 31).
- Each day has 200 to 999 flights.
- The change is logged in the `ROADMAP.md` change log.

#### Why the daily schedule was replaced
The original design modelled flights as a repeating daily schedule, so every date returned the same flights. That was an AI design choice, not something the author asked for. It contradicted the author's intent and would not scale to per-day volumes. Each day is now generated from the seed and its own date (day independence, Property 14), so spec 019 can generate days lazily.

#### What changed
- New `CatalogueWindow`. `CatalogueItinerary` now holds dated `Segments`, and `ScheduledSegment` was removed.
- `generate(seed, window)` replaces the previous generation entry point.
- `SearchCriteria` fields are `Optional`, and `FlightSearch` is indexed by date.
- `SearchController` accepts optional and blank parameters.
- `MockProperties` and `MockConfiguration` read the new variables, and the compose environment passes them.
- `SOLUTION.md` and `README.md` were updated.
- New Properties 13 (the catalogue is dated, not a repeated schedule) and 14 (day independence).

#### What the AI got wrong during the amendment
- The original assumption of a daily schedule, described above.
- `SearchSharedPropertyTest` failed after the mechanical edits. The cause was a test bug: it searched every shared itinerary on one random date. It now searches each itinerary on its own departure date. No main code changed.
- A Maven run used stale classes and needed `mvn clean`.
- The README example from the first run (DUB to CPH on 2026-06-15) had never been run and fell outside the new window. It was replaced by a route that was verified.

#### Orchestration
A serial chain 11.1, 11.2, 12.1, 13.1 with bridging edits so main kept compiling. Task 13.1 also restored test compilation. The test tasks then ran in parallel.

#### How the amendment was verified
- `mvn clean test` in `mock/`: 2535 tests, 0 failures.
- `docker compose`: all five containers healthy.
- ZRH to DUB on 2026-01-01 returned results on all three providers.
- Dates outside the window returned an Empty Payload.
- Single-filter and no-filter requests returned 200. With no filters the catalogue held 2046 itineraries on ALPHA, 1993 on BETA and 2014 on GAMMA.
- A blank parameter behaved like an omitted one.
- `origin=XX` returned 400.
- Repeated requests returned identical bytes, and different dates returned different payloads.

## Entry 002: provider_adapters

### Spec
`.kiro/specs/002_provider_adapters/`. A common flight offer model, a provider port in the domain, and one adapter per mock provider (Alpha JSON, Beta XML, Gamma CSV) with their parsers and declarative HTTP clients, configured through environment variables.

### Prompts used
- Spec creation: a prompt asking for the spec of the provider adapters, based on `docs/ASSIGNMENT.md`, `ROADMAP.md` and the mock service from spec 001. It went through requirements, design and tasks, which were reviewed before execution.
- Execution: the user asked to run the spec's tasks. The orchestrator dispatched `spec-task-execution` sub-agents following the dependency graph in `tasks.md`.
- Task 11.4 (this entry) was a task prompt that listed the real incidents of the run so that the entry reflects what happened.

### Agents and steering involved
- `spec-task-execution` sub-agents implemented each task and reported back. The orchestrator owned task status and sequencing.
- `.kiro/steering/architecture.md`: the port lives in `com.ota.domain`, the adapters, parsers and HTTP clients in `com.ota.infrastructure`, enforced by `ArchitectureTest`.
- `.kiro/steering/engineering.md`: simplicity, small increments, verification before reporting.
- `.kiro/steering/spec_convention.md`: spec naming `NNN_short_name`.
- `.kiro/steering/git.md`: work on `main`, commit prefix `002`, no commits unless asked. No commit was made during the run.
- `AGENTS.md`: workspace-only guidance, global agents and steering ignored.

### What the AI got wrong and how it was corrected
- Design switched to declarative `@HttpExchange` clients instead of hand-written HTTP code. The first design had hand-written HTTP code per provider, which duplicated plumbing. The design was changed to declarative interfaces and the tasks followed it.
- `ProviderOffer` null check used `segments.contains(null)`, which throws `NullPointerException` on immutable lists. The domain tests found it. Fixed with a stream `anyMatch(Objects::isNull)`.
- `BetaXmlParser` reported a bad `@minor` value without the offer reference, so the error could not be traced. A fixture test found it. The error now includes the offer ref.
- An empty HTTP body arrived as `null` and crashed `GammaCsvParser` with a `NullPointerException`. An integration test found it. Fixed in `HttpFlightProvider`, which now handles the empty body before parsing.
- The mocks send content types without a charset, so `RestClient` decoded the body as ISO-8859-1 and corrupted non-ASCII text. Fixed with a UTF-8 `StringHttpMessageConverter` in `ProvidersConfiguration`.

### How the output was verified
- Backend tests: 2195 tests green.
- Live check against the Compose mocks passed.
- Domain, fixture and integration tests found the four code defects above before the live check.
- Not verified: behaviour under provider timeouts, retries and streaming, which are deferred (see `SOLUTION.md`).

## Entry 003: concurrent_aggregation

### Spec
`.kiro/specs/003_concurrent_aggregation/`. A `SearchFlights` domain use case that queries the three providers concurrently with one shared deadline and graceful degradation, wired at the composition root with a `search.provider-timeout` setting (default `PT6S`). The concurrency model (virtual threads against `CompletableFuture` and structured concurrency) is recorded in `docs/adr/0004-concurrency-model.md`, backed by a spike.

### Prompts used
- Spec creation: a prompt asking for the spec of the concurrent aggregation, based on `docs/ASSIGNMENT.md`, `ROADMAP.md` and the adapters from spec 002. It went through requirements, design and tasks, which were reviewed before execution. The spec requires the concurrency choice to be decided by a spike and an ADR, not assumed.
- Execution: an orchestrated "run all tasks" prompt on spec 003. The orchestrator dispatched one `spec-task-execution` sub-agent per task (or wave of independent tasks) following the dependency graph in `tasks.md`.
- Task 7.2 (this entry) was a task prompt that listed the real incidents of the run so that the entry reflects what happened.

### Agents and steering involved
- `spec-task-execution` sub-agents implemented each task and reported back. The orchestrator owned task status and sequencing. Waves ran in parallel where the dependency graph allowed it, for example the property tests, example tests and wiring tasks after `SearchFlights`.
- `.kiro/steering/architecture.md`: `SearchFlights` and its result types live in `com.ota.domain` and depend only on JDK types (`ExecutorService`, `System.Logger`). The executor, the setting and the sorting of providers live in `com.ota.infrastructure.search`. `ArchitectureTest` enforces the boundary.
- `.kiro/steering/engineering.md`: simplicity, small increments, verification before reporting, and the stream preference.
- `.kiro/steering/spec_convention.md`: spec naming `NNN_short_name`.
- `.kiro/steering/git.md`: work on `main`, commit prefix `003`, no commits unless asked. No commit was made during the run.
- `AGENTS.md`: workspace-only guidance, global agents and steering ignored.

### What the AI got wrong and how it was corrected
- Spring normalises a negative `Duration` in the startup failure message, so a test assertion that expected the raw configured value failed. The behaviour was correct (startup fails and names `search.provider-timeout`). The assertion was adjusted to match the normalised message. No main code changed.
- Parallel tasks briefly hit a compile error while a file was being edited by another task. It cleared once the other task finished and was not a defect in either change. This is the same pattern as the unexplained failed Maven run in entry 001, and here the cause was visible.
- The example test `allCallsStartBeforeAnyIsReleased` in `SearchFlightsTest` submits the search to `Executors.newSingleThreadExecutor()` and never shuts it down. This was checked while writing this entry and it is still true. The executor is a non-daemon platform thread that outlives the test and is left to JVM exit. It is a test hygiene gap, not a behaviour error, and it was not fixed in this task because only this file was in scope. Closing it (try-with-resources or an `@AfterEach`) is a small follow-up.
- `StructuredTaskScope` was not assumed to be final. It was checked on the project JDK (Temurin 25.0.3+9), where it does not compile without `--enable-preview`, so it is a preview API there. This kept it out of the choice and is recorded in the ADR. Option C was therefore not measured in the spike.

### How the output was verified
- `mvn test` in `backend/`: 2820 tests green, including `ArchitectureTest` (domain free of infrastructure and Spring).
- Spike (test scope, excluded from the default suite): 3 providers at 200 ms gave median 205 ms and p95 208 ms for both candidates. With 500 concurrent searches the pool of 32 took 9605 ms and virtual threads took 217 ms. With one provider blocked forever both returned at about the timeout with two answers, but the pool run left one thread busy and the virtual-thread run left none. The figures and their limits (fakes, one machine, different thread baselines) are in the ADR.
- Spring context tests: the bean is wired with the three providers in order, the default timeout applies, zero and negative timeouts fail startup naming `search.provider-timeout`, and the executor is closed on context close.
- Live mocks test: the integration test ran `SearchFlights` through the adapters against the three mocks started with `docker compose`, with offers from all three providers and `SUCCESS` outcomes.
- Degradation check: with `mock-beta` stopped, the search still returned the offers of the other providers instead of failing.
- Not verified: the spike measures fakes and not real network behaviour. Concurrency is unbounded by design and no load or limiter test was run (see the ADR, spec 010 and spec 021). Task 8 (final `docker compose up --build` and health check) is still pending at the time of this entry.

## Entry 004: basic_search_api

### Spec
`.kiro/specs/004_basic_search_api/`. `GET /api/itineraries?origin=&destination=&date=` exposes `SearchFlights` through a thin controller in `com.ota.infrastructure.web`, with request validation, response DTOs separate from the domain types, RFC 9457 problem-detail errors (ADR 0005), an API section in `SOLUTION.md` and a consolidated "Assumptions and trade-offs" section.

### Prompts used
- Spec creation: a prompt asking for the spec of the basic search API, based on `docs/ASSIGNMENT.md`, `ROADMAP.md` and the aggregation from spec 003. It went through requirements, design and tasks, which were reviewed before execution.
- Execution: an orchestrated "run all tasks" prompt on spec 004. The orchestrator dispatched `spec-task-execution` sub-agents following the dependency graph in `tasks.md`.
- Task 6.5 (this entry) was a task prompt that listed the incidents of the run so that the entry reflects what happened.

### Agents and steering involved
- `spec-task-execution` sub-agents implemented each task and reported back. The orchestrator owned task status and sequencing.
- `.kiro/steering/architecture.md`: the controller, DTOs, parser and exception handler stay in `com.ota.infrastructure.web`, the domain package is unchanged, and an ArchUnit rule keeps domain types out of the public methods of the web package.
- `.kiro/steering/engineering.md`: simplicity, small increments, verification before reporting, and the stream preference.
- `.kiro/steering/spec_convention.md`: spec naming `NNN_short_name`.
- `.kiro/steering/git.md`: work on `main`, commit prefix `004`, no commits unless asked. No commit was made during the run. The `ROADMAP.md` edit belongs to no spec by itself, so the prefix for it is left for the user to decide.
- `AGENTS.md`: workspace-only guidance, global agents and steering ignored.

### What the AI got wrong and how it was corrected
- HEAD behaviour under MockMvc: the expectation for `HEAD` on the endpoint did not match how MockMvc handles it. It was noticed when the controller example test ran, and the test was corrected to match the actual behaviour.
- Logging test and the query string: the test for the 500 log entry did not account for how the query string is logged. It was noticed when the test failed, and the test was fixed.
- `SearchFlights` is a final class, so it cannot be stubbed as a plain subclass. The controller tests use a real instance built with fake providers, or Mockito, instead.
- Section name mismatch: the `SOLUTION.md` section name used in the spec did not match the one in `ROADMAP.md`. It was noticed while writing the documentation tasks and the two were reconciled.
- Thread-name mismatch: ADR 0004 and section 4.3 of `SOLUTION.md` disagree on the thread name used by the executor. It was noticed during the documentation review. It is recorded here as a mismatch noticed. This entry does not say it was resolved.

### How the output was verified
- `mvn test` in `backend/`: 3614 tests, 0 failures.
- Live `docker compose` run: the request and response examples in `SOLUTION.md` were taken from the running stack, for a known route and for an invalid request.
- Not verified: the final checkpoint (task 7) was still pending at the time of this entry, and the thread-name mismatch above is not checked against the code here.

## Entry 005: configurable_mock_volume

### Spec
`.kiro/specs/005_configurable_mock_volume/`. The number of itineraries the mocks generate per day became configurable through `MOCK_MIN_ITINERARIES_PER_DAY` and `MOCK_MAX_ITINERARIES_PER_DAY`, allowing up to 1,000,000 per day. Scaling the backend and the stack for that volume is left for later.

### Prompts used
- The user asked whether the number of flights per mock is configurable.
- The user then asked for `MOCK_MIN_ITINERARIES_PER_DAY` and `MOCK_MAX_ITINERARIES_PER_DAY`, so that min=max=1 with `MOCK_DAYS=1` gives one result.
- The user then asked that it allow 100,000 to 1,000,000 per day.
- The user chose to add the settings now and leave backend and stack scaling for later.
- The user questioned the initial cap of 2000.

### Agents and steering involved
- The Kiro orchestrator, with `spec-task-execution` sub-agents, and the requirements-first spec workflow.
- Workspace steering: `.kiro/steering/architecture.md`, `.kiro/steering/engineering.md`, `.kiro/steering/spec_convention.md` and `.kiro/steering/git.md`.

### What the AI got wrong and how it was corrected
- The AI first said "200 to 600 direct flights" per day, conflating flights with itineraries. The user challenged it, and the AI corrected that the catalogue holds itineraries (directs, connections and invalid connections).
- The AI proposed a cap of 2000, a leftover of the old pair-search generator and of keeping four-digit flight numbers. After the user challenged it, the AI checked that the backend accepts longer flight numbers and that the new sized path is linear, and raised the cap to 1,000,000.
- Before this spec, an integer-cents `Money` change was started in spec 004 and cancelled by the user mid-run. It was reverted to `BigDecimal` (tracked files with `git restore`, new files by a sub-agent) and the spec 004 documents were restored.
- Inserting spec 005 shifted the `ROADMAP.md` numbering by one. This left references to old spec numbers (006 onward) in `SOLUTION.md`, `PROPOSED_SOLUTION.md`, the ADRs, `AI_WORKFLOW.md` and earlier spec documents. They were listed for review rather than changed.

### How the output was verified
- A fingerprint test pinned the legacy catalogue for 150 seeds before any production change, and it stayed green until the amendment below removed the legacy path and the test with it.
- `mvn test` in `mock/`: 3778 tests, 0 failures, 2 skipped by design.
- `mvn test` in `backend/`: 3613 tests, 0 failures, 4 skipped.
- 2000 itineraries x 31 days were generated in well under a second (the test asserts under 10 s).
- On-demand measurement of 1,000,000 itineraries for one day: about 1 s generation, about 0.15 s `FlightSearch` build, and about 440 MiB live heap after GC, on an Apple M1 Pro with OpenJDK 25.
- The final compose check (task 7) had not run when this entry was first written; it was run as part of the task 8 amendment below.

### Amendment: settings mandatory, legacy path removed (task 8)

**What was asked.** The user asked that `MOCK_MIN_ITINERARIES_PER_DAY` and `MOCK_MAX_ITINERARIES_PER_DAY` be mandatory, so that there is one generation path and a mock without them fails to start. This supersedes the earlier choice to keep the unchanged spec 001 generator when the settings were unset. The spec documents, `SOLUTION.md` (mock section and assumptions A-06, A-31 and A-32), `README.md` and `ROADMAP.md` (spec 005 entry and a change-log row) were amended to match. Spec 001's requirement of 200 to 999 flights per day is marked as superseded in its requirements.

**What was done.** `parseVolume` now fails on a missing or blank variable and names every missing one. The legacy `generate`, `buildDay`, the pair search, its constants and the `DayBuilder` indirection were removed from `CatalogueGenerator`. The legacy fingerprint test and its resource were deleted, and the tests that used the legacy catalogue were converted to an explicit `DailyVolume`. A startup test covers a context without one or both settings. Compose sets 1, 1 and `MOCK_DAYS=1` on all three mocks, and the live tests and docs use the route that catalogue generates, `LIS` to `FCO` on 2026-01-01. The old `ZRH` to `DUB` examples in `SOLUTION.md` came from the removed catalogue, so they were replaced with output from a live run.

**What the AI got wrong.** Documentation written for the first version still described the unset behaviour, a 200 to 999 default and `ZRH` to `DUB` examples. Those were found by searching the docs for the old range, the legacy wording and the old route, and fixed. The `ZRH` to `DUB` responses could not be edited by hand because the catalogue had changed, so they were regenerated.

**Verification.**
- Before the legacy code was deleted, the sized output was fingerprinted for several seeds, windows and volumes and compared with the output after the removal. The fingerprints were equal.
- Tests were converted instead of dropped where they checked behaviour that still exists. Tests that only described the 200 to 999 range were deleted.
- With the stack running, `GET /api/itineraries?origin=LIS&destination=FCO&date=2026-01-01` returned three offers (`ALPHA`, `BETA`, `GAMMA`) at 230.65, 224.67 and 252.57, all `SUCCESS`, and the three mocks returned the one `LIS` to `FCO` itinerary in JSON, XML and CSV.
- Not part of this entry: the full `mvn test` runs and the backend live tests are task 8.7.

## Entry 006: minimal_search_page

### Spec
`.kiro/specs/006_minimal_search_page/`. A minimal search page in the frontend with origin, destination and date fields, a results table fed by `GET /api/itineraries`, and states for loading, no results and errors, served through the Compose stack.

### Prompts used
- Spec creation: a prompt asking for the spec of the minimal search page, based on `docs/ASSIGNMENT.md`, `ROADMAP.md` and the search API from spec 004. It went through requirements, design and tasks, which were reviewed before execution.
- Execution: an orchestrated "run all tasks" prompt on spec 006. The orchestrator dispatched `spec-task-execution` sub-agents following the dependency graph in `tasks.md`.
- Task 8.4 (this entry) was a task prompt that listed the real incidents of the run so that the entry reflects what happened.

### Agents and steering involved
- `spec-task-execution` sub-agents implemented each task and reported back. The orchestrator owned task status and sequencing.
- `.kiro/steering/architecture.md`: the page consumes the API through a thin client and keeps presentation separate from request logic.
- `.kiro/steering/engineering.md`: simplicity, small increments, verification before reporting.
- `.kiro/steering/spec_convention.md`: spec naming `NNN_short_name`.
- `.kiro/steering/git.md`: work on `main`, commit prefix `006`, no commits unless asked. No commit was made during the run.
- `AGENTS.md`: workspace-only guidance, global agents and steering ignored.

### What the AI got wrong and how it was corrected
- Export style differed between `SearchForm` and `ResultsTable`: one used a default export and the other a named export, so imports did not match. It was noticed when the compile and tests failed on the imports, and the exports were aligned.
- The response guard also validated provider status values, which is stricter than the contract needs and rejected valid responses. It was noticed in the tests with provider statuses, and the guard was relaxed to check only the shape it uses.
- A typo in the URL of the Enter-key test made the test assert the wrong request. The assertion was fixed to match the real URL. No main code changed.
- The design said to render the literal text `1 offers` for a single result. It was implemented as written and kept, because the design asked for it. It is a known wording flaw, not a plural-aware message.
- Detection of an aborted request relies on `signal.aborted`, not on the error type. This is a design choice of the API module: its tests abort the controller before the mocked `fetch` rejects, so a bare `AbortError` with a live signal would be reported as a network error.

### How the output was verified
- `npm test` (vitest) in `frontend/`: 54 tests passed.
- `npm run build` in `frontend/`: succeeded.
- `docker compose up --build`: all containers reached healthy.
- Browser smoke check with `playwright-cli` (via `npx -y @playwright/cli@latest`): opened `http://localhost:3000`, filled origin `LIS`, destination `FCO` and date `2026-01-01`, and clicked search. The table showed 3 rows: ALPHA 230.65, BETA 224.67 and GAMMA 252.57 EUR.
- Same flow with `XXX` to `YYY`: the page showed `No results` and no table.
- Not verified: other browsers, and the exact wording for a single result beyond the design text.

## Entry 007: cheapest_itinerary_with_markup

### Spec
`.kiro/specs/007_cheapest_itinerary_with_markup/`. Identical itineraries are reduced to the cheapest provider offer and priced with the OTA markup (`pricing.markup-percent`, default 5). The search API keeps its flat list of offers: `price` is now the final price and each offer gains an `itineraryId`. The base price and the markup stay in the domain. ADR 0006 records the identity and pricing decisions.

### Prompts used
- A first spec prompt for two separate specs, `007_itinerary_identity_and_dedup` and `008_cheapest_offer_and_markup`. It produced a design that grouped every provider offer under one itinerary. That attempt was discarded (see below).
- A follow-up prompt from the author saying that deduplication without choosing the cheapest offer does not make sense on its own, and that the assignment defines identical itineraries as reduced to the cheapest one. It asked to merge both specs into `007_cheapest_itinerary_with_markup` and renumber the roadmap.
- Spec creation for the merged spec: requirements, design and tasks, reviewed before execution. The tasks say how to reuse the discarded identity code from the stash.
- Execution: an orchestrated run of the tasks of spec 007. The orchestrator dispatched `spec-task-execution` sub-agents following the dependency graph in `tasks.md`.
- Task 9.4 (this entry) was a task prompt that listed the real incidents of the run so that the entry reflects what happened.

### Agents and steering involved
- `spec-task-execution` sub-agents implemented each task and reported back. The orchestrator owned task status and sequencing.
- `.kiro/steering/architecture.md`: `ItineraryKey`, `CheapestOffers`, `Markup` and `PricedItinerary` live in `com.ota.domain` with no framework types. The setting, its validation and the DTO changes live in `com.ota.infrastructure`. `ArchitectureTest` was left unchanged and stayed green.
- `.kiro/steering/engineering.md`: simplicity (keep the cheapest offer instead of grouping), `BigDecimal` only for money, streams, and verification before reporting.
- `.kiro/steering/spec_convention.md`: spec naming `NNN_short_name`, and no reuse of a number. Folders 000 to 006 exist, and the first attempt at 007 was never committed.
- `.kiro/steering/git.md`: work on `main`, commit prefix `007`, no commits unless asked. No commit was made during the run.
- `AGENTS.md`: workspace-only guidance, global agents and steering ignored.

### The discarded first attempt
The first attempt followed the original roadmap, where 007 was deduplication and 008 was the cheapest offer and markup. It grouped every provider offer under one itinerary, so the API would have returned an `offers` list per itinerary. The work was parked in `git stash` entry `stash@{0}` ("007 first attempt: grouped offers per itinerary (discarded)") and was never committed. The stash is not applied.

It was dropped for these reasons, recorded in the design and in ADR 0006:
- The assignment defines identical itineraries as reduced to the cheapest option, not as grouped offers.
- Deduplication without the cheapest choice has no use on its own.
- A grouped list would have changed the API twice (grouped now, flat later) and exposed data that no requirement uses.

What was reused: the `ItineraryKey` idea and some identity tests, adapted through `git show 'stash@{0}^3:<path>'`.

### The 007 and 008 merge and the renumbering
`007_itinerary_identity_and_dedup` and `008_cheapest_offer_and_markup` became one spec, `007_cheapest_itinerary_with_markup`. Every later spec shifted down by one: `009_itinerary_validation` became 008, up to `023_solution_report_final`, which became 022. There are now 23 specs, 000 to 022, and the stage ranges are 000 to 006, 007 to 015 and 016 to 022. The change is in the `ROADMAP.md` change log. No existing spec folder number was reused. As with the shift in entry 005, the old numbers remain in earlier change-log rows, which keep the numbers that were valid when they were written. Task 9 updates the documents that referred to the old numbers.

### What the AI got wrong and how it was corrected
- The first design grouped offers per itinerary, which does not match the assignment. The author noticed it and it was replaced by the merged spec described above.
- Markup arithmetic: the markup must be computed in one rounding step, `base × (100 + percent) / 100` rounded HALF_UP to scale 2 at the end, and not by rounding a markup amount or a percent factor first. Rounding in two steps can differ by a cent. `Markup.applyTo` rounds once, and the property test (Property 7) and the example 224.67 at 5% giving 235.90 pin it.
- Tasks 5.2 and 5.6: the existing tests and the new mapping property test needed fixes after the wiring change in 5.1. They were test-side fixes found when the suites ran, and not changes to the intended behaviour. The run did not keep a detailed record of each one, so they are not listed one by one here.
- Task 5.1 deliberately breaks the build for every caller of `AggregatedResult.offers()` and of the `SearchFlights` constructor, and task 5.2 restores it. This was planned in `tasks.md`, so it is not a defect.

### How the output was verified
- Domain tests (task 4) and the full backend `mvn test` (task 6), including the unchanged `ArchitectureTest`, `SearchRequestParserTest`, `ErrorSafetyPropertyTest` and `ItinerariesInvalidRequestPropertyTest`.
- Property tests are seeded `@ParameterizedTest`s with at least 100 seeds and no new dependency: key identity (Properties 1 to 4), cheapest selection and determinism (5, 6), the markup formula (7), pricing in the use case (8) and the API mapping without exposing the margin (9).
- Configuration tests: default 5, configured 10, and startup failure naming the setting and value for `-1`, `100.01` and `abc`.
- Frontend: `npm test` (task 8) with `itineraryId` in the contract and the fixtures.
- Not verified at the time of this entry: the final run of task 10 (`mvn test`, `npm test`, `docker compose up --build`, and a search on the Known_Route returning one offer per itinerary at the cheapest price plus 5%), the documentation tasks 9.1 to 9.3, and the single-currency assumption against real provider data.

## Entry 008: itinerary_validation

### Spec
`.kiro/specs/008_itinerary_validation/`. Every provider offer is validated in `SearchFlights` before the cheapest-offer selection of spec 007, so rejected offers never reach the response. Six rules live in `com.ota.domain` (`ARRIVAL_NOT_AFTER_DEPARTURE`, `SAME_ORIGIN_AND_DESTINATION`, `BROKEN_ROUTE`, `OVERLAPPING_SEGMENTS`, `LAYOVER_TOO_SHORT`, `LAYOVER_TOO_LONG`), with the layover limits set by `validation.min-layover` (default `PT30M`) and `validation.max-layover` (default `PT12H`). The mock catalogue gained three defect kinds so that every rule has an invalid itinerary to catch. The API, the frontend and `docker-compose.yml` did not change.

### Prompts used
- Spec creation: a prompt asking for the spec of the itinerary validation, based on `docs/ASSIGNMENT.md`, `ROADMAP.md` and the cheapest-offer selection from spec 007. It went through requirements, design and tasks, which were reviewed before execution.
- Execution: an orchestrated run of the tasks of spec 008. The orchestrator dispatched `spec-task-execution` sub-agents following the dependency graph in `tasks.md`. Backend tasks (1 to 5) and mock tasks (7) ran in parallel waves, because the two sides share only the rule definitions in the requirements.
- Task 8.3 (this entry) was a task prompt that listed the real incidents of the run so that the entry reflects what happened.

### Agents and steering involved
- `spec-task-execution` sub-agents implemented each task and reported back. The orchestrator owned task status and sequencing.
- `.kiro/steering/architecture.md`: `RuleName`, `ValidationRule`, `ValidationRules`, `LayoverPolicy` and `ItineraryValidator` live in `com.ota.domain` with no framework types. `ValidationProperties` and the wiring live in `com.ota.infrastructure.search`. `ArchitectureTest` was checked at the task 6 checkpoint.
- `.kiro/steering/engineering.md`: simplicity, small increments, streams, and verification before reporting.
- `.kiro/steering/spec_convention.md`: spec naming `NNN_short_name`.
- `.kiro/steering/git.md`: work on `main`, commit prefix `008`, no commits unless asked. No commit was made during the run.
- `AGENTS.md`: workspace-only guidance, global agents and steering ignored.

### What the AI got wrong and how it was corrected
- Task 3.1: the standard validator made 102 existing tests fail. Those tests build offers from random data, and the random offers broke the layover rules, so they were rejected and the tests found no offers. It was noticed when the backend suite ran after the constructor change. The tests were not about validation, so they were fixed with a test helper, `TestValidators.acceptAll`, instead of changing the offers or the rules. The tests that check validation use the standard validator.
- Task 7.1: the provider-pattern coverage at exactly 10 itineraries a day did not hold. With six reserved invalid itineraries, 10 a day leaves very little room, and the forcing had been applied to direct and connecting itineraries separately, so some provider patterns were missed. It was noticed when the coverage property from task 7 failed at that size. The forcing had to be applied across direct and connecting itineraries together. After that, each of the six defect kinds and each provider pattern is covered from 10 itineraries a day.
- Mock days of 10 or more itineraries change from spec 007, because six invalid itineraries are reserved instead of three. This was planned in `tasks.md` and the existing mock tests and coverage rules were adapted in task 7.2. The compose stack uses one itinerary a day and is not affected.
- The mock tests restate the six rules in a test-side checker and do not import the backend. This is deliberate, so that the mock cannot pass by sharing a bug with the backend. The cost is that the two copies of the rules can drift, and the only link between them is the requirements text.

### How the output was verified
- `mvn test` in `backend/`: 6264 tests, 0 failures, including `ArchitectureTest` for the new domain classes.
- Domain tests: unit and boundary tests per rule (layover of `min - 1 minute`, `min`, `max`, `max + 1 minute`, a zero layover, a `min` of zero) and the seeded property tests of tasks 2 and 3 (valid offers have no violations, breaking one condition reports the matching rule, the report equals a reference model written in the test, the verdict depends only on segments and thresholds, search keeps exactly the valid offers, repeated search is deterministic). Property tests are seeded `@ParameterizedTest`s with at least 100 seeds and no new dependency.
- Configuration tests: defaults of 30 minutes and 12 hours, configured values, and startup failure naming the setting and value for a negative `min`, a zero or negative `max`, a non-duration value and an inverted pair.
- API wiring test with fake providers: rejected offers are absent, the response keeps its fields and provider statuses, no rule name or count appears, and an all-rejected search returns an empty list.
- Mock tests: the mock covers each defect kind from 10 itineraries a day, and each mock itinerary matches its defect kind according to the test-side rule checker.
- Not verified at the time of this entry: the final run of task 9 (`mvn test` in `backend` and `mock`, `docker compose up --build`, and searches against mocks with 10 or more itineraries a day). The ADR and `SOLUTION.md` updates (tasks 8.1 and 8.2) were also not reviewed here, and real provider data was never used for the 30 minute and 12 hour defaults.

## Entry 009: mock_latency_and_failures

### Spec
`.kiro/specs/009_mock_latency_and_failures/`. The mock provider can simulate latency and HTTP 500 failures on the search endpoint, configured with `MOCK_MIN_LATENCY_MS`, `MOCK_MAX_LATENCY_MS`, `MOCK_FAILURE_PERCENT` and `MOCK_FAULT_SEED`. A pure `FaultPolicy` in the mock domain decides the delay and the failure from the fault seed and a request number, and a `FaultInjector` in the infrastructure applies it. With no settings the mock behaves as before. Compose passes the settings per mock and ships `presets/demo.env` and `presets/test.env`. `SOLUTION.md`, `README.md` and `ROADMAP.md` were updated. The backend is not yet resilient to these faults (spec 010).

### Prompts used
- Spec creation: a prompt asking for the spec of the mock latency and failures, based on `docs/ASSIGNMENT.md` and `ROADMAP.md`. It went through requirements, design and tasks, which were reviewed before execution.
- Execution: an orchestrated run of the tasks of spec 009. The orchestrator dispatched `spec-task-execution` sub-agents following the dependency graph in `tasks.md`, with parallel waves where tasks were independent (for example the property tests and the documentation tasks).
- Task 7.4 (this entry) was a task prompt that listed the real incidents of the run so that the entry reflects what happened.

### Agents and steering involved
- `spec-task-execution` sub-agents implemented each task and reported back. The orchestrator owned task status and sequencing.
- `.kiro/steering/architecture.md`: `FaultDecision` and `FaultPolicy` live in `com.ota.mock.domain` with no Spring, clock or environment access. `FaultInjector`, `Sleeper` and the configuration live in `com.ota.mock.infrastructure`.
- `.kiro/steering/engineering.md`: simplicity, small increments, verification before reporting.
- `.kiro/steering/spec_convention.md`: spec naming `NNN_short_name`.
- `.kiro/steering/git.md`: work on `main`, commit prefix `009`, no commits unless asked. No commit was made during the run.
- `AGENTS.md`: workspace-only guidance, global agents and steering ignored.

### What the AI got wrong and how it was corrected
- Live backend tests failed for a reason unrelated to this spec. A sub-agent noticed that an uncommitted change to the catalogue settings in `docker-compose.yml` (outside spec 009) made the live tests fail. The tests were re-run against the committed catalogue and passed. That catalogue change is not part of this spec.
- Test agents hit a transient compile error while another agent was editing `MockConfiguration`. It cleared once the edit finished and was not a defect in either change. It is the same pattern as in entry 003.

### How the output was verified
- `mvn test` in `mock/`: 5830 tests, all green.
- `docker compose config` was checked for each preset: faults off without a preset, and the preset values per mock with `--env-file`.
- With the demo preset, the three mocks passed their healthchecks.
- The backend live tests passed with the committed catalogue.
- Final checkpoint (task 8) passed: `mvn test` in `mock` (5124 tests, 0 failures) and in `backend` (6264 tests, 0 failures), and `docker compose config` with no preset (faults off) and with `presets/demo.env` and `presets/test.env` (values per mock as designed). Live tests were skipped in that run.
- Not verified here: the backend behaviour under faults is not tested because resilience belongs to spec 010.

## Entry 010: provider_resilience_gaps

### Spec
`.kiro/specs/010_provider_resilience_gaps/`. Closes the provider resilience gaps in the backend and proves them with integration scenarios that run the real backend against the mock jar with injected latency and failures (healthy baseline, Beta failing, Gamma slow, all failing, all slow, mixed). The decision on the HTTP read timeout margin is recorded in ADR 0008.

### Prompts used
- Spec creation: a prompt asking for the spec of the provider resilience gaps, based on `docs/ASSIGNMENT.md`, `ROADMAP.md` and the fault injection from spec 009. It went through requirements, design and tasks, which were reviewed before execution.
- Execution: an orchestrated "run all tasks" prompt on spec 010. Kiro ran all tasks in orchestrator mode and dispatched `spec-task-execution` sub-agents in parallel waves, following the dependency graph in `tasks.md`.
- A decision prompt during the run: when the integration tests exposed the timeout problem described below, the user was given options and chose option (a).
- Task 6.4 (this entry) was a task prompt that listed the real incidents of the run so that the entry reflects what happened.

### Agents and steering involved
- `spec-task-execution` sub-agents implemented each task and reported back. The orchestrator owned task status and sequencing, and ran independent tasks as parallel waves.
- `.kiro/steering/architecture.md`: `isTotalFailure()` uses only domain types, and `ArchitectureTest` keeps the domain free of Spring and infrastructure.
- `.kiro/steering/engineering.md`: simplicity, small increments, verification before reporting, and the stream preference.
- `.kiro/steering/spec_convention.md`: spec naming `NNN_short_name`.
- `.kiro/steering/git.md`: work on `main`, commit prefix `010`, no commits unless asked. No commit was made during the run.
- `AGENTS.md`: workspace-only guidance, global agents and steering ignored.

### What the AI got wrong and how it was corrected
- `ScenarioBackend` (task 4.2) passed its overrides through `SpringApplicationBuilder.properties(...)`. Those are default properties, and `application.yml` overrides them. The backend therefore ran on 8080 against the compose mock ports with `PT6S`, not the scenario values. Task 4.3 found it when the scenarios did not behave as configured. The overrides were moved to `--key=value` run arguments, which take precedence.
- The design missed that the HTTP read timeout in `ProvidersConfiguration` was equal to the search timeout. `SearchFlights` waits for the providers one by one, so by the time it reached the second and later slow providers the HTTP read had already failed, and they were reported `FAILED` instead of `TIMED_OUT`. The integration tests exposed it. The user chose option (a): an `HTTP_TIMEOUT_MARGIN` of 2 s on top of the search timeout, with `SearchFlights` left unchanged. This is recorded in ADR 0008.
- Minor: task 2.4 noticed that the exit code of `mvn -q` alone was not a reliable pass signal, so results were checked against the surefire reports from then on.

### How the output was verified
- Full backend suite: 6577 tests, 0 failures, 4 skipped (the live tests).
- `ResilienceScenariosTest`: all 6 scenarios pass.
- Skip path: run with `-Dmock.jar=/nonexistent.jar`, the scenarios are skipped with the reason "Mock jar not found. Build it with 'mvn -f mock/pom.xml package -DskipTests' or set -Dmock.jar=<path>."
- Property tests 1 and 2: 150 cases each.
- Not verified here: the scenarios use fixed latencies and only 0 and 100 percent failure rates, so intermittent failures are not covered.

## Entry 011: route_column

### Spec
`.kiro/specs/011_route_column/`. The results table gets a first "Route" column built by a pure `routeText` function in the frontend `format.ts`. Joined segments render as `A → B → C` and non-joined segments as `A → B, C → D`. The change is frontend only, with no backend change and no new dependency. `SOLUTION.md` and `ROADMAP.md` were updated.

### Prompts used
- First spec creation: a prompt asking for a route column spec. That version was dropped (see below).
- Restart: a prompt to revert the first version and create the spec again as frontend only. It went through requirements, design and tasks, which were reviewed before execution.
- Execution: an orchestrated run of the tasks of spec 011. The orchestrator dispatched `spec-task-execution` sub-agents following the dependency graph in `tasks.md`.
- Task 3.2 (this entry) was a task prompt that listed the real incidents of the run so that the entry reflects what happened.

### Agents and steering involved
- `spec-task-execution` sub-agents implemented each task and reported back. The orchestrator owned task status and sequencing.
- `.kiro/steering/engineering.md`: simplicity, small increments, verification before reporting. The frontend property tests use a small seeded generator and not a new library.
- `.kiro/steering/spec_convention.md`: spec naming `NNN_short_name`.
- `.kiro/steering/git.md`: work on `main`, commit prefix `011`, no commits unless asked. No commit was made during the run.
- `.kiro/steering/architecture.md`: not a driver here, since the change does not touch the backend domain or its boundaries.
- `AGENTS.md`: workspace-only guidance, global agents and steering ignored.

### What the AI got wrong and how it was corrected
- The first version of the spec made origin and destination optional in the search, which widened the scope to the backend and the API. That was not asked for. The author noticed it in review and dropped the spec.
- The code from that first version was reverted file by file and not with a blanket reset, so that unrelated edits in the working tree were kept.
- The spec was restarted as frontend only, and `ROADMAP.md` was updated to match.

### How the output was verified
- Frontend tests: 63 passing, including the route text property tests (at least 100 seeded cases each), the `ResultsTable` header and cell tests, and the adapted `SearchPage` tests.
- Production build of the frontend: passed.
- Final checkpoint (task 4), actually run: frontend `npm test` (63 passing) and `npm run build` (passed); backend `mvn test` ran 6577 tests with 1 failure and 3 skipped; `docker compose up --build -d --wait` brought all five containers up healthy, and the served bundle (`/assets/index-D7vvsDB6.js` on port 3000) contains the "Route" header text; the stack was then brought down with `docker compose down`.
- The one backend failure is `LiveSearchFlightsTest` (expected one offer, got none). It is unrelated to this frontend-only spec: the test searches the fixed date 2026-01-01 while the compose mocks serve a one-day catalogue starting 2026-12-12 (`MOCK_START_DATE`), so the date is stale.
- Not verified: the page in a real browser, and the rendered Route cells against live compose data (only the bundle text was checked).

## Entry 012: cached_search_results

### Spec
`.kiro/specs/012_cached_search_results/`. Stores the final result of a search in Postgres and serves repeated searches from it. A `FlightSearcher` port is implemented by `SearchFlights` and by the `CachedFlightSearch` decorator, backed by a `ResultStore` port with a `PostgresResultStore` adapter (Flyway migration, `offer_carrier` child table). Results have a TTL (shorter when partial), a cleanup job, and a bound on the returned offers. With `result-store.enabled=false` the behaviour equals spec 011. Decisions are recorded in ADR 0009 (result store) and ADR 0010 (offer carrier modelling). `docker-compose.yml` gets a `postgres` service and `SOLUTION.md` sections 6, 7 and 10 were updated.

### Prompts used
- Spec creation: a prompt asking for the spec of cached search results, based on `docs/ASSIGNMENT.md`, `ROADMAP.md` and the earlier specs. It went through requirements, design and tasks, which were reviewed before execution.
- Execution: an orchestrated run of the tasks of spec 012. The orchestrator dispatched `spec-task-execution` sub-agents following the dependency graph in `tasks.md`, with checkpoints after the domain, the adapter and the full backend.
- Task 8.3 (this entry) was a task prompt that listed the real incidents of the run so that the entry reflects what happened.

### Agents and steering involved
- `spec-task-execution` sub-agents implemented each task and reported back. The orchestrator owned task status and sequencing.
- `.kiro/steering/architecture.md`: the store is a port in the domain and Postgres is an adapter. The cache is a decorator that implements the same port as the search. `ArchitectureTest` gained rules that keep `org.postgresql..`, `org.flywaydb..`, `com.zaxxer..` and `org.springframework.jdbc..` out of the domain.
- `.kiro/steering/engineering.md`: small increments, verification before reporting, stream preference, no new property-testing library.
- `.kiro/steering/spec_convention.md`: spec naming `NNN_short_name`, and ADR numbering continued after 0008.
- `.kiro/steering/git.md`: work on `main`, commit prefix `012`, no commits unless asked. No commit was made during the run.
- `AGENTS.md`: workspace-only guidance, global agents and steering ignored.

### What the AI got wrong and how it was corrected
- The end-to-end test (task 6.5) assumed the route MAD to AMS, and asserted that the stored rows exclude rejected itineraries. With the seed 42 catalogue that route has no invalid itineraries, so the assertion passed without proving anything. The route was changed to MAD to FCO, where the catalogue has an itinerary whose second leg departs before the first lands, and the test documents why that route was chosen.
- The Compose mocks use the seeds 42, 43 and 44, which yield no shared itineraries across providers. A test that expected deduplication across the fleet found nothing to deduplicate. The end-to-end test now starts its mock fleet with one seed for all providers, so they offer the same itineraries and the search must deduplicate. Compose keeps its three seeds, because it is the demo configuration and not a test fixture.
- The ADR index in `docs/adr/README.md` listed 0010 above 0009. The rows were put back in order.

### How the output was verified
- Domain tests: the property tests for the search key, expiry, outcome classification and bounded order (seeded generators, at least 100 cases each), and the decorator tests with a fake store and a controllable clock.
- Adapter tests against a real Postgres through Testcontainers: the migration and schema test (tables, primary keys, indexes read from the catalog), the readability-follows-the-clock and round-trip properties, and the examples for a `building` set, the newest ready set, `deleteExpired` and a failed save.
- Wiring tests: enabled wires `CachedFlightSearch` into the controller, disabled wires `SearchFlights` with no `DataSource`, defaults, and invalid settings failing with the setting name. ArchUnit rules for the domain boundary.
- End-to-end tests with real Postgres and the mock fleet: a repeated search makes no provider call, a search after expiry calls the providers again, a partial result is stored with the shorter TTL, the bound returns the first offers by price then id, and the stored rows have unique itinerary ids, no rejected offer and `final_price` equal to the markup applied to `base_price`.
- Checkpoints 3, 5 and 7 ran the backend tests. The final checkpoint (task 9) is `docker compose up --build` with two searches, and is recorded with its own result.
- Not verified here: the cache under concurrent identical searches (no single-flight, so each may miss and save), the behaviour with a large production volume (the RAM estimate in ADR 0009 is not measured), and staleness beyond the TTL.

## Entry 013: keyset_pagination

### Spec
`.kiro/specs/013_keyset_pagination/`. Replaces the response bound of spec 012 with keyset pagination over the stored result set. `GET /api/itineraries` returns the first page, and a signed `cursor` parameter returns the next or previous page from the same stored set in `(final_price, id)` order, with no total count. A new `PagedFlightSearcher` port is implemented by `CachedFlightSearch`, `ResultStore` gets `findReadyById` and `readPage`, and an expired set answers 410. The `response-bound` setting became `page-size` and `cursor-secret`. The depth argument (keyset against offset) is recorded in ADR 0011 as reasoning backed by an `EXPLAIN` test. `SOLUTION.md` and `ROADMAP.md` were updated.

### Prompts used
- Spec creation: a prompt asking for the spec of keyset pagination, based on `docs/ASSIGNMENT.md`, `ROADMAP.md` and the result store from spec 012. It was written requirements-first and went through requirements, design and tasks, which were reviewed before execution.
- Execution: an orchestrated run of the tasks of spec 013. A Kiro orchestrator dispatched `spec-task-execution` sub-agents task by task, following the dependency graph in `tasks.md`.
- Mid-run decision: the user decided to drop the planned offset-against-keyset benchmark on 1,000,000 offers. Requirements 1.9, 11.7 and 11.8 were removed and the related tasks were adjusted.
- Task 6.4 was cancelled by the user twice and then resumed with a new prompt.
- Task 8.2 (this entry) was a task prompt that listed the real incidents of the run so that the entry reflects what happened.

### Agents and steering involved
- `spec-task-execution` sub-agents implemented each task and reported back. The orchestrator owned task status and sequencing.
- `.kiro/steering/architecture.md`: the paged search is a port in the domain, the Postgres keyset query and the cursor handling are infrastructure, and `ArchitectureTest` keeps the boundary.
- `.kiro/steering/engineering.md`: small increments, verification before reporting, stream preference, no new property-testing library.
- `.kiro/steering/spec_convention.md`: spec naming `NNN_short_name`, and ADR numbering continued after 0010.
- `.kiro/steering/git.md`: work on `main`, commit prefix `013`, no commits unless asked. No commit was made during the run.
- `AGENTS.md`: workspace-only guidance, global agents and steering ignored.

### What the AI got wrong and how it was corrected
- The spec planned a benchmark of offset against keyset on 1,000,000 offers. The user decided it was not worth its cost and dropped it during the run. Requirements 1.9, 11.7 and 11.8 were removed. The ADR now states the depth argument as reasoning, backed by the `EXPLAIN` test that checks the keyset query uses the index. The speed difference at depth was not measured.
- A temporary `@Primary` `FlightSearcher` bridge bean kept the build green from tasks 2.3 to 6.3, while the port and the decorator changed before the controller was moved to `PagedFlightSearcher`. It was a deliberate shortcut and not a final design. It was removed in task 6.4, and the wiring tests check that the paged searcher is the one used.
- Task 6.4 was cancelled twice by the user mid-run, which left partial changes in the working tree. The resumed run did not start over. It reviewed the partial changes against the task and the design, found them correct and kept them, then finished the task.
- Tie and collation tests were written because the `(final_price, id)` order could differ between Postgres and the Java comparison. They found no issue: the `id` column is `COLLATE "C"`, so byte order matches the in-memory order.
- The docker compose manual check at first showed a single page. The mock route returns only 6 offers, which is less than the default page size, so there was no next cursor to follow. The check was rerun with `RESULT_STORE_PAGE_SIZE=2`, set through a temporary override file, so the route has more than one page.

### How the output was verified
- Domain tests: the property tests for the cursor, the page anchors and the order, with seeded generators, and the `CachedFlightSearch` tests with a fake store and a controllable clock for hit, miss, failed save, expired set and unavailable page.
- Adapter tests against a real Postgres through Testcontainers: the keyset query in both directions, ties on `final_price`, the collation case above, and the `EXPLAIN` test that checks the index is used.
- Web and wiring tests: the `cursor` parameter, the `page` field, the 400 and 410 problem details, defaults, and invalid `page-size` and `cursor-secret` failing with the setting name. ArchUnit rules for the domain boundary.
- Manual check with `docker compose` and `RESULT_STORE_PAGE_SIZE=2`: the first Page had a `nextCursor` and no `previousCursor`, following that `nextCursor` returned the second Page with both cursors, and a tampered cursor answered 400 `INVALID_CURSOR`. No total appeared in the body. Backward paging was not checked by hand; it is covered by the adapter and API tests.
- Checkpoints ran the backend tests. The final checkpoint (task 9) is recorded with its own result.
- Not verified: the speed of keyset against offset on a large set, since the benchmark was dropped. The cursor under a change of `cursor-secret` while clients hold old cursors, which answers as an invalid cursor and was not exercised against a live client. The page in a real browser.

## Entry 014: search_filters_and_ui

### Spec
`.kiro/specs/014_search_filters_and_ui/`. Adds the `maxPrice` and repeatable `carrier` filters to `GET /api/itineraries`, applied on the stored result set without a new provider call. The filter is not part of the Search_Key and is bound to the cursor (cursor version 2, version 1 cursors are rejected). A migration adds `final_price` to the carrier rows and the index `offer_carrier_keyset_idx`, and the Postgres adapter has three fixed query shapes (no carrier, one carrier, several carriers). The search page gained the "Max price" and "Carriers" inputs, a pager and the expired, empty and partial states. The decision is recorded in ADR 0012, and `SOLUTION.md` and the README were updated.

### Prompts used
- Spec creation: a prompt asking for the spec of the search filters and the UI, based on `docs/ASSIGNMENT.md`, `ROADMAP.md` and the keyset pagination from spec 013. It went through requirements, design and tasks, which were reviewed before execution.
- Execution: an orchestrated run of the tasks of spec 014. A Kiro orchestrator dispatched `spec-task-execution` sub-agents task by task, following the dependency graph in `tasks.md`, with checkpoints after the domain, the adapter, the API and the frontend.
- Task 10.3 (this entry) was a task prompt that listed the real incidents of the run so that the entry reflects what happened.

### Agents and steering involved
- `spec-task-execution` sub-agents implemented each task and reported back. The orchestrator owned task status and sequencing.
- `.kiro/steering/architecture.md`: `OfferFilter` lives in `com.ota.domain` and uses domain types only. The SQL, the cursor codec and the request parsing are infrastructure, and `ArchitectureTest` keeps the boundary.
- `.kiro/steering/engineering.md`: small increments, verification before reporting, stream preference, no new test library.
- `.kiro/steering/spec_convention.md`: spec naming `NNN_short_name`, and ADR numbering continued after 0011.
- `.kiro/steering/git.md`: work on `main`, commit prefix `014`, no commits unless asked. No commit was made during the run.
- `AGENTS.md`: workspace-only guidance, global agents and steering ignored.

### What the AI got wrong and how it was corrected
- The controller bound `carrier=` to an empty list, so a blank value looked like "no carrier filter" and `INVALID_CARRIER` was hidden. The API tests for blank values caught it, and the binding was fixed so a blank value reaches the parser and is reported.
- The `ArchitectureTest` rule that keeps domain types out of the public methods of the web package flagged `ParsedSearch`, the new result of `SearchRequestParser`. The type is a web-internal carrier of the parsed request, so the rule got an explicit exclusion for `ParsedSearch` instead of weakening it for other types.
- A concurrent build briefly clobbered `target/` while other tasks were running, which caused spurious Spring context-load failures. The failures disappeared when the builds ran one at a time, with no code change. This is the same pattern as the concurrent edits noted in entries 001 and 003.

### How the output was verified
- Property tests in the project's seeded JUnit pattern (at least 100 seeds, no new library): the filter selection, normalisation and equality, parameter classification, the cursor round trip with the filter, cursor and filter binding, the carrier price invariant, Postgres against in-memory filtering with heavy price ties and multi-carrier offers, and filtered forward and backward traversal.
- Adapter and migration tests against a real Postgres through Testcontainers: V1 to V2 with an offer with two carriers, the examples for `maxPrice`, any-segment carrier, an offer matching two carriers once, max price 0 and a filter matching nothing.
- `EXPLAIN` plans on a 200,000-offer set with a rare carrier after `ANALYZE`: one carrier uses `offer_carrier_keyset_idx` with no sort node under the limit, several carriers read a bounded number of rows, and max price only uses `offer_keyset_idx`.
- Decorator tests with a fake store (hit, miss, failed save, failed read, store disabled, no provider call for a second filter) and API tests for each invalid value, version 1 cursors and the disabled store.
- Frontend component tests (Vitest) for the inputs, carrier parsing, the pager states, paging with the submitted query, discarded cursors, the 410 message, the empty state, 400 messages, the partial notice and stale answers, plus the API client tests and the frontend build.
- Checkpoints ran the backend and frontend tests after each step.
- Not verified here: the recorded results of the end-to-end `docker compose up --build` run (task 10.1) and the page in a real browser, which are described in `SOLUTION.md` and the README rather than in this entry.

## Entry 015: cache_stampede_and_stale_policy

### Spec
`.kiro/specs/015_cache_stampede_and_stale_policy/`. Adds in-process single flight per Search_Key to `CachedFlightSearch` (`SingleFlight`, `FlightOutcome`, `FlightWaitTimeoutException` in `com.ota.domain`), so concurrent identical misses share one aggregation. Adds a stale policy: an expired set is kept for `result-store.stale-window` and served, flagged `page.stale: true` and without cursors, only when a live aggregation is a total failure. `ResultStore` gets `findStale`, the cleanup deletes at `now - staleWindow`, a wait timeout answers 503 `SEARCH_UNAVAILABLE`, and the frontend shows a `StaleNotice`. The decision is recorded in `docs/adr/0013-stampede-and-stale-policy.md`. With the store disabled the behaviour equals spec 014. At the time of this entry tasks 8.2 (manual stack check) and 9.1 (`SOLUTION.md` and README) were not finished.

### Prompts used
- Spec creation: the spec `.config.kiro` says the fast-task workflow was used (requirements, design, tasks). The prompt itself is not in the repository, so it is not quoted here. From `ROADMAP.md` it was based on the spec 015 entry and on the result store of specs 012 to 014.
- Execution: an orchestrated run of the tasks. `tasks.meta.json` holds one execution id for all recorded task starts, which fits one orchestrator run that followed the dependency graph in `tasks.md`. The prompts sent to each sub-agent are not stored, so they are not listed.
- Task 9.2 (this entry) was a task prompt that asked for an honest entry based on the spec files, the git diff and the tests, and to say where the facts are unknown.

### Agents and steering involved
- `spec-task-execution` sub-agents implemented the tasks and the orchestrator owned task status. I cannot tell from the files how many sub-agents ran or in which order beyond the waves in `tasks.md`.
- `.kiro/steering/architecture.md`: `SingleFlight` and `FlightOutcome` use only JDK types in the domain, `findStale` is added to the `ResultStore` port, and the SQL stays in `PostgresResultStore`. `DomainFlightClassesArchitectureTest` covers the new domain classes.
- `.kiro/steering/engineering.md`: small increments, checkpoints after the domain and the backend, seeded property tests with 100 or more seeds and no new test library.
- `.kiro/steering/spec_convention.md`: spec naming, and ADR numbering continued after 0012.
- `.kiro/steering/git.md`: work on `main`, commit prefix `015`. `git status` shows no commit for this spec yet.
- `AGENTS.md`: workspace-only guidance, global agents and steering ignored.

### What the AI got wrong and how it was corrected
Only what is visible in the files is listed. The sub-agents' own reports were not available to me.
- Deliberate behaviour change that rewrote an older test. `CachedFlightSearchTest` used to assert that a failing page read after a hit falls back to the live search (two live calls). The design of this spec raises `PageUnavailableException` instead, with one live call. The test was renamed and its assertion changed in the diff. This is a change of spec 012 behaviour, not a regression, but it is the one place where an existing expectation was replaced.
- Spec documents were adjusted during the run. `git status` shows modified requirements for specs 010 to 014 and `ROADMAP.md`, `PROPOSED_SOLUTION.md` and ADRs 0003, 0004, 0008, 0009, 0011, 0012. I did not inspect those diffs for this entry, so I cannot say which of them belong to spec 015 or what was wrong in them.
- `SOLUTION.md` still says in places that stampede protection and stale serving come with spec 015 and that concurrent misses each aggregate (sections around 6, 7.4 and the closing note). These lines are stale until task 9.1 is done. Only the `page.stale` field row was updated so far.
- The tests use `Thread.sleep(250)` in the end-to-end test of `CachedSearchEndToEndTest`. I did not verify whether it is needed for the concurrency cases or only for the clock, so timing sensitivity under load is unknown.
- I found no recorded mistake of the sub-agents beyond the above. This is the absence of evidence in the files and not proof that nothing went wrong: the transcripts of the run were not checked.

### How the output was verified
- Domain tests (seeded, 120 to 150 cases each): one live call per key under concurrency, flights per key, a Follower's page against a reference model, shared and unstored failures, stale only on total failure, and stale eligibility on the fake store. Plus `SingleFlightTest` (7 examples) and `CachedFlightSearchFlightExamplesTest` (7 examples).
- Adapter tests against Postgres through Testcontainers: `PostgresResultStoreStaleEligibilityPropertyTest` (150 cases), `ExpiredResultSetCleanupPropertyTest`, and new cases in `PostgresResultStoreTest` and `CachedSearchEndToEndTest`.
- Settings, wiring and API tests: `ResultStoreSettingsValidationPropertyTest`, `ResultStoreStaleWiringTest`, `ResultStoreDisabledNoFlightTest`, `ItinerariesStaleApiTest`, and the architecture tests.
- Frontend: `ResultsViewStale.test.tsx` and the extended `searchApi.test.ts`. I did not re-run the frontend tests for this entry.
- For this entry I ran a subset of the backend tests (the single-flight, stale, wiring and architecture classes listed above) with `mvn -o test` in `backend/`. The Surefire reports of those classes show 0 failures and 0 errors. The console output was dominated by logged exceptions from negative-path tests, so I relied on the reports. I did not run the full suite.
- Not verified: task 8.2, the stack by hand with `docker compose up --build` (search, stop the mocks, see the stale notice, then the 503 on a new route), so there is no recorded demo script yet. The page in a real browser. Several backend instances, since single flight is in process by design (ADR 0013). A long miss with many waiting Followers under real load, which is only reasoned about in the ADR.

## Entry 016: performance_tuning_and_validation

### Spec
`.kiro/specs/016_performance_tuning_and_validation/`. Makes the cache-miss path work at up to 1,000,000 offers per Provider and validates it with measurements. The Mock volume is parametrised in `docker-compose.yml` with `presets/volume-100k.env` and `presets/volume-1m.env`, and a k6 harness (`perf/run.sh`) writes reports to `docs/performance/` with the Baseline_Run side by side. The Backend parses provider responses incrementally, runs one engine for in-memory and stored searches (`OfferIntake`, `ResultSetWriter`), and writes offers to Postgres in Chunks through `offer_staging` with set-based deduplication on `complete`. Tuning came from measurements (plans and statistics at 1M, bulk write, indexes, pool size, cleanup, timeouts of the large profiles). The decisions are in ADR 0014, and `SOLUTION.md` and the README were updated.

### Prompts used
- Spec creation: a prompt asking for the spec of the performance tuning and validation, based on `docs/ASSIGNMENT.md`, `ROADMAP.md` and the result store, pagination, filter and stampede specs 012 to 015. It followed the measure, tune, re-measure loop of the roadmap and went through requirements, design and tasks, which were reviewed before execution.
- Execution: an orchestrated "run all tasks" prompt on spec 016. Kiro ran in orchestrator mode and dispatched `spec-task-execution` sub-agents, several in parallel, following the dependency graph in `tasks.md`.
- Corrective prompts during the run, each narrower than the first: task 8.1 was cancelled and redispatched with a narrower, time-bounded prompt, task 8.2 was sent back because it omitted the required slow test, and later prompts forbade `git stash` (see below).
- Task 10.3 (this entry) was a task prompt that listed the real incidents of the run so that the entry reflects what happened.

### Agents and steering involved
- `spec-task-execution` sub-agents implemented each task and reported back. The orchestrator owned task status and sequencing and ran independent tasks as parallel waves.
- `.kiro/steering/architecture.md`: the intake and writer ports live in `com.ota.domain` with JDK types only. Staging, the SQL and the JDBC writer stay in `com.ota.infrastructure`, and `ArchitectureTest` keeps the boundary.
- `.kiro/steering/engineering.md`: small reviewable increments (parsers, then engine, then Postgres writer), tuning only when the numbers gain, verification before reporting, seeded property tests with no new library.
- `.kiro/steering/spec_convention.md`: spec naming `NNN_short_name`, and ADR numbering continued after 0013.
- `.kiro/steering/git.md`: work on `main`, commit prefix `016`, no commits unless asked. No commit was made during the run.
- `AGENTS.md`: workspace-only guidance, global agents and steering ignored.

### What the AI got wrong and how it was corrected
- Concurrent Maven builds in `backend/` clobbered `target/` and produced false failures. This is the same pattern as in entries 003 and 014, but here it was frequent because several agents ran in parallel. It was corrected by running the Maven-heavy tasks one at a time and doing the SQL-only analysis in a standalone Postgres container, which needs no build.
- One agent ran `git stash` and `git stash apply` by mistake while other agents were editing the working tree. It was noticed from the unexpected state of the tree and corrected by forbidding `git stash` in the prompts that followed.
- `PostgresResultStoreTest.storeRoundTrip` failed after the streaming change. The test generator produced offers from non-SUCCESS providers, which the streaming path correctly does not store. The test was fixed, not the production code.
- The baseline harness at 1m stored only about 17.9k offers. The Mock returns only the itineraries of the searched route and date, so the run did not exercise 1M offers. It was corrected by adding slow tests with stub HTTP servers that stream 3 x 1M offers into the Backend, and the report states what the harness at 1m does and does not cover.
- The first run of task 8.1 was too broad and was cancelled. It was redispatched with a narrower, time-bounded prompt.
- A `work_mem` tuning hypothesis (task 8.3) gave no gain and was reverted. `EXPLAIN` showed that the foreign key triggers were the real cost of the write, which led to the V4 migration.
- Task 8.2 first omitted the required slow test and was sent back to add it.
- A timed-out Provider's staging rows were not deleted, because the interrupt flag broke the JDBC connect of the cleanup. The test of task 8.6 found it and it was fixed.
- The planned migration name `V4__drop_unused_indexes` clashed with the V4 of task 8.3 and became V5.

### How the output was verified
- Full backend suite (about 13k tests) and full mock suite (about 5.8k tests), including `ArchitectureTest` and the domain boundary rules.
- Seeded property tests (at least 100 seeds, no new library) for streaming equal to list parsing, a malformed payload leaving no offers, bounded Chunks, the Cheapest_Rule reference whatever the arrival order, a Provider that does not finish contributing nothing, and the sizing settings failing startup with their name.
- Testcontainers tests against a real Postgres: migrations V3 to V5 on a database with data, no staging rows after ready, abort and `deleteExpired`, and the plan tests of specs 013 and 014 unchanged.
- Slow tests (`-Pslow`): the Mock at 1,000,000 per day, the Backend with `-Xmx512m` against three stub servers streaming 3 x 1M offers, plans and timings on a 1M-offer set, the cleanup of a 1M set, and the `TIMED_OUT` Provider with its staging removed.
- The compose smoke script renders `docker compose config` for the default and each preset, and the default equals the spec 015 values.
- The k6 harness ran at 100k and 1m. The reports in `docs/performance/` give each Target with its verdict next to the Baseline_Run, with the plans and the environment.
- Not verified: sizes beyond the measured profiles, other hardware than the one in the reports, several Backend instances, and any claim about real provider traffic, since all providers are mocks.

## Entry 017: dynamic_fuel_surcharge_blocklist

### Spec

`.kiro/specs/017_dynamic_fuel_surcharge_blocklist/`. A flat EUR 45 fuel surcharge is added to an itinerary when the origin of its first segment is in a blocked country. The blocklist is the property `pricing.fuel-surcharge.blocked-countries` (empty by default) and the amount is `pricing.fuel-surcharge.amount` (45.00). Airport countries come from a classpath file, `reference/airports.csv`, read through the `AirportDirectory` and `BlockedCountries` ports. `FuelSurchargePolicy` lives in `com.ota.domain`. The final price is `round_HALF_UP(Base_Price × (1 + Markup_Percent / 100)) + Surcharge`. The surcharge is stored with each offer (additive Flyway migration) and is not exposed in the API. The decisions are in a new ADR, and `SOLUTION.md` and `ROADMAP.md` were updated.

### Prompts used

- Spec creation: a prompt asking for the spec of the dynamic fuel-surcharge rule requested by revenue management, based on `docs/ASSIGNMENT.md`, `ROADMAP.md` and the pricing and result store specs (007 and 012). It went through requirements, design and tasks, which were reviewed before execution.
- Questions asked during spec creation, and the answers that shaped the rule:
  - Where should the airport countries come from? The answer was a static classpath file in the backend, with no change to the mocks or the providers, since the provider payloads carry no country.
  - Where should the blocklist live? The answer was a configuration property read at startup, behind a port so a later spec can swap it for a table or an endpoint. A change needs a restart.
  - Is the fee marked up, and how often is it charged? The answer was that it is flat, added after the markup, charged once per itinerary, and triggered only by the origin of the first segment.
  - What happens with an unknown origin airport? The answer was a surcharge of 0.00 and one warning per airport code.
  - Which countries should the compose stack block by default? The user chose MAD and BCN, that is `ES`, so `docker-compose.yml` sets `PRICING_FUEL_SURCHARGE_BLOCKED_COUNTRIES` to `ES` by default. The application default stays empty, so only the compose demo shows the surcharge.
- Execution: an orchestrated "run all tasks" prompt on spec 017. The orchestrator dispatched `spec-task-execution` sub-agents following the dependency graph in `tasks.md`.
- Task 8.4 (this entry) was a task prompt that listed the real incidents of the run so that the entry reflects what happened.

### Agents and steering involved

- `spec-task-execution` sub-agents implemented each task and reported back. The orchestrator owned task status and sequencing.
- `.kiro/steering/architecture.md`: the policy and the two ports are in `com.ota.domain` with no framework, file or JSON types. The CSV reader, the property binding and their validation are in `com.ota.infrastructure` and wired at the composition root. `ArchitectureTest` passed unchanged.
- `.kiro/steering/engineering.md`: decimal arithmetic only, small reviewable increments, seeded property tests with no new library, and failing at startup with a message that names the setting.
- `.kiro/steering/spec_convention.md`: spec naming `NNN_short_name`.
- `.kiro/steering/git.md`: work on `main`, commit prefix `017`, no commits unless asked. No commit was made during the run.
- `AGENTS.md`: workspace-only guidance, global agents and steering ignored.

### What the AI got wrong and how it was corrected

- Several agents ran Maven in `backend/` at the same time and shared `target/`, which produced false compile and test failures. This is the same pattern as in entries 003, 014 and 016. It was noticed because the failures disappeared on a re-run with nothing changed, and it was handled by running the Maven-heavy tasks one at a time.
- `CachedSearchEndToEndTest` fails in the full backend suite. It was noted during the run and checked as pre-existing: it is not in the code touched by this spec. It was not fixed here, since it is outside the scope of spec 017, and it is recorded so that a reader does not attribute it to the surcharge.
- Adding `surcharge` to `PricedItinerary` and a policy argument to `SearchFlights` broke the compilation of many existing tests, which build both directly. They were updated mechanically in the same change so that the suite compiles again.

### How the output was verified

- Domain tests: unit tests of `FuelSurchargePolicy` (blocked origin, blocked connection only, blocked destination only, unknown origin, empty blocklist, zero amount, lower-case codes) and `Money.plus`, and seeded property tests that the surcharge is charged if and only if the origin country is blocked, that it depends only on the origin, and that the final price follows the formula and its rounding.
- Reference file and configuration tests: the shipped `airports.csv`, a malformed row, a duplicate code, an invalid country and a missing file, and the two settings (defaults, valid values, normalisation, startup failure that names the property).
- Result store: a Testcontainers test of the new migration and a round trip that keeps the base price, markup, surcharge and final price.
- Use case and API: an integration test through `SearchFlights` with fake providers and a fake directory, and API tests of the 45.00 difference and of the surcharge being absent from the JSON.
- Full backend suite, with `ArchitectureTest` unchanged. The one failure is the pre-existing `CachedSearchEndToEndTest` described above.
- Not verified: the stack by hand with `docker compose up --build` and the `ES` default in a browser, and several backend instances. Cached result sets keep their old prices until their TTL expires, which is the documented trade-off and was not exercised.

## Entry 018: budget_carrier_markup

### Spec

`.kiro/specs/018_budget_carrier_markup/`. Itineraries with a budget carrier are priced with a 12% markup instead of the standard 5%. If any segment of an itinerary is flown by a budget carrier, the budget markup applies to the whole itinerary and replaces the standard one. The carrier type comes from a classpath file, `reference/carriers.csv`, read through the `CarrierDirectory` port. `MarkupPolicy` and `CarrierType` live in `com.ota.domain`, and `SearchFlights` now takes the policy instead of a single `Markup`. The new setting is `pricing.budget-markup-percent` (default 12, `PRICING_BUDGET_MARKUP_PERCENT` in compose). `PricedItinerary`, the store, the API and the frontend are unchanged. The decisions are in ADR 0017, and `SOLUTION.md`, `ROADMAP.md` and `README.md` were updated.

### Prompts used

- Spec creation: a prompt asking for a budget carrier markup rule, based on `docs/ASSIGNMENT.md`, `ROADMAP.md` and spec 017. It went through requirements, design and tasks, which were reviewed before execution.
- Questions asked during spec creation, and the answers that shaped the rule:
  - What happens with a mixed itinerary, with budget and full-service segments? The answer was that any budget segment gives the budget markup, and it replaces the standard one. It is not added to it and not weighted by segment.
  - Where should the carrier type come from? The answer was a classpath carrier file in the backend, with no change to the mocks or the provider payloads, behind a port so it can be replaced later.
  - What happens with an unknown carrier? The answer was that it is not budget, so the standard markup applies, with one warning per carrier code.
- Execution: a "run all tasks" prompt on spec 018. The Kiro orchestrator dispatched `spec-task-execution` sub-agents following the dependency graph in `tasks.md`, with the tasks of one wave running in parallel.
- Task 7.4 (this entry) was a task prompt that listed the real incidents of the run so that the entry reflects what happened.

### Agents and steering involved

- The Kiro run-all-tasks orchestrator owned task status and sequencing. `spec-task-execution` sub-agents implemented each task and reported back, in waves.
- `.kiro/steering/architecture.md`: `CarrierType`, `CarrierDirectory` and `MarkupPolicy` are in `com.ota.domain` with no framework or file types. The CSV adapter and the setting binding are in `com.ota.infrastructure` and wired at the composition root. `ArchitectureTest` passed.
- `.kiro/steering/engineering.md`: decimal arithmetic only, small increments, seeded property tests with at least 100 seeds and no new library, and startup failure that names the setting and the value.
- `.kiro/steering/spec_convention.md`: spec naming `NNN_short_name`.
- `.kiro/steering/git.md`: work on `main`, commit prefix `018`, no commits unless asked.
- `AGENTS.md`: workspace-only guidance, global agents and steering ignored.

### What the AI got wrong and how it was corrected

- Parallel sub-agents ran Maven in `backend/` at the same time and shared `target/`. This caused transient `NoClassDefFoundError` failures and a stale compiled class, which showed as a duplicate-key failure in the store property test. This is the same pattern as in entries 003, 014, 016 and 017. It was noticed because the failures disappeared on a re-run with nothing changed, and it was resolved by rerunning.
- Checkpoint 3 found three failures that were already there before this spec:
  - `LiveSearchFlightsTest` and `LiveItinerariesApiTest` searched 2026-12-12, but `MOCK_START_DATE` had moved to 2026-12-14 in commit 667892e.
  - `CachedSearchEndToEndTest` used a hard-coded `MAD`->`FCO` route that lost its defect after the generator change in commit 2e94707.
  
  The user chose to triage them instead of leaving them. A test-only fix was applied: the fallback date is now 2026-12-14 and the route is `ZRH`->`FCO`. No production code was changed for this.
- Task 4.3 had outdated assumptions about the compose demo (one itinerary per day, date 2026-01-01). The agent checked the real generator and compose settings and found a large catalogue where budget carriers already appear, so no catalogue change or stub was needed. The task notes were updated with the real demo steps.
- After the rule was in place, the `CachedSearchEndToEndTest` expectation had to be updated to 12% for rows with a budget carrier, since it assumed 5% for every row.

### How the output was verified

- Reference file tests: the shipped `carriers.csv`, a malformed row, a duplicate code, an invalid type, a blank name, a bad code and a missing file, plus a seeded property test that the file is accepted or rejected as a whole.
- Domain tests: unit and seeded property tests that the budget markup is chosen if and only if a segment is budget, that the markup depends only on the carrier codes, and that the final price follows the formula, including the pricing table (`IB` 100.00 gives 105.00, `FR` 100.00 gives 112.00, `FR` with a 45.00 surcharge gives 157.00).
- Configuration tests: the defaults (5 and 12), a configured value, and startup failure for `-1`, `100.01` and `abc` that names the setting.
- Use case and API: tests through `SearchFlights` with fake providers and a fake directory, and API tests that `price` is 112.00 for an `FR` itinerary at 100.00, that `maxPrice` filters on the final price, and that the JSON has no markup or surcharge field.
- Result store: a Testcontainers property test that the applied markup of each offer is kept. No migration was added.
- Full backend suite: `mvn test` ran 13613 tests with 0 failures and 1 skipped (`LiveMockProvidersTest`, which is gated by an environment variable), with `ArchitectureTest` passing.
- Not verified yet: the stack by hand with `docker compose up --build` (task 8), where a budget itinerary should show 12% and a full-service one 5%. Also not verified: several backend instances, and cached result sets keeping their old prices until their TTL expires, which is the documented trade-off.
