# Implementation Plan: Cache stampede and stale policy

## Overview

Deliver in three reviewable steps: the decision and the domain (single flight, stale policy, port change), then the adapter, configuration and API, then the Frontend notice and the end-to-end evidence. Backend is Java 25 with Spring Boot and Maven. Frontend is React and TypeScript with Vitest. Each step leaves the build green and `docker compose up --build` working. With the store disabled the behaviour equals spec 014.

## Tasks

- [x] 1. Record the decision
  - [x] 1.1 Write the stampede and stale policy ADR
    - Add `docs/adr/0013-stampede-and-stale-policy.md` from the template and register it in `docs/adr/README.md`. Cover in-process single flight against a `building` status row, a Postgres advisory lock and no coalescing, the multi-instance limitation and the condition that would justify a database lock, stale only on total failure with the window and the missing Cursors, failures not stored and not remembered, the partial-set herd without jitter or background refresh, and the Follower wait bound with the effect of a long miss.
    - _Requirements: 1.1, 1.2, 1.3, 1.4, 1.5, 1.6_

- [x] 2. Add single flight to the domain
  - [x] 2.1 Add `SingleFlight` and `FlightWaitTimeoutException`
    - Add the generic class in `com.ota.domain` with a `ConcurrentHashMap` of futures. The Leader runs the task on its own thread, removes the key, then completes the future. Followers wait with a bound and rethrow the Leader's failure unchanged. Interrupts restore the flag and throw `SearchInterruptedException`.
    - _Requirements: 2.6, 2.7, 2.8, 2.9, 2.10, 9.1_
  - [x] 2.2 Write unit tests for `SingleFlight`
    - Examples: one execution for several callers, key released after success and after failure, failure shared by Leader and Followers, Follower timeout while the Leader keeps running, Follower interrupt leaves the flight running and restores the flag, different keys run in parallel.
    - _Requirements: 2.6, 2.7, 2.9, 2.10_

- [x] 3. Add the stale lookup and the stale flag to the domain
  - [x] 3.1 Extend the port and the page
    - Add `findStale(SearchKey, Instant, Duration)` to `ResultStore` and implement it in the fakes. Add `boolean stale` to `SearchPage` with a four-argument constructor that delegates with `false`.
    - _Requirements: 4.1, 8.2, 8.3, 9.2_
  - [x] 3.2 Add `FlightOutcome` and the flight in `CachedFlightSearch`
    - Add the sealed outcome. Add the constructor with the stale window and the wait bound, with validation. Run the miss path through `SingleFlight`: store re-check, live search, save unless Total_Failure. Each caller builds its own Page from the outcome with its own filter. A read failure on a `Stored` outcome raises `PageUnavailableException`.
    - _Requirements: 2.1, 2.3, 2.4, 2.5, 3.1, 3.2, 3.3, 3.4, 6.2_
  - [x] 3.3 Add the stale fallback
    - On a Total_Failure call `findStale` when the window is positive, read the first filtered Page, return it with `stale` true, the stored statuses and no Cursors. Log and return the Total_Failure when no set exists or a store call fails.
    - _Requirements: 4.1, 4.3, 4.4, 4.5, 4.6, 4.7, 4.9_
  - [x] 3.4 Write property test for one live call per key
    - Threads start from a barrier, N from 2 to 64, random filters, cold fake store, 100 or more seeds.
    - **Property 1: One live call per key under concurrency**
    - **Validates: Requirements 2.1, 2.2, 2.5, 2.6, 6.1**
  - [x] 3.5 Write property test for per-key flights
    - **Property 2: Flights are per key**
    - **Validates: Requirements 2.3**
  - [x] 3.6 Write property test for the Follower page
    - Compare with a reference model that filters, sorts and bounds the aggregated result.
    - **Property 3: A Follower's page equals the reference page**
    - **Validates: Requirements 2.4**
  - [x] 3.7 Write property test for shared, unstored failures
    - **Property 4: Failures are shared and never stored**
    - **Validates: Requirements 2.7, 3.1, 3.2, 3.3, 4.3**
  - [x] 3.8 Write property test for stale only on total failure
    - **Property 6: Stale only on total failure**
    - **Validates: Requirements 4.1, 4.4, 4.5, 4.9, 6.2**
  - [x] 3.9 Write decorator example tests with fakes
    - Leader re-check finds a set saved just before and calls no provider, a failed save answers from the live result without a Cursor and releases the flight, the live search throws and Leader and Followers get the same exception, a failing `findStale` returns the Total_Failure, a window of zero never serves stale, the partial result is saved with the partial TTL and returned with `stale` false, a flight that ended is not reused.
    - _Requirements: 2.5, 2.7, 3.4, 4.6, 4.7, 6.2_

- [x] 4. Checkpoint: domain
  - Run the backend tests. Ensure all tests pass and ask the user if questions arise.

