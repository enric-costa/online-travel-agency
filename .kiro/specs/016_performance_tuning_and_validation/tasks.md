# Implementation Plan: Performance tuning and validation

## Overview

The plan follows the measure, tune, re-measure loop of the roadmap. First the harness, the profiles and a Baseline_Run of the current code. Then the large-volume change in three reviewable steps (streaming parsers, the engine with intakes, the Postgres writer). Then tuning from measurements, the final runs and the documentation. Backend is Java 25 with Spring Boot and Maven. Each step leaves the build green and `docker compose up --build` working with the `small` profile equal to spec 015. Targets and decision rules are in the requirements and the design.

## Tasks

- [x] 1. Add the volume profiles and the benchmark harness
  - [x] 1.1 Add the presets and parametrise compose
    - Replace the `1000000` literals in the three Mock services of `docker-compose.yml` with `${MOCK_ITINERARIES_PER_DAY:-1}` for the minimum and the maximum. Add defaults-empty `MOCK_JAVA_OPTS` and `BACKEND_JAVA_OPTS` (as `JAVA_TOOL_OPTIONS`), container memory limits, and `SEARCH_PROVIDER_TIMEOUT` and `RESULT_STORE_SINGLE_FLIGHT_WAIT` read with the spec 015 defaults. Add `presets/volume-100k.env` and `presets/volume-1m.env` with the Mock heap, the Backend heap (`-Xmx512m` for 1m), the timeouts and the volume. The timeouts of the large presets start high and are fixed in task 8.6.
    - _Requirements: 1.3, 1.4, 1.5, 1.6_
  - [x] 1.2 Add the benchmark harness
    - Add `perf/run.sh <profile>`, the k6 scenarios `cold.js`, `first-page.js`, `keyset.js` and `stampede.js` run from a pinned `grafana/k6` image, `docker stats` sampling to CSV, `perf/sql/explain.sql` with `EXPLAIN (ANALYZE, BUFFERS)` of the page queries of `PostgresResultStore.filteredPageSql`, backend log collection, and the generator of `docs/performance/report-<profile>-<date>.md` (Targets with verdicts, recorded values, environment, phases, plans). Use fixed routes and seeds.
    - _Requirements: 1.1, 1.2, 2.1, 2.2, 2.3, 2.4, 2.7, 9.5, 12.6_
  - [x] 1.3 Log the answer source
    - In `CachedFlightSearch`, log one INFO line per search with `source=store` or `source=live`. Add a unit test that captures the log for a hit and a miss.
    - _Requirements: 2.6_
  - [x] 1.4 Write the compose smoke test
    - A script or test that renders `docker compose config` for the default and for each preset and checks the Mock volume variables, the heap and timeout settings, that no new Mock variable exists, and that the default equals the spec 015 values.
    - _Requirements: 1.3, 1.4, 1.5, 1.6_

- [x] 2. Measure the baseline and the Mock at volume
  - [x] 2.1 Write the slow Mock tests
    - Tagged `slow`, excluded from the default run with the mechanism used for `spike`. A Mock at 1,000,000 per day returns only the itineraries of the searched date and route, and answers without an `OutOfMemoryError` with the heap of the 1m preset.
    - _Requirements: 3.1, 3.2_
  - [x] 2.2 Run the Baseline_Run
    - Run the harness on the unchanged Backend at 100k and at 1M per Provider and commit the two reports. Record miss time, memory and the failure mode if any (an out-of-memory error or a timeout is a valid baseline).
    - _Requirements: 11.1, 11.2_
  - [x] 2.3 Stream the Mock response if the baseline requires it
    - Only if the baseline shows the Mock cannot serve 1M within a reasonable heap, change `JsonFlightWriter`, the XML writer and the CSV writer to write to the response `OutputStream` with an identical payload, and add a test that the bytes equal the previous output for generated catalogues. Otherwise record in the report that it was not needed and why.
    - _Requirements: 3.2_

- [x] 3. Checkpoint: baseline
  - Ensure the existing tests pass and the two baseline reports are committed. Ask the user if questions arise.

