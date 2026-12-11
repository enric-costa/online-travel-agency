# Implementation Plan: 003_concurrent_aggregation

## Overview

Implement the `SearchFlights` domain use case with graceful degradation, wire it at the composition root, and record the concurrency decision (`CompletableFuture` versus virtual threads) in an ADR backed by a spike. Language: Java 25, Maven, JUnit 5. Property tests follow the project convention of seeded `@ParameterizedTest` with at least 100 seeds.

## Tasks

- [x] 1. Add the domain result types
  - [x] 1.1 Create `AggregatedResult`, `ProviderOutcome` (with the `Status` enum) and `SearchInterruptedException` in `com.ota.domain`
    - Records hold immutable copies, reject nulls and negative elapsed time, and carry no exception or message
    - _Requirements: 2.7, 3.7_
  - [x] 1.2 Write unit tests for the type invariants
    - Cover null rejection, immutable lists and negative elapsed time
    - _Requirements: 2.7, 3.7_

- [x] 2. Run the concurrency spike and write the ADR
  - [x] 2.1 Create test-only `FakeFlightProvider` support in `com.ota.domain`
    - Behaviours: return offers after a delay, throw a given exception, block until interrupted; records invocation count and the search received
    - _Requirements: 4.3, 5.3_
  - [x] 2.2 Create the spike harness in test scope, excluded from the default suite
    - Implement a `CompletableFuture` strategy on a bounded platform pool and a virtual-thread strategy behind a test-only interface
    - Workload A: 3 providers at 200 ms, 50 repetitions, median and p95
    - Workload B: 500 concurrent searches, total time and peak platform thread count
    - Workload C: one provider blocks forever, time to return and busy pool threads afterwards
    - _Requirements: 6.1, 6.5_
  - [x] 2.3 Verify on the project JDK that `StructuredTaskScope` is a preview API, then run the spike and keep the results
    - _Requirements: 6.2, 6.5, 6.6_
  - [x] 2.4 Write `docs/adr/0004-concurrency-model.md` from the ADR template and add it to the ADR index
    - Compare `CompletableFuture`, virtual threads and structured concurrency on the criteria of requirement 6.3
    - Include the spike results, what they do and do not prove, the decision, rejected alternatives with reasons, the known unbounded-concurrency limit and the conditions to revisit
    - If the spike contradicts the virtual-thread choice, record it and adjust task 3.1 and the design before continuing
    - _Requirements: 6.1, 6.2, 6.3, 6.4, 6.5, 6.6, 6.7, 6.8, 9.3_

- [x] 3. Implement `SearchFlights`
  - [x] 3.1 Implement `SearchFlights` in `com.ota.domain` with the chosen executor strategy
    - Constructor rejects an empty or duplicate provider list and a non-positive timeout
    - Submit one call per provider, use one shared deadline, and isolate failure, timeout and unexpected exceptions per provider
    - Cancel timed-out calls, log each failure or timeout with provider id, outcome, elapsed time and cause through `System.Logger`
    - On interruption cancel all calls, restore the interrupt flag and throw `SearchInterruptedException`
    - _Requirements: 1.1, 1.2, 1.4, 1.5, 2.1, 2.2, 2.3, 2.4, 2.5, 2.6, 2.7, 3.1, 3.2, 3.3, 3.4, 3.5, 3.6, 3.7, 3.8, 3.9, 4.2, 4.3, 4.4, 5.1_
  - [x] 3.2 Write property test for exactly-once invocation
    - **Property 1: Each provider is invoked exactly once with the same search**
    - **Validates: Requirements 1.1, 1.5**
  - [x] 3.3 Write property test for offers content and order
    - **Property 2: Offers are the healthy providers' offers, unchanged, in configured order**
    - **Validates: Requirements 2.1, 2.2, 2.3, 2.4, 2.5, 3.1, 3.2, 3.3**
  - [x] 3.4 Write property test for outcomes
    - **Property 3: One outcome per provider, matching what the provider did**
    - **Validates: Requirements 1.4, 2.7, 3.2, 3.5, 3.8**
  - [x] 3.5 Write property test for concurrent search isolation
    - **Property 4: Concurrent searches do not affect each other**
    - **Validates: Requirements 7.3**
  - [x] 3.6 Write example tests for timing, timeout, logging, interruption, load and edge cases
    - All calls start before any is released (latch); three delayed providers finish near one delay; a blocked provider is interrupted and the search returns near the timeout with the others' offers
    - Log record contains provider id, outcome, elapsed time and cause; result contains no cause
    - Interrupted caller: calls cancelled, interrupt flag kept, `SearchInterruptedException` thrown
    - 100 concurrent searches with 200 ms fakes complete without errors; every provider empty returns an empty result; constructor validation
    - _Requirements: 1.2, 1.3, 2.6, 3.4, 3.6, 3.7, 3.9, 4.2, 4.3, 4.4, 7.1, 7.2_