- [x] 5. Add the adapter, the settings and the API field
  - [x] 5.1 Implement `findStale` and the retention in `PostgresResultStore` and the cleanup
    - Add the `findStale` query on the lookup index, reusing `outcomesOf`. Change `ExpiredResultSetCleanup` to call `deleteExpired(now.minus(staleWindow))`. No migration.
    - _Requirements: 4.2, 4.8, 5.1, 5.2, 5.3, 9.3_
  - [x] 5.2 Write property test for stale eligibility
    - On the Postgres adapter and on the fake store, with generated instants and windows and the boundary values.
    - **Property 5: Stale eligibility follows the window**
    - **Validates: Requirements 4.2, 4.6, 4.8, 5.3**
  - [x] 5.3 Write property test for retention
    - **Property 7: Retention equals expiry plus window**
    - **Validates: Requirements 5.1, 5.2**
  - [x] 5.4 Add the settings and wire them
    - Add `staleWindow` and `singleFlightWait` to `ResultStoreProperties` and `application.yml`, validate them in `ResultStoreConfiguration`, pass them to `CachedFlightSearch` and the cleanup bean, and add the variables to `docker-compose.yml`.
    - _Requirements: 7.1, 7.2, 7.3, 7.4, 7.5, 9.4_
  - [x] 5.5 Write property test for settings validation
    - **Property 8: Invalid settings fail with their name**
    - **Validates: Requirements 7.3, 7.4**
  - [x] 5.6 Expose `stale` and map the wait timeout
    - Add `stale` to `SearchResponse.PageInfo`. Map `FlightWaitTimeoutException` to 503 `SEARCH_UNAVAILABLE` in `ItinerariesExceptionHandler`.
    - _Requirements: 2.9, 8.1, 8.2, 8.3_
  - [x] 5.7 Write API and wiring tests
    - `page.stale` is false on a live and a stored answer and true on a stale answer, the wait timeout answers 503 `SEARCH_UNAVAILABLE`, the enabled context wires the settings, the disabled context has no flight and no stale lookup, ArchUnit covers the new domain classes.
    - _Requirements: 2.9, 7.5, 8.1, 8.2, 8.3, 10.7_

- [x] 6. Checkpoint: backend
  - Run the backend tests. Ensure all tests pass and ask the user if questions arise.

- [x] 7. Show the stale notice
  - [x] 7.1 Extend the API client and the page
    - Add `stale` to the response type and its guard in `searchApi.ts`. Add `StaleNotice` above the results in `SearchPage` or `ResultsView`, shown only when `stale` is true. The pager is disabled by the missing Cursors.
    - _Requirements: 8.4, 8.5, 8.6_
  - [x] 7.2 Write the component tests
    - Notice shown for `stale: true` and absent for `false`, pager disabled on a stale response, malformed `stale` rejected by the guard.
    - _Requirements: 8.4, 8.5, 8.6, 10.6_

- [x] 8. Prove the behaviour end to end
  - [x] 8.1 Write the adapter and mock integration tests
    - Testcontainers adapter tests of `findStale` and `deleteExpired(now - window)` at the window boundaries. Mock end-to-end tests with a mutable `Clock`: 50 concurrent identical searches on a cold store call each mock once, 50 concurrent searches after a partial set expired call each mock at most once, all mocks failing with an expired set within the window serves it flagged stale, all mocks failing with no set answers 503 and the store holds no set.
    - _Requirements: 2.2, 3.1, 4.1, 4.3, 6.1, 10.1, 10.2, 10.3, 10.4, 10.5_
  - [x] 8.2 Check the stack by hand
    - Run `docker compose up --build`, run a search, stop the mocks, shorten the TTL, search again and see the stale notice, then search a new route and see the 503. Record the steps as the demo script.
    - _Requirements: 4.1, 4.3, 11.4_

- [x] 9. Document
  - [x] 9.1 Update `SOLUTION.md` and the README
    - Caching section (single flight, stale policy, settings, multi-instance limitation, sequence diagram), assumptions and trade-offs (in-process flight, stale on total failure only, no Cursors on stale Pages, long miss and waiting Followers), and the demo steps.
    - _Requirements: 11.1, 11.2, 11.4_
  - [x] 9.2 Add the `docs/AI_WORKFLOW.md` entry
    - Prompts, agents and steering, what the AI got wrong and how it was corrected, and how the output was verified.
    - _Requirements: 11.3_

## Notes

- Property tests follow the project's seeded JUnit pattern, with at least 100 seeds. No new test library is added.
- Concurrency properties count calls on a fake live searcher. The Leader re-check makes the count independent of thread timing.
- Commits use the prefix `015`, and only when the user asks.

## Task Dependency Graph

```json
{
"waves": [
  { "id": 0, "tasks": ["1.1"] },
  { "id": 1, "tasks": ["2.1", "3.1"] },
  { "id": 2, "tasks": ["2.2", "3.2"] },
  { "id": 3, "tasks": ["3.3"] },
  { "id": 4, "tasks": ["3.4", "3.5", "3.6", "3.7", "3.8", "3.9"] },
  { "id": 5, "tasks": ["4"] },
  { "id": 6, "tasks": ["5.1", "5.4", "5.6"] },
  { "id": 7, "tasks": ["5.2", "5.3", "5.5", "5.7"] },
  { "id": 8, "tasks": ["6"] },
  { "id": 9, "tasks": ["7.1"] },
  { "id": 10, "tasks": ["7.2", "8.1"] },
  { "id": 11, "tasks": ["8.2", "9.1", "9.2"] }
]
}
```