- [x] 4. Parse provider responses incrementally
  - [x] 4.1 Add streaming parse to the three parsers
    - Add `parse(InputStream, Consumer<ProviderOffer>)` to `ProviderPayloadParser`. Alpha uses the Jackson token stream and builds one `JsonNode` per array element. Beta keeps the StAX reader over the stream and emits at each closing offer element. Gamma reads line by line. Keep `parse(String)` as a collecting wrapper and keep the error messages and paths of spec 002 through `ParsingSupport`.
    - _Requirements: 4.1, 4.2, 4.3, 4.4_
  - [x] 4.2 Stream the HTTP read in `HttpFlightProvider`
    - Read the body with `RestClient.exchange` and pass the `InputStream` to the parser. Keep the mapping of non-2xx and I/O errors to `ProviderCommunicationException` and of parse errors to `ProviderParsingException`. Close the stream when the call is cancelled. Implement `FlightProvider.stream` here and `search` as a collecting call. Remove the search method from `ProviderHttpApi` if it becomes unused and amend the text of ADR 0003 in task 10.1.
    - _Requirements: 4.1, 4.5, 4.6_
  - [x] 4.3 Write property test for streaming equals list parsing
    - Seeded generated offers, one test per format, comparing the stream parse with the list parse.
    - **Property 1: Streaming parse equals list parse**
    - **Validates: Requirements 4.2**
  - [x] 4.4 Write parser and HTTP examples
    - The first offer reaches the consumer before the reader is exhausted, an empty body and a truncated body fail with `ProviderParsingException`, HTTP error statuses and a refused connection give `ProviderCommunicationException`, a cancelled call closes the response.
    - _Requirements: 4.1, 4.4, 4.5, 4.6_

- [x] 5. Add the intakes and the streaming engine to the domain
  - [x] 5.1 Add the ports and the in-memory intake
    - Add `OfferIntake`, `StoredOfferIntake`, `ResultSetWriter` and `InMemoryLimitExceededException` in `com.ota.domain`, add `ResultStore.begin(SearchKey, Instant)` and `FlightProvider.stream` as a default method. Implement the in-memory intake with the shared limit counter, and implement `begin` in the test fakes.
    - _Requirements: 5.1, 5.8, 5.10, 12.4_
  - [x] 5.2 Refactor `SearchFlights` onto one engine
    - One private engine runs the providers on virtual threads with the shared deadline, validates each offer, passes it to the intake, and calls `commit()` on success and `discard()` on failure, timeout and interrupt. `search(FlightSearch)` uses the in-memory intakes and returns the same `AggregatedResult` as before. Add `searchInto(FlightSearch, ResultSetWriter)` that prices each offer with the markup and returns the provider outcomes. Add `search.max-in-memory-offers` to `SearchProperties` and `application.yml` with validation.
    - _Requirements: 5.1, 5.3, 5.10, 10.1, 10.2, 12.2_
  - [x] 5.3 Use the writer in `CachedFlightSearch`
    - On a miss: re-check the store, try `begin` (on failure log and run the in-memory live search), run `searchInto`, `abort()` on a Total_Failure and return the failure outcome for the stale path, otherwise `complete(...)` and return `FlightOutcome.Stored`. A failure after `begin` calls `abort()` and throws `PageUnavailableException`. The first Page after a miss is read from the store.
    - _Requirements: 5.4, 5.5, 5.6, 5.8, 5.9, 5.11, 10.5_
  - [x] 5.4 Write property test for a malformed payload leaving no offers
    - Valid payloads with one injected defect at a random position, through the engine with a recording intake.
    - **Property 2: A malformed payload leaves no offers from its Provider**
    - **Validates: Requirements 4.3**
  - [x] 5.5 Write engine and decorator examples with fakes
    - Commit and discard per outcome, a slow Provider passing the deadline after writing some offers is discarded and reported `TIMED_OUT`, `begin` failure falls back to the in-memory result, a failure after the first Chunk aborts and answers `PageUnavailableException`, the In_Memory_Limit boundary (at the limit passes, one over fails that Provider only), the first Page of a miss comes from `readPage`, the stale path of spec 015 and the Follower wait are unchanged, and the existing `SearchFlights` and `CachedFlightSearch` tests still pass.
    - _Requirements: 5.4, 5.6, 5.8, 5.9, 5.10, 5.11, 10.1, 10.2, 10.5, 12.1, 12.2_

