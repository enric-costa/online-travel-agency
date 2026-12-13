# Requirements Document

## Introduction

Specs 012 to 015 made the Backend serve searches from a Postgres Result_Store. They were built and tested at small volumes. The assignment asks for up to 1,000,000 itineraries per Provider, so up to 3,000,000 raw offers on one Miss_Path. Today the Miss_Path reads each Provider response into a `String`, parses it into a list, validates and deduplicates in memory, and then saves the whole set (A-15, and the "write volume per miss" risk of ADR 0009). That cannot work in a bounded heap at 1M per Provider.

Spec 016 is one measure, tune, re-measure loop:

1. A repeatable benchmark harness and the agreed Targets, before any tuning.
2. A baseline run of the current code at 100k and 1M.
3. Large-volume work on the Miss_Path: incremental parsing, streaming write to the Result_Store, set-based deduplication in Postgres, and bounded memory.
4. Tuning from measurements: query plans, indexes, bulk writes, pool size and cleanup.
5. Validation runs at 100k and 1M with before and after numbers and an honest list of limits.

Targets agreed with the author (laptop-bound compose stack, 1M offers per Provider):

- First Page from a stored 1M-offer Result_Set: p95 at most 200 ms.
- Filtered keyset Page from a stored 1M-offer Result_Set: p95 at most 300 ms.
- Backend heap on a 1M-per-Provider Miss_Path: at most 512 MB, with no `OutOfMemoryError`.
- Miss time at 1M per Provider and cleanup time of an expired 1M Result_Set: measured and recorded, not gated.

Decisions recorded here and written into ADR 0014:

- **Streaming ingestion, set-based deduplication.** Each Provider streams its offers into Postgres staging rows in chunks. When all Providers have finished, one SQL statement keeps the cheapest offer per itinerary and makes the Result_Set ready. The Backend never holds more than one chunk per Provider.
- **One engine, two collectors.** The live search keeps one orchestration (deadline, validation, markup). The in-memory collector keeps today's behaviour for the disabled store and small volumes. The store collector streams to Postgres.
- **A Provider that does not finish contributes nothing.** Its staged rows are excluded and removed, whatever the point of failure.
- **The answer after a miss is read from the store.** The Backend no longer keeps the live result in memory on the store path, so the first Page of a miss is read like a hit.
- **No new product features, no technology switch.** No new runtime dependency. Partitioning is adopted only if the measurements pass the decision rule in the design.

Out of scope: new product features, new filters, sorting or API fields, sharding, a second store, distributed processing, provider-side paging (unless the measurements prove streaming is not enough, then it is recorded in an ADR), multi-instance load tests, and capacity claims beyond what was measured.

## Glossary

- **Backend**: The Java service that exposes the Search_API.
- **Search_API**: The `GET /api/itineraries` endpoint of the Backend.
- **Provider**: One of the three GDS mocks (Alpha, Beta, Gamma) queried by the Backend.
- **Mock**: The simulated Provider service in `mock/`, configured through the volume variables of spec 005.
- **Offer**: One priced option of a Provider for an itinerary.
- **Itinerary_Id**: The text form of the Itinerary_Key of spec 007, used as the identity of an itinerary.
- **Miss_Path**: The flow that runs when no ready Result_Set exists for a Search_Key: fetch, parse, validate, mark up, deduplicate and store.
- **Hit_Path**: The flow that answers a search from a ready Result_Set without calling the Providers.
- **Result_Set**: The stored, immutable outcome of one aggregation, identified by an id and by its Search_Key.
- **Result_Store**: The Postgres-backed store of Result_Sets, reached through the Result_Store_Port.
- **Result_Store_Port**: The domain interface of the Result_Store.
- **Postgres_Adapter**: The infrastructure implementation of the Result_Store_Port.
- **Staging_Rows**: Rows of one building Result_Set that hold the offers received from one Provider before deduplication.
- **Offer_Intake**: The domain object that receives the offers of one Provider on the Miss_Path and either commits or discards them.
- **Streaming_Parser**: A payload parser that hands each Offer to a consumer as it is read, without building the full list.
- **Cheapest_Rule**: The rule of spec 007 that keeps, per Itinerary_Id, the Offer with the lowest base price, ties going to the lowest ProviderId in declaration order, and on a full tie the Offer received first.
- **Chunk**: A bounded group of offers (at most Chunk_Size) written to the Result_Store in one batch.
- **Chunk_Size**: The configurable maximum number of Offers in a Chunk.
- **Volume_Profile**: A named set of compose settings for the Mocks and the Backend: `small` (1 itinerary per day), `100k` (100,000) and `1m` (1,000,000).
- **Target**: A numeric performance goal listed in the Introduction.
- **Memory_Bound**: The Backend heap limit of 512 MB used on the 1m Volume_Profile.
- **Provider_Timeout**: The shared search deadline of spec 003 and 010 (`search.provider-timeout`).
- **Single_Flight_Wait**: The bound on a Follower's wait of spec 015 (`result-store.single-flight-wait`).
- **Benchmark_Harness**: The scripts that drive the compose stack with defined search patterns and collect measurements.
- **Benchmark_Report**: The generated document with the measurements of one harness run and its environment.
- **Baseline_Run**: A harness run on the code as it was before the large-volume work.
- **Cleanup_Job**: The scheduled job of spec 012 that deletes expired Result_Sets.
- **In_Memory_Limit**: The maximum number of Offers the in-memory collector accepts in one search (`search.max-in-memory-offers`).
- **Pool_Size**: The maximum size of the Result_Store connection pool (`result-store.database.pool-size`).

