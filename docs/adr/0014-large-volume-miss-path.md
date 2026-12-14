# 0014. Large-volume miss path

- Status: Superseded by [ADR 0015](0015-deduplicate-in-memory.md). The measurements in `docs/performance/` come from this design and are kept as the record.
- Date: 2026-12-13
- Spec: 016_performance_tuning_and_validation

## Context

Until spec 016 a cache miss read each Provider response whole into a `String`, parsed it into a list, deduplicated and priced all offers in the Backend heap, and then saved the result set to Postgres ([ADR 0009](0009-result-store.md)). The Mock Providers can return up to 1,000,000 itineraries per day each, so one miss can receive 3,000,000 offers. The Backend heap target is at most 512 MB with no `OutOfMemoryError`.

Requirements that shape the decision:

- A miss must not hold the whole response, or all offers, in the heap.
- The cheapest offer per itinerary (ADR 0006) must stay the same as in the in-memory path, including ties.
- A set becomes visible only when complete (ADR 0009). A failed or timed-out Provider must leave no rows in the stored set.
- The Provider_Timeout (ADR 0008) keeps its meaning.
- Reads of stored sets (first Page, keyset, filters) must stay fast while a miss writes or an expired set is deleted.

All numbers below come from `docs/performance/`. The source file is named for each one. The test machine is one laptop (Apple M1 Pro, 10 cores, 32 GiB, Docker with 10 CPUs and 7.7 GiB), one Backend instance and one Postgres 17 with default settings (`final-report-1m-2026-12-13.md`, "Limits of the measurements"). The offers of the 3 x 1M runs are generated with a seeded price and carrier distribution, not real Provider data.

## Options

### Option A: stream, stage, deduplicate with one set-based statement

- Description: Each Provider response is parsed as a stream. Every offer is validated, priced and written in Chunks of 1,000 rows to an unindexed `offer_staging` table of the building set. When all Providers have finished, one transaction keeps the cheapest row per itinerary (`distinct on (id)` ordered by id, base price, Provider rank, arrival order), inserts it into `offer` and `offer_carrier`, writes the Provider statuses, marks the set `ready` and deletes the staging rows.
- Benefits: Heap use does not grow with the number of offers. Deduplication is one pass in the database, with ties decided by Provider order as before. The set is invisible until `ready`.
- Costs: More write work than a direct insert (each offer is written to staging and again to `offer`). The deduplication and ready phase is a long transaction that the Provider_Timeout does not cover.

### Option B: keep it in memory with a larger heap

- Description: Keep the list-based path and raise `-Xmx` until 3 x 1M offers fit.
- Benefits: No schema change and no staging write.
- Costs: The heap target is 512 MB. The old path was not run at 3 x 1M, so its failure was not measured (`final-report-1m-2026-12-13.md`, "Limits": the Baseline_Run was taken on a small stored set and cannot show it). The rejection rests on the target and on the shape of the code (a whole `String` plus a whole list per Provider), not on a recorded `OutOfMemoryError`. Memory would grow with the Providers' answer and with concurrent misses.

### Option C: deduplicate by upsert while streaming

- Description: Insert each offer into `offer` with `insert ... on conflict (result_set_id, id) do update ... where excluded.base_price < offer.base_price`, so no staging table is needed.
- Benefits: One table, no second pass.
- Costs: Not measured in spec 016. A conflict update per row on the table that carries the primary key and the keyset index makes every duplicate an update of an indexed row, and the carrier rows of a replaced winner must be rewritten. Ties must be resolved by arrival order across parallel Providers, which is not deterministic. The set-based statement gives the same winner as the in-memory path by sorting on (id, base price, Provider rank, arrival order). The measured cost of the set-based path is the evidence that it is good enough (below).

### Option D: Provider-side paging

- Description: Ask each Provider for the offers in pages.
- Benefits: Bounded memory without a staging table.
- Costs: Not measured. The Provider contract has one endpoint with no paging (ADR 0003), and the Providers are outside this project. A deduplication across Providers would still need all offers together.

## Decision

Option A, with these parts.

