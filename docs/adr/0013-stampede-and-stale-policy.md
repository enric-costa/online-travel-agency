# 0013. Cache stampede and stale policy

- Status: Accepted
- Date: 2026-12-13
- Spec: 015_cache_stampede_and_stale_policy

## Context

Spec 012 stores the outcome of an aggregation in Postgres and serves it until its TTL expires (ADR 0009). Two weaknesses remain.

- **Stampede.** When a key is cold or has just expired, every concurrent identical search misses and calls all three Providers. 50 concurrent users mean 150 provider calls for one answer. The 30 second TTL of partial sets makes this recur: when a partial set expires, every waiting user calls the Providers again, at the moment a Provider may be recovering.
- **No answer on outage.** When the Providers fail completely after a set has expired, the user gets a 503 (spec 010), even though the Result_Store still holds a recent answer.

Facts that shape the decision:

- The Backend runs one instance in the Compose_Stack. Search requests are served by a bounded set of request threads and a bounded Hikari pool.
- A miss is expensive and slow: up to the provider timeout (6 s, ADR 0008) plus the save time of a large set.
- Followers use different Offer_Filters (spec 014), so what they can share is the aggregation, not the Page.
- The Search_Key does not include filters, so one flight per key serves every filter combination.
- A Cursor identifies a stored set through `findReadyById`, which serves only fresh sets (ADR 0011).
- No new infrastructure is wanted for this feature.

## Options

### Part 1: how concurrent identical misses are coalesced

#### Option A: in-process single flight

- Description: A map in the Backend from Search_Key to a running flight. The first caller (Leader) runs the aggregation on its own thread. Later callers with the same key (Followers) wait on the Leader's future.
- Benefits: A waiting Follower holds no database connection and no extra thread. No new infrastructure, no schema change, no lock to leak. The Leader's outcome is shared in memory, so each Follower builds its own Page with its own filter. Failure is shared the same way.
- Costs: It coalesces only inside one Backend instance. With N instances there can be N aggregations per key.

#### Option B: a `building` status row

- Description: The Leader inserts a `result_set` row with status `building` (the status already exists and the row stays hidden until `ready`). Other requests that find it wait.
- Benefits: Visible to every instance. It survives no more than the row does, and needs no extra component.
- Costs: Followers have no way to be woken, so they must poll the table, which costs a connection and a query per tick for each waiter. The insert race on the key needs a unique constraint that does not exist and that would conflict with several ready sets per key over time. A crashed Leader leaves a `building` row that needs a lease and a sweeper. The Followers still need the Leader's result, and the saved set only gives them a stored copy, not the live outcome of a total failure.

#### Option C: Postgres advisory lock

- Description: The Leader takes `pg_advisory_lock(hash(key))` on a session connection. Others block on the same lock, then re-read the store.
- Benefits: Works across instances. The lock is released by Postgres if the session dies.
- Costs: A blocked waiter holds a session connection for the whole miss, up to several seconds. 50 waiters need 50 connections from a pool that is sized for far fewer, so a burst exhausts the Hikari pool and blocks unrelated requests, including cursor reads. The lock must be on a single session, which conflicts with pooled, transaction-scoped use. Waiters learn nothing about a total failure and would each aggregate in turn. A hash collision between keys serialises unrelated searches.

#### Option D: no coalescing

- Description: Keep the spec 012 behaviour.
- Benefits: Nothing to build.
- Costs: Provider calls are multiplied by the number of concurrent users on every cold or expired key. This is the problem to solve.

### Part 2: when a stale set may be served

#### Option A: stale only on Total_Failure, within a window, flagged, no Cursors

- Description: Keep expired ready sets for a Stale_Window. Serve the newest one only when the live aggregation has no successful Provider.
- Benefits: A live result with at least one successful Provider always wins, so freshness is never traded for availability when availability is not at risk. The user sees a flag and knows the data is old.
- Costs: A partial failure still returns a partial live result, not the fuller stale one. A stale Page has no Cursors.

#### Option B: stale-while-revalidate

- Description: Serve any expired set at once and refresh it in the background.
- Benefits: Lowest latency on expired keys.
- Costs: Needs a background executor, refresh bookkeeping and its own error handling. It serves old prices on healthy days. Out of scope for this spec.

### Part 3: failures

#### Option A: failures are shared by the flight and neither stored nor remembered

- Description: A Total_Failure is given to the Leader and the Followers of that flight, never saved, and the key is released.
- Benefits: A temporary outage does not stick. No new state or expiry rule.
- Costs: During a long outage every search after a flight ends aggregates again, one flight at a time per key.

#### Option B: negative caching

- Description: Remember the failure for a few seconds.
- Benefits: Fewer calls to failing Providers.
- Costs: A user keeps seeing errors after recovery. The retry policy and circuit breaking belong to ADR 0008 and are out of scope here.

### Part 4: the expiry herd of partial sets

#### Option A: single flight only

- Description: Rely on Part 1 to collapse the concurrent requests of a key into one aggregation.
- Benefits: No extra mechanism. The herd of one key is the case single flight is made for.
- Costs: Each Backend instance still makes one call per key.

#### Option B: jitter on the TTL, or background refresh before expiry

- Description: Randomise the expiry, or refresh partial sets shortly before they expire.
- Benefits: Spreads expiries over time.
- Costs: Jitter helps only when many different keys expire together, which does not happen here because keys are created by user searches at different times. Background refresh needs the executor, bookkeeping and extra Provider load for keys nobody asks for again.

## Decision

