# Design Document: Cache stampede and stale policy

## Overview

Spec 012 made `CachedFlightSearch` a cache-aside decorator over the live search. This spec adds two behaviours inside it and changes nothing else in the flow: a single flight per Search_Key on the miss path, and a stale fallback when the live aggregation fails completely. No new infrastructure is added.

Key decisions:

- **In-process single flight.** A small generic domain class, `SingleFlight`, keeps a map from key to a running flight. The first caller (Leader) runs the task on its own thread. Later callers with the same key (Followers) wait on the Leader's `CompletableFuture`, so a waiting Follower holds no database connection and no extra thread. A Postgres advisory lock was rejected: a waiter would need a session connection per waiting request, which exhausts the Hikari pool under a 50-request burst, and the lock would be held on a connection for the whole miss. A `building` row was rejected: it only helps if waiters poll the table, and the row already exists for another purpose (hidden until `ready`). The limitation is one aggregation per key per Backend instance, stated in the ADR and `SOLUTION.md`.
- **The flight shares the outcome, not the page.** Followers use different Offer_Filters. The flight returns a `FlightOutcome`, and each caller builds its own Page from it.
- **Leader re-checks the store.** The first thing a Leader does is a second `findReady`. A request that missed just before another flight saved its set therefore starts a flight that ends without calling a Provider. The count of provider calls is deterministic and does not depend on thread timing.
- **Release before completion.** The flight removes its key from the map, then completes the future. A request that arrives after the removal starts a new flight, and its re-check finds the saved set.
- **Stale only on total failure.** `findStale` is called only when the flight outcome is a Total_Failure. A live partial or complete result always wins. A stale Page has no Cursors, because `findReadyById` serves only fresh sets, so a Cursor into a stale set would answer 410.
- **Retention equals TTL plus stale window.** The cleanup job deletes `expires_at <= now - staleWindow`. The existing `deleteExpired(Instant)` is reused unchanged, so the port and the SQL do not grow.
- **Failures are neither stored nor remembered.** A Total_Failure is shared by the flight's Followers, never saved, and the key is released, so the next search aggregates again.
- **Partial-set herd.** A partial set lives 30 seconds. Its expiry used to let every concurrent request call the Providers. Single flight collapses them into one aggregation per key. Different keys expire independently, so there is no synchronised herd to jitter.
- **Follower timeout is an error, not a second aggregation.** After `single-flight-wait` a Follower stops waiting and the API answers 503 `SEARCH_UNAVAILABLE`. Falling back to its own aggregation would recreate the stampede exactly when the Providers are slow.

## Architecture

```mermaid
flowchart TD
  C[ItinerariesController] --> CFS[CachedFlightSearch]
  CFS --> SF[SingleFlight]
  CFS --> RS[ResultStore port]
  CFS --> L[SearchFlights live]
  RS -.implemented by.-> PG[PostgresResultStore]
  CL[ExpiredResultSetCleanup] -->|deleteExpired now minus staleWindow| PG
  PG --> DB[(Postgres)]
```

```mermaid
sequenceDiagram
  participant A as Leader request
  participant B as Follower request
  participant C as CachedFlightSearch
  participant F as SingleFlight
  participant S as ResultStore
  participant L as SearchFlights
  A->>C: firstPage
  C->>S: findReady (miss)
  B->>C: firstPage
  C->>S: findReady (miss)
  A->>F: run(key)
  Note over F: Leader, flight registered
  B->>F: run(key)
  Note over F: Follower, waits on the flight
  F->>S: findReady (re-check, miss)
  F->>L: search
  L-->>F: AggregatedResult
  alt not a total failure
    F->>S: save
  end
  F-->>A: outcome
  F-->>B: outcome
  alt total failure
    A->>S: findStale(key, now, window)
    B->>S: findStale(key, now, window)
  end
```

## Components and interfaces

### Domain (`com.ota.domain`)

