# Requirements Document

## Introduction

Spec 012 stores the outcome of an aggregation and serves it until its TTL expires. Two weaknesses remain. First, when many users run the same search on a cold or just-expired key, every request misses and every request calls all Providers (a cache stampede). Second, when the Providers fail after a set has expired, the user gets a 503 even though the Result_Store still holds a recent answer.

Spec 015 adds two behaviours on the existing Postgres Result_Store and no new infrastructure:

- **Single flight per Search_Key.** Concurrent identical searches that miss share one aggregation. One request, the Leader, runs it and the others, the Followers, wait for its outcome. Each Follower builds its own Page from the shared outcome with its own Offer_Filter.
- **Explicit stale policy.** An expired Result_Set is kept for a configurable Stale_Window. It is served, flagged as stale, only when a live aggregation fails completely and the set expired no longer than the Stale_Window ago.

Decisions recorded here and written into the ADR:

- **Single flight is in process.** The coalescing state lives in the Backend instance, so waiting Followers hold no database connection. With several Backend instances each instance runs one aggregation per key, so the Providers see at most one call per instance and key. A Postgres advisory lock was considered and is rejected for now (reasons in the ADR). The limitation is stated in `SOLUTION.md`.
- **Leader re-checks the store.** The Leader reads the Result_Store again before it aggregates, so a request that missed just before another finished saving does not start a second aggregation.
- **Failures are not stored and not remembered.** A total failure is shared with the Followers of that flight, never saved, and the next search aggregates again.
- **Stale only on total failure.** A live result with at least one successful Provider always wins over a stale set. A stale first Page carries no Cursors.
- **The partial-set expiry herd is handled by single flight.** At expiry of a 30 second partial set, concurrent requests collapse into one aggregation per key. No jitter or background refresh is added.

Out of scope: a distributed lock, background refresh or stale-while-revalidate, negative caching of failures, stale Pages reached through a Cursor, retries and circuit breaking (ADR 0008), large-volume streaming and tuning (spec 016), and changes to the Providers, the mocks, pricing, validation or the TTLs of spec 012.

## Glossary

- **Backend**: The Java service that exposes the Search_API.
- **Search_API**: The `GET /api/itineraries` endpoint of the Backend.
- **Provider**: One of the three GDS mocks (Alpha, Beta, Gamma) queried by the Backend.
- **Provider_Status**: The status (`SUCCESS`, `FAILED` or `TIMED_OUT`) of one Provider in an aggregation.
- **Total_Failure**: An aggregation in which no Provider has the status `SUCCESS`.
- **Result_Store**: The Postgres-backed store of Result_Sets, reached through the Result_Store_Port.
- **Result_Store_Port**: The domain interface of the Result_Store.
- **Postgres_Adapter**: The infrastructure implementation of the Result_Store_Port.
- **Result_Set**: The stored, immutable outcome of one aggregation, identified by an id and by its Search_Key.
- **Search_Key**: The normalised date, origin and destination of a search. Filters are not part of it.
- **Offer_Filter**: The optional Max_Price and Carrier_Filter of a search, as in spec 014.
- **Cursor**: The signed, opaque token of specs 013 and 014 that identifies a Result_Set, a direction, a Sort_Position and an Offer_Filter.
- **Page**: At most Page_Size consecutive matching Offers of a Result_Set in Sort_Position order.
- **Cached_Search**: The domain decorator `CachedFlightSearch` that answers from the Result_Store or runs the live aggregation.
- **Single_Flight**: The domain component that lets concurrent calls with the same Search_Key share one execution.
- **Flight**: One execution of the miss path for a Search_Key: a store re-check, a live aggregation and a save.
- **Leader**: The request that starts a Flight.
- **Follower**: A request with the same Search_Key that joins a running Flight instead of starting one.
- **Flight_Wait_Bound**: The longest time a Follower waits for its Flight, configured by `result-store.single-flight-wait`.
- **Stale_Window**: The time after its `expires_at` during which an expired ready Result_Set is kept and may be served as stale, configured by `result-store.stale-window`.
- **Stale_Set**: A ready Result_Set whose `expires_at` is at or before now and later than now minus the Stale_Window.
- **Stale_Flag**: The boolean `stale` field of the Search_API response and of a Page.
- **Cleanup_Job**: The scheduled job that deletes expired Result_Sets.
- **Frontend**: The React and TypeScript application served by the Compose_Stack.
- **Stale_Notice**: The text on the Search_Page that tells the user the offers come from a saved search because the Providers were unavailable.
- **Compose_Stack**: The services started by `docker compose up --build`.
- **ADR**: An architecture decision record in `docs/adr/`.

## Requirements

### Requirement 1: ADR on stampede and stale policy

**User Story:** As a reviewer, I want the stampede and stale decisions recorded with their alternatives, so that I can judge them and know their limits.

#### Acceptance Criteria