## Requirements

### Requirement 1: Targets and volume profiles

**User Story:** As the author, I want the Targets and the volume profiles fixed before any tuning, so that the results are judged against numbers agreed up front.

#### Acceptance Criteria

1. THE Benchmark_Report SHALL state each Target next to its measured value and a pass or fail verdict.
2. THE Benchmark_Report SHALL list the miss time at 1M per Provider and the cleanup time of an expired 1M Result_Set as recorded values without a verdict.
3. WHERE a Volume_Profile is selected, THE compose stack SHALL configure each Mock with that profile's itinerary count through `MOCK_MIN_ITINERARIES_PER_DAY` and `MOCK_MAX_ITINERARIES_PER_DAY` and SHALL add no new Mock variable.
4. WHERE the `100k` or `1m` Volume_Profile is selected, THE compose stack SHALL set the Provider_Timeout, the Single_Flight_Wait, the Mock heap and the Backend heap for that profile.
5. WHERE the `1m` Volume_Profile is selected, THE compose stack SHALL set the Backend heap limit to the Memory_Bound.
6. WHEN no Volume_Profile is selected, THE compose stack SHALL start the `small` profile with the same settings as spec 015.

### Requirement 2: Benchmark harness and report

**User Story:** As the author, I want one repeatable command that measures the stack, so that every claim about performance comes from a run I can repeat.

#### Acceptance Criteria

1. WHEN the Benchmark_Harness runs against the compose stack, THE Benchmark_Harness SHALL produce a Benchmark_Report with p50, p95 and p99 search latency per search pattern, cache hit rate, miss time, persistence read and write timings and resource use.
2. THE Benchmark_Harness SHALL run these search patterns: a cold search, repeated first-Page searches on the stored set, a filtered keyset traversal, and concurrent identical cold searches.
3. THE Benchmark_Harness SHALL use fixed seeds and fixed routes, so that two runs on the same stack send the same requests.
4. THE Benchmark_Report SHALL describe the environment: CPU, memory, Docker resource limits, component versions, the Volume_Profile and the date.
5. WHEN a Miss_Path finishes, THE Backend SHALL log one line with the Search_Key, the number of offers received per Provider, the number of offers stored and the duration of each phase: fetch and parse, staging, deduplication and ready.
6. WHEN a search is answered, THE Backend SHALL log whether it was served from the Result_Store or from a Miss_Path, so that the cache hit rate can be computed from the logs.
7. THE Benchmark_Harness SHALL record the plan and execution time of each page query on the stored set through `EXPLAIN (ANALYZE, BUFFERS)`.

### Requirement 3: Mock subset at volume

**User Story:** As a developer, I want a Mock at 1M itineraries per day to return only the itineraries of the searched route and date, so that the volume tests measure real matching sets.

#### Acceptance Criteria

1. WHEN a Mock configured with 1,000,000 itineraries per day is searched for a date and route, THE Mock SHALL return only the itineraries of that date and route.
2. WHERE the `1m` Volume_Profile is selected, THE Mock SHALL answer a search without an `OutOfMemoryError` with the heap set by the profile.

### Requirement 4: Incremental parsing

**User Story:** As a developer, I want provider responses parsed as they are read, so that the Backend never needs the whole body or the whole offer list in memory.

#### Acceptance Criteria

1. WHEN a Provider response is received, THE HTTP_Provider SHALL read the body as a stream and pass each Offer to the Offer_Intake as soon as it is parsed.
2. THE Streaming_Parser SHALL pass the same Offers in the same order as the list parser of spec 002 for every valid payload of every format.
3. IF any part of a payload is malformed, THEN THE Streaming_Parser SHALL throw `ProviderParsingException` and THE Offer_Intake SHALL discard every Offer it received from that Provider.
4. IF the payload is empty, THEN THE Streaming_Parser SHALL throw `ProviderParsingException`.
5. IF a Provider answers with an error status or cannot be reached, THEN THE HTTP_Provider SHALL throw `ProviderCommunicationException`.
6. WHEN the shared deadline cancels a Provider call, THE HTTP_Provider SHALL stop reading and close the response.