```java
/** Runs one task per key at a time. Concurrent callers with the same key share the first caller's outcome. */
public final class SingleFlight<K, V> {
    /**
     * Runs {@code task} on the calling thread if no flight for {@code key} is running (Leader), otherwise waits
     * at most {@code wait} for the running flight (Follower).
     * The key is released before the outcome is published.
     * @throws FlightWaitTimeoutException if a Follower waited the bound without an outcome
     * @throws SearchInterruptedException if a Follower is interrupted, the flag is restored
     * A failure of the task is rethrown to the Leader and to every Follower.
     */
    public V run(K key, Duration wait, Supplier<V> task);
}

public final class FlightWaitTimeoutException extends RuntimeException { }

/** What a flight produced. */
sealed interface FlightOutcome {
    /** A ready set found by the Leader's re-check. */
    record Stored(ReadySetRef ref) implements FlightOutcome { }
    /** A live aggregation and the id of its saved set, empty when it was not saved. */
    record Live(AggregatedResult result, Optional<UUID> savedId) implements FlightOutcome { }
}
```

`ResultStore` gains one method:

```java
/** The newest ready set of the key that expired at or before {@code now} and after {@code now - window}. */
Optional<ReadySetRef> findStale(SearchKey key, Instant now, Duration window);
```

`SearchPage` gains `boolean stale` as a fifth component. A four-argument constructor delegates with `false`, so existing callers and tests compile.

`CachedFlightSearch` gets the constructor `(live, store, ttl, pageSize, clock, staleWindow, flightWait)`. `staleWindow` is zero or positive and `flightWait` is positive, both validated. It creates one `SingleFlight<SearchKey, FlightOutcome>`.

`firstPage` becomes:

1. `readFirstStoredPage` as today. A hit returns.
2. `outcome = flight.run(key, flightWait, () -> miss(key, search))`.
3. `Stored` builds the Page from `store.readPage(ref, filter, ...)`. A read failure raises `PageUnavailableException`, which the API already maps to 503.
4. `Live` that is not a Total_Failure builds the Page as in spec 014: filter and sort the live result in memory, bound by the page size, with a next Cursor only when `savedId` is present and more offers exist.
5. `Live` that is a Total_Failure calls `staleOrFailure`.

`miss(key, search)`:

1. Try `store.findReady(key, now)`. On a hit, return `Stored`. A store error is logged and ignored.
2. `result = live.search(search)`.
3. If `result.isTotalFailure()`, return `Live(result, empty)` without saving.
4. Otherwise `savedId = save(key, result)` (logs and returns empty on error) and return `Live(result, savedId)`.

`staleOrFailure(key, filter, result)`: when `staleWindow` is positive, call `store.findStale(key, now, staleWindow)`. If a set is found, read its first filtered Page, return it with `stale = true`, the stored outcomes and no Cursors. If no set is found, or any store call throws (logged), return the Total_Failure page `SearchPage(List.of(), result.outcomes(), empty, empty)` exactly as today. Every Follower of a failed flight runs this with its own filter.

`SearchFlights`, `OfferOrder`, `OfferFilter` and `ResultSet` are unchanged. The cursor path `page(...)` is unchanged.

### Infrastructure

| Class | Change |
|---|---|
| `ResultStoreProperties` | Adds `staleWindow` (`@DefaultValue("PT10M")`) and `singleFlightWait` (`@DefaultValue("PT15S")`). |
| `ResultStoreConfiguration` | Validates both (`stale-window` zero or positive, `single-flight-wait` positive, messages name the setting) and passes them to `CachedFlightSearch` and the cleanup bean. |
| `PostgresResultStore` | Adds `findStale`. `findReady` and `findReadyById` are unchanged and still exclude expired sets. |
| `ExpiredResultSetCleanup` | Calls `deleteExpired(now.minus(staleWindow))`. |
| `ItinerariesExceptionHandler` | Maps `FlightWaitTimeoutException` to 503 `SEARCH_UNAVAILABLE`, same body as `SearchInterruptedException`. |
| `SearchResponse` | `PageInfo` gains `boolean stale`, filled from `SearchPage.stale()`. |
| `application.yml`, `docker-compose.yml` | New settings `RESULT_STORE_STALE_WINDOW`, `RESULT_STORE_SINGLE_FLIGHT_WAIT`. |

`findStale` SQL, parameters `(date, origin, destination, now, now - window)`:

```sql
select id, offer_count, expires_at from result_set
where search_date = ? and origin = ? and destination = ?
  and status = 'ready' and expires_at <= ? and expires_at > ?
order by created_at desc
limit 1
```