- [x] 4. Wire the use case at the composition root
  - [x] 4.1 Add `SearchProperties` and `SearchConfiguration` in `com.ota.infrastructure.search` and the `search.provider-timeout` setting (default `PT6S`) in `application.yml`
    - Create the named virtual-thread executor with `destroyMethod = "close"`
    - Sort providers by `ProviderId`, and fail startup with a message naming `search.provider-timeout` when it is not positive
    - _Requirements: 4.1, 4.5, 5.2, 5.5, 8.3_
  - [x] 4.2 Give the provider `RestClient` connect and read timeouts from `search.provider-timeout` in `ProvidersConfiguration`
    - Update existing tests that call `api(String)`
    - _Requirements: 4.2_
  - [x] 4.3 Write Spring context tests
    - `SearchFlights` bean exists and is wired with the three providers in order, the default timeout applies, zero and negative timeouts fail startup naming the setting, and the executor is closed on context close
    - _Requirements: 4.1, 4.5, 5.2, 5.5, 8.3_

- [x] 5. Checkpoint: unit, property and architecture tests
  - Run `mvn test` in `backend`, confirm the existing `ArchitectureTest` rules still pass (domain free of infrastructure and Spring), and ask the user if questions arise
  - _Requirements: 5.1, 5.4_

- [x] 6. Integration against the real mocks
  - [x] 6.1 Write an integration test that runs `SearchFlights` through the adapters against the three running mocks
    - Assert offers labelled with all three `ProviderId`s for a known route and `SUCCESS` outcomes
    - Skip with a JUnit assumption when the mocks are unreachable
    - _Requirements: 8.1, 8.2_
  - [x] 6.2 Run the integration test against the mocks started with `docker compose`, and verify graceful degradation by stopping one mock
    - _Requirements: 3.3, 8.1_

- [x] 7. Documentation
  - [x] 7.1 Add the real-time aggregation flow with a sequence diagram to `SOLUTION.md`
    - Describe the actual implementation, the timeout setting and the graceful-degradation behaviour
    - _Requirements: 9.1_
  - [x] 7.2 Add the 003 entry to `docs/AI_WORKFLOW.md`
    - Prompts, agents and steering used, AI mistakes and corrections, verification
    - _Requirements: 9.2_

- [x] 8. Final checkpoint: full verification
  - Run `mvn test`, build with `docker compose up --build`, confirm the backend reports healthy, and ask the user if questions arise
  - _Requirements: 5.2, 8.3_

## Notes

- Spike code and the spike interface live in test scope only and are not part of the default test run.
- Commit messages use the prefix `003` (see `.kiro/steering/git.md`). Commit only when the user asks.
- Retries, circuit breaking, metrics and the API error contract stay in spec 010.

## Task Dependency Graph

```json
{
  "waves": [
    { "id": 0, "tasks": ["1.1", "2.1"] },
    { "id": 1, "tasks": ["1.2", "2.2"] },
    { "id": 2, "tasks": ["2.3"] },
    { "id": 3, "tasks": ["2.4"] },
    { "id": 4, "tasks": ["3.1"] },
    { "id": 5, "tasks": ["3.2", "3.3", "3.4", "3.5", "3.6", "4.1", "4.2"] },
    { "id": 6, "tasks": ["4.3"] },
    { "id": 7, "tasks": ["5"] },
    { "id": 8, "tasks": ["6.1"] },
    { "id": 9, "tasks": ["6.2"] },
    { "id": 10, "tasks": ["7.1", "7.2"] },
    { "id": 11, "tasks": ["8"] }
  ]
}
```