### Requirement 5: Streaming aggregation with bounded memory

**User Story:** As a user, I want a search at 1M offers per Provider to complete, so that the system meets the volume target of the assignment without exhausting memory.

#### Acceptance Criteria

1. WHILE the Result_Store is enabled, WHEN a Miss_Path runs, THE Backend SHALL validate each Offer, mark it up and write it to the Result_Store in Chunks, holding at most one Chunk per Provider in memory.
2. WHEN every Provider has finished, THE Result_Store SHALL keep one Offer per Itinerary_Id according to the Cheapest_Rule, whatever the order in which the Providers delivered their Offers.
3. IF a Provider fails, times out or is cancelled after some of its Offers were written, THEN THE Backend SHALL exclude all Offers of that Provider from the Result_Set and remove its Staging_Rows.
4. WHEN the aggregation is not a Total_Failure, THE Backend SHALL make the Result_Set ready with the same offers, prices, provider statuses, partial flag and expiry that spec 015 produced for the same inputs.
5. IF the aggregation is a Total_Failure, THEN THE Backend SHALL store no Result_Set and SHALL remove all its Staging_Rows.
6. WHEN a Miss_Path stores a Result_Set, THE Backend SHALL answer the first Page by reading it from the Result_Store.
7. WHILE a Miss_Path runs at 1M Offers per Provider with the heap limited to the Memory_Bound, THE Backend SHALL complete the search without an `OutOfMemoryError`.
8. IF the Result_Store cannot start a Result_Set on a Miss_Path, THEN THE Backend SHALL answer from the in-memory collector as in spec 012.
9. IF the Result_Store fails after the first Chunk was written, THEN THE Backend SHALL remove the incomplete Result_Set and answer 503 `SEARCH_UNAVAILABLE`.
10. WHILE the in-memory collector is in use, IF the number of Offers received in one search exceeds the In_Memory_Limit, THEN THE Backend SHALL fail the Provider that exceeded it, with the status `FAILED`, and SHALL log the limit.
11. WHEN a Total_Failure occurs with the Result_Store enabled, THE Backend SHALL apply the stale policy of spec 015 unchanged.

### Requirement 6: Bulk writes

**User Story:** As an operator, I want large writes to be fast and bounded, so that a miss at 1M offers completes in a time that I can measure and explain.

#### Acceptance Criteria

1. THE Postgres_Adapter SHALL write Staging_Rows in batches of at most Chunk_Size rows, one transaction per Chunk.
2. THE Benchmark_Report SHALL record the write time of 1M Offers before and after each tuning step applied to bulk writes.
3. IF the Chunk_Size setting is not a positive integer, THEN THE Backend SHALL fail at startup with a message naming `result-store.chunk-size`.
4. WHEN the Result_Set is made ready, THE Postgres_Adapter SHALL write the deduplicated offers and their carrier rows in one set-based statement per table, not row by row.
5. WHEN a Result_Set is made ready, THE Postgres_Adapter SHALL remove its Staging_Rows.
6. IF a building Result_Set is abandoned, THEN THE Cleanup_Job SHALL remove it and its Staging_Rows after it expires.

### Requirement 7: Read path at volume

**User Story:** As a user, I want the first Page and the next Pages of a large stored result to come back quickly, so that a search stays responsive at 1M offers.

#### Acceptance Criteria

1. WHILE a Result_Set of 1M Offers is stored, WHEN the first Page is read from it, THE Backend SHALL answer with a p95 of at most 200 ms.
2. WHILE a Result_Set of 1M Offers is stored, WHEN a filtered keyset Page is read from it, THE Backend SHALL answer with a p95 of at most 300 ms.
3. WHEN a Result_Set is made ready, THE Postgres_Adapter SHALL leave the table statistics in a state that gives each page query its intended plan without waiting for a background job.
4. WHEN a filtered keyset page query runs on a 1M-row Result_Set, THE Postgres_Adapter SHALL use the index recorded for that query shape in the design, with no sort step.
5. THE Benchmark_Report SHALL list the query patterns observed (key lookup, first Page, filtered keyset Page, bulk insert, deduplication and cleanup) with the execution plan and timing of each.

### Requirement 8: Index review

**User Story:** As a maintainer, I want every index to be justified by a measured query, so that writes do not pay for indexes that reads never use.

#### Acceptance Criteria

1. THE Postgres_Adapter schema SHALL contain only indexes and constraints that a recorded query pattern uses or that enforce a key.
2. IF an index does not improve a recorded query plan, THEN a Flyway migration SHALL drop it and THE Benchmark_Report SHALL record the write time before and after.
3. WHEN an index is dropped or added, THE existing plan tests of specs 013 and 014 SHALL pass without change to their expected plans.
4. THE migration of this spec SHALL apply to a database at the schema of spec 015 and keep the stored data readable.