It uses `result_set_lookup_idx` (`search_date, origin, destination, created_at desc where status = 'ready'`). No migration is needed. The provider statuses are loaded with the existing `outcomesOf`.

### Frontend

`SearchResponse.page` gains `stale: boolean` and its type guard accepts it. `SearchPage` shows a `StaleNotice` above the table when `stale` is true: "These offers come from a saved search because the providers could not be reached." `Pager` receives no cursors on a stale response, so next and previous are disabled by the existing rule. The Partial_Notice rules are unchanged.

## Data models

No schema change. The new state is in memory:

- `SingleFlight` holds a `ConcurrentHashMap<K, CompletableFuture<V>>`. An entry exists only while a flight runs.
- `FlightOutcome` is an immutable value shared by the Leader and the Followers of one flight. It holds the aggregated result for the length of the flight, which is memory the Leader holds anyway.

### Configuration

| Setting | Environment variable | Default | Rule |
|---|---|---|---|
| `result-store.stale-window` | `RESULT_STORE_STALE_WINDOW` | `PT10M` | Zero or positive. Zero turns stale serving off. |
| `result-store.single-flight-wait` | `RESULT_STORE_SINGLE_FLIGHT_WAIT` | `PT15S` | Positive. It should be above `search.provider-timeout` (6 s) plus the save time. |

## Error handling

| Situation | Behaviour |
|---|---|
| Live aggregation throws | The flight fails. Leader and Followers get the same exception. The key is released. |
| Total_Failure and no stale set | The Total_Failure Page is returned, the API answers 503 `ALL_PROVIDERS_UNAVAILABLE`. Nothing is saved. |
| Total_Failure and a stale set | First Page of the stale set, `stale: true`, stored statuses, no Cursors. |
| `findStale` or its read throws | Logged at WARNING, the Total_Failure is returned. |
| Leader re-check read throws | Logged, the Leader aggregates. |
| Save throws | Logged, the live result answers, no Cursor. The flight is released. |
| Follower waits the bound | `FlightWaitTimeoutException`, 503 `SEARCH_UNAVAILABLE`. The flight keeps running for the Leader. |
| Follower interrupted | Interrupt flag restored, `SearchInterruptedException`, 503 `SEARCH_UNAVAILABLE`. The flight keeps running. |
| Leader interrupted | The live search already turns it into `SearchInterruptedException`. The flight fails with it and the Followers get the same exception. |
| `stale-window` negative, `single-flight-wait` missing, zero or negative | Startup fails with a message that names the setting and the value. |

A Follower of a failed flight receives the Leader's exception. It does not retry. The next request starts a new flight.

## Testing strategy

The project uses seeded generators and parameterised JUnit tests with at least 100 cases for properties, and no property-testing library. The same style is used here.

- **Unit and property tests (domain, fake store and fake live searcher, controllable `Clock`):** `SingleFlight`, and `CachedFlightSearch` flights and stale rules. Concurrency tests start N threads from a barrier and count the calls to the fake live searcher. They run for N from 2 to 64.
- **Adapter integration tests (Testcontainers Postgres):** `findStale` at the boundaries (`expires_at` equal to now is stale, `expires_at` equal to now minus the window is not, `building` sets are never stale, the newest of several stale sets wins), `findReady` and `findReadyById` still exclude expired sets, and `deleteExpired(now - window)` keeps and removes the right sets with their rows.
- **Wiring and configuration tests:** the enabled context wires the new settings, the disabled context has no `SingleFlight`, and invalid settings fail with their name.
- **API tests:** `page.stale` is present and false on a live and a stored answer and true on a stale answer, and a `FlightWaitTimeoutException` answers 503 `SEARCH_UNAVAILABLE`.
- **End-to-end with the mocks:** 50 concurrent identical searches on a cold store call each mock once. 50 concurrent searches right after a partial set expired call each mock at most once. With the faulty mocks (spec 009, failure rate 100 percent), a stored set that has expired within the window is served flagged stale, and with no stored set the API answers 503 and the store holds no set. A mutable `Clock` moves time.
- **Frontend (Vitest, Testing Library):** the Stale_Notice appears only for `stale: true` and the pager is disabled on that response.
- **ArchUnit:** `SingleFlight`, `FlightOutcome` and `FlightWaitTimeoutException` are covered by the existing domain rules.
- **Smoke:** `docker compose up --build` with the new settings, then a search, stop the mocks, expire the TTL with a short setting and check the stale response by hand. The steps become the demo script in the README.