- [x] 6. Add the Postgres writer
  - [x] 6.1 Add the migration and the writer
    - Add `V3__streaming_staging.sql` with `offer_staging`. Implement `PostgresResultSetWriter`: `begin` inserts the building set with its expiry, the intake buffers up to Chunk_Size rows and writes them in one transaction per Chunk, `complete` runs the set-based statements of the design in one transaction (deduplicate on the Cheapest_Rule order, carrier rows, provider statuses, ready, delete staging), `abort` deletes the set. Reimplement `save(ResultSet)` on top of the writer.
    - _Requirements: 5.1, 5.2, 5.3, 5.4, 5.5, 6.1, 6.4, 6.5, 6.6_
  - [x] 6.2 Add the sizing settings
    - Add `chunkSize` and `database.poolSize` to `ResultStoreProperties` and `application.yml`, validate them in `ResultStoreConfiguration` with the names `result-store.chunk-size` and `result-store.database.pool-size`, pass them to the writer and to Hikari, and add the variables to `docker-compose.yml`.
    - _Requirements: 6.3, 9.1, 9.2_
  - [x] 6.3 Write property test for bounded Chunks
    - Random offer counts and Chunk_Size, with a statement-recording data source.
    - **Property 3: Chunks are bounded**
    - **Validates: Requirements 5.1, 6.1**
  - [x] 6.4 Write property test for the Cheapest_Rule reference
    - Random offers from three Providers with colliding itineraries, random arrival interleavings and Chunk_Size, compared with `CheapestOffers.select` plus the markup.
    - **Property 4: The stored set equals the Cheapest_Rule reference, whatever the arrival order**
    - **Validates: Requirements 5.2, 5.4**
  - [x] 6.5 Write property test for Providers that do not finish
    - Random commit, discard and abort points per Provider, then complete and compare with the reference over the committed Providers, and assert that no staging rows remain.
    - **Property 5: A Provider that does not finish contributes nothing**
    - **Validates: Requirements 5.3, 10.2**
  - [x] 6.6 Write property test for the sizing settings
    - Missing, zero and negative values for both settings.
    - **Property 6: Invalid sizing settings fail startup with their name**
    - **Validates: Requirements 6.3, 9.2**
  - [x] 6.7 Write adapter integration tests
    - Testcontainers: a Total_Failure leaves no set and no staging rows, staging is empty after ready, an abandoned building set and its staging rows are removed by `deleteExpired`, the V3 migration applies to a V2 database with data and keeps it readable, the enabled context wires the settings, the existing plan tests of specs 013 and 014 pass unchanged, and the Search_API responses of the end-to-end tests of spec 015 are unchanged.
    - _Requirements: 5.5, 6.4, 6.5, 6.6, 8.3, 8.4, 9.1, 12.1, 12.3_
  - [x] 6.8 Log the phases of a miss
    - Log the miss line with the Search_Key, offers received per Provider, offers stored and the duration of the fetch and staging, deduplication and ready, and first Page phases. Add a test that captures it.
    - _Requirements: 2.5_

- [x] 7. Checkpoint: backend
  - Run the backend tests, including ArchUnit. Ensure all tests pass and ask the user if questions arise.