### Requirement 9: Connection pool and cleanup

**User Story:** As an operator, I want the pool and the cleanup sized from measurements, so that large writes and reads do not starve each other.

#### Acceptance Criteria

1. THE Backend SHALL read Pool_Size from `result-store.database.pool-size`, with a default equal to the current pool size.
2. IF Pool_Size is not a positive integer, THEN THE Backend SHALL fail at startup with a message naming `result-store.database.pool-size`.
3. THE Benchmark_Report SHALL record the miss time and the read latency of concurrent searches for at least two Pool_Size values.
4. WHEN the Cleanup_Job deletes an expired Result_Set of 1M Offers, THE Cleanup_Job SHALL remove the Result_Set and all its rows, and THE Benchmark_Report SHALL record the duration.
5. WHILE the Cleanup_Job deletes an expired 1M Result_Set, THE Benchmark_Harness SHALL record the p95 of Page reads on another stored Result_Set.
6. THE ADR SHALL state the decision on partitioning by creation time, with the measured numbers and the decision rule of the design.

### Requirement 10: Timeouts at volume

**User Story:** As an operator, I want to know how the provider deadline and the single-flight wait behave when a miss takes a long time, so that I can set them for large profiles.

#### Acceptance Criteria

1. THE Provider_Timeout SHALL bound, for each Provider, the time from the start of the search to the end of its last Offer written to the Result_Store.
2. WHEN a Provider passes the shared deadline, THE Backend SHALL cancel its call, remove its Staging_Rows and report it `TIMED_OUT`.
3. THE Benchmark_Report SHALL record the miss time split by phase at 100k and 1M, so that it shows which phase is not covered by the Provider_Timeout.
4. WHERE the `100k` or `1m` Volume_Profile is selected, THE compose stack SHALL set the Provider_Timeout and the Single_Flight_Wait above the miss time recorded in the Baseline_Run or the first tuned run, whichever is higher.
5. WHEN the Single_Flight_Wait elapses before a Leader finishes, THE Backend SHALL answer a Follower as in spec 015.
6. THE `SOLUTION.md` section on performance SHALL state how the Provider_Timeout, the Single_Flight_Wait and the miss time relate at each profile.

### Requirement 11: Validation runs and limits

**User Story:** As the author, I want evidence at 100k and 1M with before and after numbers, so that the report states what was measured and what was not.

#### Acceptance Criteria

1. THE Benchmark_Report SHALL contain a Baseline_Run and a final run at 100k and at 1M per Provider.
2. WHEN a bottleneck is fixed, THE Benchmark_Report SHALL record the metric before and after the fix, with the run that produced each number.
3. THE `SOLUTION.md` section on performance SHALL list the limits of the measurements: single laptop, single Backend instance, Docker resource limits, mock latency and data shape.
4. THE `SOLUTION.md` section on performance SHALL make no capacity claim beyond the profiles that were measured.
5. IF a Target is not met, THEN THE Benchmark_Report SHALL state the measured value, the cause found and the decision taken.

### Requirement 12: Non-regression

**User Story:** As a maintainer, I want the new path to leave the earlier behaviour unchanged at small volumes, so that no earlier spec is weakened.

#### Acceptance Criteria

1. WHEN the `small` Volume_Profile runs, THE Backend SHALL return the same Search_API responses as spec 015 for the same Provider data.
2. WHILE the Result_Store is disabled, THE Backend SHALL answer searches through the in-memory collector with the behaviour of spec 015.
3. THE Search_API contract (parameters, response fields, error codes and Cursors) SHALL stay unchanged.
4. THE domain package SHALL depend on no infrastructure package, as checked by the existing architecture tests.
5. THE Backend SHALL add no runtime dependency.
6. THE Benchmark_Harness SHALL use a container image with a pinned version for any load-test tool.

### Requirement 13: Documentation

**User Story:** As a reviewer, I want the decisions, the numbers and the AI-assisted process written down, so that I can follow and check them.

#### Acceptance Criteria

1. THE `docs/adr/0014-large-volume-miss-path.md` file SHALL record the streaming, staging and set-based deduplication decision, the alternatives rejected, the failure behaviour and the partitioning decision.
2. THE `docs/adr/0009-result-store.md` file SHALL receive the measured Postgres numbers.
3. THE `SOLUTION.md` file SHALL replace assumption A-15 with the streaming decision and SHALL add the performance and scalability section.
4. THE `README.md` file SHALL document how to start each Volume_Profile and how to run the Benchmark_Harness.
5. THE `docs/AI_WORKFLOW.md` file SHALL receive an entry for this spec with the prompts, what the AI got wrong and how the output was verified.