1. **Streaming read.** `HttpFlightProvider` reads the body through `RestClient.exchange` and passes the `InputStream` to the parser. The three parsers (JSON, XML, CSV) emit offers to a sink one at a time. See the amendment in [ADR 0003](0003-provider-http-client.md).
2. **Ports in domain terms.** `OfferIntake` and `ResultSetWriter` are domain interfaces. The Postgres adapter implements the writer. `search(FlightSearch)` keeps working through an in-memory intake, bounded by `search.max-in-memory-offers` (default 500,000), and is used when the store is disabled or `begin` fails.
3. **Staging is unindexed and unlogged.** Staging is written once and read once, and the deduplication sorts it. An index would cost more than the sort it replaces: the sort is 4.4 s to 5.7 s of the statement and maintaining an index over 3M inserted rows was judged to cost more (not tried, `tuning-notes-bulk-write-2026-12-13.md`). Making it unlogged moved the 3 x 1M miss from 49.1 s and 50.5 s to 45.7 s and 45.8 s, about 9 % (same file).
4. **No row foreign keys on the bulk tables.** V4 drops the foreign keys of `offer`, `offer_carrier` and `offer_staging` to their parents and adds a `before delete` trigger on `result_set` that deletes the rows of the set from those three tables. `provider_status` keeps its cascading foreign key. Only the writer writes these tables, so the checks added time and no protection. On the standalone statement the foreign key triggers were 58 s of 88 s (15.6 s for `offer` to `result_set`, 42.4 s for `offer_carrier` to `offer`). The full 3 x 1M miss went from 93.9 s to 49.1 s (`tuning-notes-bulk-write-2026-12-13.md`). Cost: the database no longer enforces referential integrity on these tables, and orphan rows are only possible if code writes rows for a set that does not exist. The writer inserts the set first.
5. **One index dropped.** V5 drops `offer_carrier_pkey`, which no query or delete reads. The isolated carrier insert went from 19.7 s to 16.3 s. The ready statement gained 1 s to 3 s of about 22 s in the end-to-end runs, which overlap with the run-to-run spread of about 3 s. The plans were unchanged (`index-review.md`). Cost: the database no longer rejects a duplicate carrier row. The writer inserts distinct carriers from a deduplicated set.
6. **No `ANALYZE` after ready.** The first read after `complete` already uses the intended plans (index scan, no Sort, no Seq Scan on `offer`) without statistics. `ANALYZE` costs about 0.55 s per 1M-offer set and turns a Bitmap Heap Scan into an Index Scan for a gain under 1 ms (`plans-1m.md`).
7. **Pool and chunk size unchanged.** Pool size stays 10. In 8 concurrent cold searches, pools of 4, 6 and 8 starved readers of stored sets (maximum read waits of 19.0 s to 44.1 s in one of two runs each), and pools of 10 and 20 kept the maximum at 59 ms to 161 ms (`pool-and-cleanup.md`). Chunk sizes 5,000 and 20,000 gave no gain over 1,000 (indicative, `tuning-notes-bulk-write-2026-12-13.md`).
8. **Partitioning is not adopted** (below).

### Failure behaviour

| Situation | Behaviour |
|---|---|
| Malformed payload, HTTP error or I/O error | The Provider's intake is discarded and its outcome is `FAILED`. Other Providers are unaffected. |
| Provider past the deadline or cancelled mid-stream | The stream is closed, the intake is discarded and the outcome is `TIMED_OUT`. The ready statement reads only rows of Providers with `SUCCESS`, and the discard deletes the Provider's staging rows (best effort). |
| All Providers fail | `abort()` deletes the building set. The stale policy of [ADR 0013](0013-stampede-and-stale-policy.md) applies. |
| `begin` fails | Logged. The in-memory path answers, bounded by `search.max-in-memory-offers`. A Provider that crosses the limit ends `FAILED`. |
| A Chunk write or `complete` fails | `abort()` best effort and `PageUnavailableException`, which the API answers as 503 `SEARCH_UNAVAILABLE`. A failed `abort()` leaves a building set, which has an `expires_at` from `begin` and is removed by the cleanup job. |
| Crash of Postgres | Postgres empties the unlogged staging table. The building sets involved are removed by the cleanup job. |

A bug found in task 8.6: the discard of a timed-out Provider ran on the cancelled thread with its interrupt flag set, so the delete could not connect and left the staging rows. The discard now clears the flag for the delete and restores it (`timeouts-at-volume.md`).

### Partitioning decision with numbers

The rule fixed in the design: partition `offer`, `offer_carrier` and `offer_staging` by creation time only if, at 1M offers, (a) the delete of one expired set takes more than 30 s, or (b) the p95 of first-Page reads of another stored set while it runs is above 200 ms. Measured in `PoolSizeAndCleanupSlowTest` (`pool-and-cleanup.md`), set A of 1,000,000 offers and 1,881,807 carrier rows deleted while set B of 1,000,000 offers was read by 4 threads:

| | Run 1 | Run 2 | Limit |
|---|---|---|---|
| Delete of the expired set | 3,439 ms | 2,975 ms | 30,000 ms |
| First Page p95 of B, delete running | 1.13 ms | 1.10 ms | 200 ms |
| First Page p95 of B, delete idle | 1.08 ms | 1.05 ms | |

Neither condition is met (the delete is about nine times under its limit). Partitioning is not adopted, and no `created_on` column or migration is added. The test measures the delete itself and not the vacuum that follows, and the sets had just been loaded, so a delete of a cold set reads from disk and is slower.

### Timeouts

The Provider_Timeout covers each Provider's fetch, parse and write to staging, including the last write. It does not cover deduplication and ready (about 22.5 s at 3 x 1M) or the first Page. The Single_Flight_Wait therefore has to exceed the Provider_Timeout plus those phases. The `1m` profile uses `PT60S` and `PT150S`, against a measured 3 x 1M miss of about 42 s to 46 s (`timeouts-at-volume.md`).

## Consequences

- Positive: The 3 x 1M miss completed under `-Xmx512m` with no `OutOfMemoryError`. Sampled peak used heap was 225 MiB in the final run and 158 to 166 MiB in the earlier tuning run. The two differ because the sampler counts uncollected garbage (`final-report-1m-2026-12-13.md`, `tuning-notes-bulk-write-2026-12-13.md`). 3,000,000 offers were received and 1,666,666 stored.
- Positive: The miss at 3 x 1M went from 93.9 s (after the first staging implementation) to 42.1 s on the final code. Of that, fetch and staging took 19.4 s and deduplication and ready 22.6 s, and the first Page took 5 ms (`final-report-1m-2026-12-13.md`).
- Positive: The database part of the page queries on a stored 1M-offer set is 0.07 ms to 1.5 ms, with 5.2 ms the worst observed, against the 200 ms and 300 ms Targets (`plans-1m.md`, `final-report-1m-2026-12-13.md`).
- Positive: Deleting an expired 1M set takes 3.0 s to 3.4 s and does not slow reads of another set (`pool-and-cleanup.md`).
- Negative: Referential integrity of `offer`, `offer_carrier` and `offer_staging` is kept by the writer and the delete trigger, not by the database. The `before delete` trigger on `result_set` is code in the migration that has to be kept in step with new child tables.
- Negative: Deduplication and ready is a single transaction of about 22.5 s at 3 x 1M that holds one pool connection. Pool sizes at or below the number of concurrent distinct misses starve readers of stored sets.
- Negative: What remains of the ready statement is index maintenance: about 13 s isolated for `offer_carrier_keyset_idx` and about 5 s for `offer_keyset_idx`. Both serve the read Targets (`index-review.md`).
- Limit: The HTTP p95 of a first Page and of a filtered keyset Page was not measured on a stored 1M set. The Mock returns only the searched route and date, so the harness stored set is 17,893 offers, where the p95 is 2.1 ms and 2.3 ms. At 1M only the database part was measured (`final-report-1m-2026-12-13.md`). No capacity claim is made beyond the `small`, `100k` and `1m` profiles on this stack.
- Revisit when: a set grows well above 1M offers per search, the delete of a set is measured above 30 s or the read p95 during it above 200 ms (partitioning), the Backend runs several instances, write time becomes a Target (candidate: insert carrier rows in `(carrier_code, final_price, offer_id)` order, not measured), or a change to the page queries shows a Sort or Seq Scan on `offer` in the first read after ready.

## Rejected alternatives

- Option B (in-memory with a larger heap): rejected. It does not meet the 512 MB heap target, and its memory grows with the response size and with concurrent misses. Its failure at 3 x 1M was not measured.
- Option C (deduplicate by upsert): rejected without measurement. It updates indexed rows per duplicate, rewrites carrier rows and makes ties depend on arrival order. The set-based statement is deterministic and its measured cost is acceptable.
- Option D (Provider-side paging): rejected. The Provider contract has no paging and is outside this project's control, and deduplication across Providers still needs all offers together.
- Partitioning by creation time: rejected on the numbers above.
- A foreign key from the carrier rows to `result_set` in place of the one to `offer`: rejected. It also costs a trigger per row, and the full statement took 78.9 s against 35.1 s without it (`tuning-notes-bulk-write-2026-12-13.md`).
- `work_mem` 256 MB for the ready transaction: no gain, because the sort is 4 s to 6 s of the statement and the time is in the inserts (same file).