1. THE ADR SHALL record that Single_Flight is in process, and the alternatives considered (a `building` status row, a Postgres advisory lock, and no coalescing) with the reasons.
2. THE ADR SHALL record the multi-instance limitation of an in-process Single_Flight and the condition that would justify a database lock.
3. THE ADR SHALL record that a Stale_Set is served only on Total_Failure, for at most the Stale_Window after expiry, flagged as stale, without Cursors.
4. THE ADR SHALL record that failures are not stored and not remembered.
5. THE ADR SHALL record how the expiry herd of partial sets is handled and why no jitter or background refresh is added.
6. THE ADR SHALL record the Flight_Wait_Bound behaviour and the effect of a long miss on waiting Followers.

### Requirement 2: Single flight per search key

**User Story:** As an operator, I want identical concurrent searches to share one aggregation, so that a burst of users does not multiply the calls to the Providers.

#### Acceptance Criteria

1. WHEN several searches with the same Search_Key miss the Result_Store at the same time, THE Cached_Search SHALL run one Flight and call each Provider at most once for them.
2. GIVEN 50 concurrent identical searches on a cold Result_Store, WHEN they complete, THEN each Provider SHALL have been called exactly once.
3. WHEN searches with different Search_Keys run at the same time, THE Cached_Search SHALL run one Flight per Search_Key.
4. WHEN a Follower joins a Flight, THE Cached_Search SHALL build the Page of the Follower from the Flight outcome with the Offer_Filter of the Follower.
5. WHEN the Leader starts a Flight, THE Cached_Search SHALL read the Result_Store again before it aggregates, and SHALL use a ready Result_Set found by that read without calling any Provider.
6. WHEN a Flight ends, whether it succeeded or failed, THE Single_Flight SHALL release the Search_Key so that the next search starts a new Flight.
7. IF the Flight fails with an exception, THEN THE Cached_Search SHALL rethrow the same failure to the Leader and to every Follower of that Flight.
8. WHILE a Follower waits for its Flight, THE Cached_Search SHALL NOT use a database connection for the wait.
9. IF a Follower has waited for the Flight_Wait_Bound without an outcome, THEN THE Cached_Search SHALL stop the wait of that Follower and the Search_API SHALL answer 503 with the code `SEARCH_UNAVAILABLE`.
10. IF a Follower thread is interrupted while it waits, THEN THE Cached_Search SHALL leave the Flight running, restore the interrupt flag and throw a `SearchInterruptedException`.

### Requirement 3: Errors are not stored

**User Story:** As a user, I want a failed search to be retried on my next request, so that a temporary outage does not stick.

#### Acceptance Criteria

1. IF a Flight ends in a Total_Failure, THEN THE Cached_Search SHALL NOT save a Result_Set.
2. WHEN a Flight ends in a Total_Failure, THE Cached_Search SHALL give the same outcome to the Leader and to every Follower of that Flight.
3. WHEN a search starts after a Flight ended in a Total_Failure, THE Cached_Search SHALL start a new Flight.
4. IF the save of a Result_Set fails, THEN THE Cached_Search SHALL answer from the live result as in spec 012 and SHALL release the Flight.

### Requirement 4: Stale serving on total failure

**User Story:** As a user, I want to see my recent results when the Providers are down, so that I am not left with an error when the system still holds an answer.

#### Acceptance Criteria

1. WHEN a live aggregation ends in a Total_Failure and a Stale_Set exists for the Search_Key, THE Cached_Search SHALL answer with the first Page of the newest Stale_Set, with the Stale_Flag set, and with the Provider_Statuses stored with that set.
2. THE Cached_Search SHALL treat a ready Result_Set as a Stale_Set if and only if its `expires_at` is at or before now and later than now minus the Stale_Window.
3. IF a live aggregation ends in a Total_Failure and no Stale_Set exists, THEN THE Cached_Search SHALL return the Total_Failure and the Search_API SHALL answer 503 as in spec 010.
4. WHEN a live aggregation has at least one Provider with the status `SUCCESS`, THE Cached_Search SHALL answer with the live result and the Stale_Flag not set, even if a Stale_Set exists.
5. WHEN a stale Page is served, THE Cached_Search SHALL apply the Offer_Filter of the request to it and SHALL give it no next and no previous Cursor.
6. WHERE the Stale_Window is zero, THE Cached_Search SHALL NOT serve stale Result_Sets.
7. IF reading the Stale_Set fails, THEN THE Cached_Search SHALL log the failure and return the Total_Failure.
8. WHEN a Result_Set is within its TTL, THE Result_Store SHALL NOT report it as stale.
9. WHEN a Follower receives a Total_Failure from its Flight, THE Cached_Search SHALL look for a Stale_Set with the Offer_Filter of that Follower.

### Requirement 5: Retention of expired sets

**User Story:** As an operator, I want expired sets kept for exactly the stale window, so that the store does not grow without bound and stale serving has data to serve.

#### Acceptance Criteria