The multi-instance behaviour (one aggregation per instance and key) is documented and not tested, because the Compose_Stack runs one Backend.

## Correctness Properties

*A property is a characteristic that holds for all valid inputs. Each one below is run over at least 100 seeded generated cases.*

### Property 1: One live call per key under concurrency

*For any* number N of concurrent searches from 2 to 64 with the same Search_Key, any Offer_Filters and any start order, on a cold fake store and a fake live searcher that always succeeds, the live searcher is called exactly once and every search returns a Page built from the same aggregation.

**Validates: Requirements 2.1, 2.2, 2.5, 2.6, 6.1**

### Property 2: Flights are per key

*For any* set of distinct Search_Keys and any number of concurrent searches per key, the live searcher is called exactly once for each key.

**Validates: Requirements 2.3**

### Property 3: A Follower's page equals the reference page

*For any* aggregated result and any Offer_Filter, the Page returned to a caller that joined a flight equals the Page the reference model builds from that result: filtered, sorted by price then itinerary id, and bounded by the page size.

**Validates: Requirements 2.4**

### Property 4: Failures are shared and never stored

*For any* list of Provider_Statuses with no `SUCCESS` and any number of concurrent searches with one Search_Key and no stale set, every search receives the Total_Failure, the store receives no save, and a later search calls the live searcher again.

**Validates: Requirements 2.7, 3.1, 3.2, 3.3, 4.3**

### Property 5: Stale eligibility follows the window

*For any* expiry instant, any now and any non-negative window, a ready set is found by `findStale` if and only if its expiry is at or before now and later than now minus the window, and a set within its TTL is never found.

**Validates: Requirements 4.2, 4.6, 4.8, 5.3**

### Property 6: Stale only on total failure

*For any* list of Provider_Statuses, any Offer_Filter and any stale set present within the window, the answer has `stale` true if and only if the aggregation is a Total_Failure and the window is positive. Otherwise the answer is the live Page with `stale` false. A stale answer has the stored statuses, only offers that match the filter, and no Cursors.

**Validates: Requirements 4.1, 4.4, 4.5, 4.9, 6.2**

### Property 7: Retention equals expiry plus window

*For any* expiry instant, any now and any non-negative window, the cleanup `deleteExpired(now - window)` deletes a set if and only if its expiry plus the window is at or before now.

**Validates: Requirements 5.1, 5.2**

### Property 8: Invalid settings fail with their name

*For any* negative `stale-window` and any missing, zero or negative `single-flight-wait`, startup validation fails with a message that contains the setting name and the value.

**Validates: Requirements 7.3, 7.4**

## Requirements coverage

| Requirement | Covered by |
|---|---|
| 1 ADR | ADR task and review against the alternatives listed. |
| 2 Single flight | `SingleFlight`, `CachedFlightSearch.miss`, Properties 1 to 3, example tests for timeout, interrupt, failure sharing and release, mock end-to-end test. |
| 3 Errors not stored | `miss`, Property 4, save failure example. |
| 4 Stale serving | `findStale`, `staleOrFailure`, Properties 5 and 6, failure-injection tests. |
| 5 Retention | `ExpiredResultSetCleanup`, Properties 5 and 7, adapter tests. |
| 6 Partial herd | Property 1, mock end-to-end test after partial expiry, example for the partial TTL. |
| 7 Configuration | `ResultStoreProperties`, `ResultStoreConfiguration`, Property 8, wiring tests. |
| 8 API and Frontend | `SearchPage.stale`, `SearchResponse.PageInfo`, `StaleNotice`, API and component tests. |
| 9 Boundaries | Domain classes, `ResultStore.findStale`, ArchUnit, composition root. |
| 10 Verification | The testing strategy above. |
| 11 Documentation | `SOLUTION.md`, README, ADR, AI_WORKFLOW. |