- [x] 8. Tune from measurements
  - [x] 8.1 Run the streaming Backend and prove the memory bound
    - Run the harness at 100k and 1M. Add the slow integration test that starts the Backend with `-Xmx512m` against three Mocks at the 1m profile and completes a cold search. Record miss time by phase and peak memory, and fix the first bottleneck the data shows, with before and after numbers.
    - _Requirements: 5.7, 10.3, 11.2_
  - [x] 8.2 Check plans and statistics at 1M
    - Add the slow test on a 1M-offer set: first Page and filtered keyset Page use the intended index with no sort step, timings are recorded, and the first read after `complete` has the intended plan. If it does not, add `analyze` after ready, or a statistics setting, and record before and after. Record every query pattern with its plan and timing.
    - _Requirements: 7.1, 7.2, 7.3, 7.4, 7.5_
  - [x] 8.3 Tune the bulk write
    - Measure the write of 1M offers and apply, one at a time and only when the numbers gain, Chunk_Size, unlogged staging, `work_mem` for the ready transaction, and the staging index of the design. Record before and after for each.
    - _Requirements: 6.2, 6.4_
  - [x] 8.4 Review the indexes
    - For each index of the design table, record the query that uses it and its write cost. Drop the ones that do not pay off in `V4__drop_unused_indexes.sql`, with the write time before and after, a test that the index is gone, and the plan tests unchanged.
    - _Requirements: 8.1, 8.2, 8.3, 8.4_
  - [x] 8.5 Size the pool and evaluate cleanup
    - Run concurrent cold searches with at least two `pool-size` values and set the default from the result. Measure the cleanup of an expired 1M set, the read p95 on another set while it runs, and apply the partitioning decision rule of the design. Add the slow test that the cleanup removes a 1M set and all its rows.
    - _Requirements: 9.3, 9.4, 9.5, 9.6_
  - [x] 8.6 Set the timeouts of the large profiles
    - Set `SEARCH_PROVIDER_TIMEOUT` and `RESULT_STORE_SINGLE_FLIGHT_WAIT` in the 100k and 1m presets above the measured miss time, and record the phases that the Provider_Timeout does not cover. Add the example test that a Provider past the deadline is reported `TIMED_OUT` with its staging rows removed.
    - _Requirements: 10.1, 10.2, 10.3, 10.4_

- [x] 9. Validate at volume
  - [x] 9.1 Run the final validation
    - Run the harness at 100k and at 1M and commit the two reports with the Baseline_Run side by side. State each Target with its verdict, the recorded values, the cause and the decision for any Target not met, and the list of limits of the measurements.
    - _Requirements: 1.1, 1.2, 11.1, 11.2, 11.3, 11.4, 11.5_

- [x] 10. Document
  - [x] 10.1 Write the ADRs
    - Add `docs/adr/0014-large-volume-miss-path.md` and register it in `docs/adr/README.md`: streaming, staging and set-based deduplication, alternatives rejected (in-memory with a larger heap, dedupe by upsert, provider-side paging), failure behaviour, partitioning decision with numbers. Add the measured numbers to ADR 0009 and the streaming amendment to ADR 0003.
    - _Requirements: 13.1, 13.2_
  - [x] 10.2 Update `SOLUTION.md` and the README
    - Replace assumption A-15, add the performance and scalability section (large-volume handling, indexing, query plans, cleanup, tuning results, numbers, environment, timeout relation and limits, no claim beyond the measured profiles), and document how to start each profile and run the harness in the README.
    - _Requirements: 10.6, 11.3, 11.4, 13.3, 13.4_
  - [x] 10.3 Add the `docs/AI_WORKFLOW.md` entry
    - Prompts, agents and steering, what the AI got wrong and how it was corrected, and how the output was verified.
    - _Requirements: 13.5_

## Notes

- Property tests follow the project's seeded JUnit pattern with at least 100 seeds. No new test library or runtime dependency is added.
- The Baseline_Run must be taken before task 4 changes the Backend.
- Slow tests are tagged `slow` and excluded from the default run. The numeric Targets are judged by the harness on the compose stack.
- Commits use the prefix `016`, and only when the user asks.

## Task Dependency Graph

```json
{
"waves": [
  { "id": 0, "tasks": ["1.1", "1.3"] },
  { "id": 1, "tasks": ["1.2", "1.4", "2.1"] },
  { "id": 2, "tasks": ["2.2"] },
  { "id": 3, "tasks": ["2.3"] },
  { "id": 4, "tasks": ["3"] },
  { "id": 5, "tasks": ["4.1", "5.1"] },
  { "id": 6, "tasks": ["4.2", "4.3", "5.2", "6.1"] },
  { "id": 7, "tasks": ["4.4", "5.3", "5.4", "6.2", "6.3", "6.4", "6.5", "6.7"] },
  { "id": 8, "tasks": ["5.5", "6.6", "6.8"] },
  { "id": 9, "tasks": ["7"] },
  { "id": 10, "tasks": ["8.1"] },
  { "id": 11, "tasks": ["8.2", "8.3", "8.6"] },
  { "id": 12, "tasks": ["8.4", "8.5"] },
  { "id": 13, "tasks": ["9.1"] },
  { "id": 14, "tasks": ["10.1", "10.2", "10.3"] }
]
}
```