1. WHEN the Cleanup_Job runs, THE Postgres_Adapter SHALL delete every Result_Set whose `expires_at` plus the Stale_Window is at or before now, with its rows.
2. WHILE a Result_Set is within the Stale_Window after its expiry, THE Cleanup_Job SHALL keep it.
3. THE Result_Store SHALL NOT return an expired Result_Set from `findReady` or `findReadyById`.

### Requirement 6: Partial-set expiry herd

**User Story:** As an operator, I want the 30 second partial sets not to cause a burst of Provider calls when they expire, so that a recovering Provider is not hit by every waiting user at once.

#### Acceptance Criteria

1. GIVEN a partial Result_Set that has just expired, WHEN 50 identical searches arrive at the same time, THEN each Provider SHALL be called at most once.
2. WHEN the live result of a Flight is partial, THE Cached_Search SHALL save it with the partial TTL of spec 012 and SHALL answer with the live result and the Stale_Flag not set.

### Requirement 7: Configuration

**User Story:** As an operator, I want the stale window and the wait bound to be settings with safe defaults, so that I can tune them without a code change.

#### Acceptance Criteria

1. THE Backend SHALL read `result-store.stale-window` from `RESULT_STORE_STALE_WINDOW` with the default `PT10M`.
2. THE Backend SHALL read `result-store.single-flight-wait` from `RESULT_STORE_SINGLE_FLIGHT_WAIT` with the default `PT15S`.
3. IF `result-store.stale-window` is negative, THEN THE Backend SHALL fail at startup with a message that contains the setting name and the value.
4. IF `result-store.single-flight-wait` is missing, zero or negative, THEN THE Backend SHALL fail at startup with a message that contains the setting name and the value.
5. WHERE `result-store.enabled` is false, THE Backend SHALL start with no Single_Flight, no stale lookup and the behaviour of spec 014.

### Requirement 8: API and Frontend

**User Story:** As a user, I want to know when the offers I see are saved results, so that I do not mistake them for a live search.

#### Acceptance Criteria

1. THE Search_API SHALL include the boolean field `stale` in the `page` object of every successful response.
2. WHEN the answer is served from a Stale_Set, THE Search_API SHALL set `stale` to true.
3. WHEN the answer is not served from a Stale_Set, THE Search_API SHALL set `stale` to false.
4. WHEN the response has `stale` true, THE Frontend SHALL show the Stale_Notice above the results.
5. WHEN the response has `stale` false, THE Frontend SHALL NOT show the Stale_Notice.
6. WHEN the response has `stale` true, THE Frontend SHALL disable the next and previous controls because the response has no Cursors.

### Requirement 9: Boundaries

**User Story:** As a maintainer, I want the new behaviour behind the existing ports, so that the domain stays free of infrastructure.

#### Acceptance Criteria

1. THE Single_Flight and the stale policy SHALL live in the `com.ota.domain` package and SHALL NOT depend on Spring, JDBC, Flyway, Hikari or `com.ota.infrastructure`.
2. THE Result_Store_Port SHALL expose the stale lookup in domain terms, taking the Search_Key, the current instant and the Stale_Window.
3. THE Result_Store_Port SHALL NOT expose SQL, rows or driver types, and the Cleanup_Job SHALL apply the Stale_Window by passing the instant now minus the Stale_Window to the retention method of the Postgres_Adapter.
4. THE composition root SHALL wire the Single_Flight, the Flight_Wait_Bound and the Stale_Window into the Cached_Search.

### Requirement 10: Verification

**User Story:** As a reviewer, I want evidence that the behaviour holds under concurrency and under provider failure, so that I can trust it.

#### Acceptance Criteria

1. THE test suite SHALL include a concurrency test that counts the calls of a fake live searcher under parallel load, for several parallelism levels.
2. THE test suite SHALL include an end-to-end test with the mocks in which 50 concurrent identical searches call each mock once.
3. THE test suite SHALL include an end-to-end failure-injection test with the faulty mocks in which a set expires, every mock fails, and the stale set is served and flagged.
4. THE test suite SHALL include an end-to-end failure-injection test in which every mock fails and no Result_Set exists, and the Search_API answers 503 and the Result_Store holds no set.
5. THE test suite SHALL include an adapter test of the stale lookup and the retention on Postgres, at the boundaries of the Stale_Window.
6. THE test suite SHALL include a Frontend component test of the Stale_Notice and the disabled controls.
7. THE test suite SHALL include an ArchUnit check that the new domain classes have no forbidden dependency.

### Requirement 11: Documentation

**User Story:** As a reviewer, I want the behaviour, its limits and the AI usage documented, so that I can follow the decisions.

#### Acceptance Criteria

1. THE `SOLUTION.md` caching section SHALL describe the Single_Flight, the stale policy, the new settings and the multi-instance limitation.
2. THE `SOLUTION.md` assumptions and trade-offs section SHALL list the in-process flight, the stale-on-total-failure rule, the missing Cursors on a stale Page and the effect of a long miss on Followers.
3. THE `docs/AI_WORKFLOW.md` file SHALL contain an entry for this spec.
4. THE README SHALL describe the demo steps for the stampede and stale behaviours.