1. **Single flight is in process** (Part 1, Option A). A generic domain class `SingleFlight` keeps a map from Search_Key to a running flight. The Leader runs the miss path on its own thread. Followers wait on the Leader's future and hold no connection. The flight shares the outcome, not the Page: each caller builds its own Page with its own Offer_Filter. The Leader re-reads the store before it aggregates, so a request that missed just before another flight saved its set ends without calling a Provider. The key is released before the outcome is published, so the next search starts a new flight and finds the saved set.
2. **Multi-instance limitation.** Each Backend instance runs one aggregation per key, so the Providers see at most one call per instance and key. This is accepted because the Compose_Stack runs one Backend and the factor is the instance count, not the number of users. It is stated in `SOLUTION.md`.
3. **Condition for a database lock.** Move to a database-level lock, with a lease, when the Backend runs enough instances that the per-instance factor produces measurable provider cost or rate limiting, and a Provider contract charges or throttles per call. Such a lock would be taken without holding a pooled connection for the wait, for example as a short try-lock followed by a poll with a bounded backoff on the cached read. It would sit behind the same domain port and would not change `CachedFlightSearch`.
4. **Stale on total failure only** (Part 2, Option A). A set is a Stale_Set if and only if `expires_at` is at or before now and later than now minus the Stale_Window (default 10 minutes). It is served only when the live aggregation ends in a Total_Failure, with the stored Provider statuses and `stale` true. The Offer_Filter of the request is applied. A stale Page carries no next or previous Cursor, because `findReadyById` serves only fresh sets, so a Cursor into a stale set would answer 410. A zero window turns stale serving off. A read failure while looking for the stale set is logged and the Total_Failure is returned.
5. **Retention equals TTL plus Stale_Window.** The cleanup job deletes sets whose `expires_at` plus the window is at or before now. It reuses `deleteExpired(Instant)` with `now - window`. `findReady` and `findReadyById` still exclude expired sets.
6. **Failures are not stored and not remembered** (Part 3, Option A). A Total_Failure is given to the Leader and every Follower of the flight. Each Follower then looks for a stale set with its own filter. Nothing is saved, and the next search starts a new flight. If the flight throws, the same exception is rethrown to every waiter and the key is released.
7. **The partial-set herd is handled by single flight** (Part 4, Option A). A partial set lives 30 seconds. When it expires, the concurrent requests of that key collapse into one aggregation. No jitter and no background refresh are added. Keys are created by independent user searches, so their expiries are not synchronised and jitter has nothing to spread. A live partial result is still saved with the partial TTL and answers with `stale` false.
8. **Follower wait bound.** A Follower waits at most `result-store.single-flight-wait` (default 15 seconds, above the 6 second provider timeout plus the save). On expiry the Follower stops waiting and the API answers 503 `SEARCH_UNAVAILABLE`. The Leader's flight keeps running and still saves its set. A Follower does not start its own aggregation after the timeout, because that would recreate the stampede exactly when the Providers are slow. An interrupted Follower restores its interrupt flag and gets `SearchInterruptedException`, also a 503 `SEARCH_UNAVAILABLE`.

## Consequences

- Positive: 50 concurrent identical searches on a cold key call each Provider once. The same holds at the expiry of a partial set.
- Positive: A waiting Follower costs a parked request thread and no database connection, so a burst cannot exhaust the Hikari pool.
- Positive: During a total outage the user sees recent offers with an explicit flag instead of a 503, for up to the window.
- Positive: A temporary outage does not stick, because no failure is stored.
- Positive: No schema change, no new infrastructure, and the port grows by one method, `findStale`.
- Negative: With several Backend instances, each runs its own flight for a key. The call count to a Provider is bounded by the instance count.
- Negative: A long miss holds every Follower for its duration. Up to the Flight_Wait_Bound they wait. Beyond it they receive 503 while the Leader may still finish and save, so a retry a few seconds later is served from the store. A miss longer than the bound is therefore worse for the Followers than for the Leader. The bound should stay above the provider timeout plus the save time, and a large set (spec 016) may need a larger value.
- Negative: Parked Followers occupy request threads, so a burst of distinct slow keys is limited by the request thread pool, as before.
- Negative: A stale Page has no Cursors, so a user cannot page past the first Page while the Providers are down.
- Negative: Stored sets live longer by the window (10 minutes by default), which adds storage.
- Negative: A partial failure returns the partial live result even when a fuller stale set exists.
- Risk: A flight whose task never ends holds its key. Mitigation: the Leader's work is bounded by the provider timeout and the Followers by their wait bound, and the key is released when the task ends, whether it succeeds or throws.

### Revisit when

- The Backend runs several instances and the per-instance factor is a cost or a rate-limit problem (see the condition in Decision 3).
- Providers fail often enough that stale serving or negative caching of failures is worth more than a prompt retry.
- Measurements for large sets (spec 016) show misses regularly longer than the Flight_Wait_Bound.
- Many keys are shown to expire at the same instant, which would justify jitter.

## Rejected alternatives

- Part 1, Option B (`building` row): rejected. Followers would have to poll the table, a crashed Leader leaves a row that needs a lease and sweeper, and it does not share a failure.
- Part 1, Option C (Postgres advisory lock): rejected for now. A waiter holds a session connection for the whole miss, so a 50-request burst exhausts the pool. It is the candidate if the multi-instance condition is met.
- Part 1, Option D (no coalescing): rejected. It leaves the stampede.
- Part 2, Option B (stale-while-revalidate): rejected. It needs a background refresh and serves old data on healthy days. Out of scope.
- Part 3, Option B (negative caching): rejected. Users would see errors after the Providers recover, and retry policy belongs to ADR 0008.
- Part 4, Option B (jitter or background refresh): rejected. Expiries of different keys are not synchronised, and a refresh job adds Provider load for keys nobody asks for again.
- A Follower that aggregates by itself after the wait bound: rejected. It would reintroduce the stampede while the Providers are slow.
