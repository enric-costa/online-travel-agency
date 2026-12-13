# Final performance report: profile 1m, 2026-12-13

Task 9.1 of spec 016. Final run of `PERF_RUN_LABEL=final perf/run.sh 1m` on the final code (images rebuilt by the run), with the Baseline_Run (`baseline-report-1m-2026-12-13.md`) side by side. The generated report of the final run is appended unchanged at the end of this file (headings one level down).

## What this run can and cannot say

The harness stored set is small: 17,893 offers on the LHR-MAD route. Each Mock is configured with 1,000,000 itineraries per day, but it returns only the itineraries of the searched route and date (requirement 3.1), and one Provider answered with all of them (alpha 17,893, beta 0, gamma 0 offers received). So the harness verdicts below say only that the run did not exceed the Targets on a stored set of 17.9k offers. **No harness verdict is claimed for a stored set of 1M offers.**

The evidence for 1M offers per Provider comes from other sources, listed in the section "Evidence at 1M offers" and not from this harness run.

## Targets, harness run (stored set 17,893 offers)

| Target | Limit | Baseline_Run | Final run | Verdict of the harness run |
|---|---|---|---|---|
| First Page p95 | 200 ms | 2.1 ms | 2.1 ms | PASS on 17.9k offers, not a verdict at 1M |
| Filtered keyset Page p95 | 300 ms | 2.2 ms | 2.3 ms | PASS on 17.9k offers, not a verdict at 1M |
| Backend heap | at most 512 MB, no OutOfMemoryError | `-Xmx512m`, 0 OOM lines, peak container 500 MiB | `-Xmx512m`, 0 OOM lines, peak container 454 MiB | PASS on 17.9k offers, not a verdict at 1M |

Recorded values, no verdict (requirement 1.2):

| Value | Baseline_Run | Final run |
|---|---|---|
| Miss time, cold search, client side (stored set 17.9k) | 5,506.1 ms | 5,170.9 ms |
| Miss time, concurrent identical cold searches, 20 clients, p95 | 2,428.9 ms | 2,147.8 ms |
| Miss time at 3 x 1M offers (`MemoryBoundSlowTest`, not the harness) | not measured on the baseline code | 42.1 s client side, fetch and staging 19.4 s, dedup and ready 22.6 s, first Page 5 ms (this run, 1,666,666 stored) |
| Cleanup of the largest expired set (harness, 17,893 offers) | 210.5 ms | 17.9 ms |
| Cleanup of an expired 1M set (`PoolSizeAndCleanupSlowTest`) | not measured on the baseline code | 3.0 to 3.4 s (two runs) |
| Cache hit rate (`source=store` over answered searches) | 100.0% (116,053 store, 21 live) | 100.0% (115,474 store, 0 live) |
| Miss phases (harness LHR-MAD) | not logged (task 6.8 came later) | fetch and staging 4,939 ms, dedup and ready 187 ms, first Page 4 ms |

Reading the side-by-side honestly:

- First Page, keyset and cold-miss numbers of the baseline and the final run differ by less than the run-to-run noise (a few percent). On a 17.9k-offer set the streaming change gives no measurable read or miss gain, and it was not expected to. What changed is the shape of the Miss_Path: peak container memory fell from 500 to 454 MiB (and to 342 MiB in the intermediate streaming run), and the deduplication phase went from about 578 ms (intermediate streaming run) to 187 ms after the V4 and V5 tuning.
- The cleanup figures of the harness (210.5 ms against 17.9 ms) compare two different single timed deletes of a 17.9k set (the baseline deleted with the row cascade, the final code with the V4 trigger), a single sample each. Treat the direction as plausible and the size as indicative.
- The 100% hit rate is the rate of the k6 load of repeated reads, not a hit rate of real traffic.

## Evidence at 1M offers (not from this harness run)

Targets are defined for a stored 1M-offer set. The evidence is:

| Target or value | Evidence | Number |
|---|---|---|
| Backend heap at 3 x 1M offers, `-Xmx512m` | `MemoryBoundSlowTest`, rerun on the final code for this report | Completed without `OutOfMemoryError`. Sampled peak used heap 225 MiB, peak of heap pools 233 MiB, max heap 512 MiB. 3,000,000 offers received, 1,666,666 stored after deduplication. Earlier run: 158 to 166 MiB (`tuning-notes-bulk-write-2026-12-13.md`). The two runs differ because the sampler counts uncollected garbage. |
| First Page from a stored 1M-offer set, 200 ms | `PostgresResultStorePlansAtOneMillionSlowTest`, `plans-1m.md` | Database execution 0.11 to 0.31 ms (before and after ANALYZE), index scan on `offer_keyset_idx`, no Sort. This is the database part only, not the HTTP p95. |
| Filtered keyset Page from a stored 1M-offer set, 300 ms | same | Database execution 0.07 to 1.5 ms for max price and carrier shapes; worst observed 5.2 ms (rare carrier with tight price bound, SQL-only run). Database part only. |
| First read after ready without ANALYZE | same | The intended plan (index, no Sort, no Seq Scan on `offer`) without statistics. `complete()` does not run ANALYZE (decision in `plans-1m.md`). |
| Miss time at 3 x 1M | `MemoryBoundSlowTest`, `tuning-notes-bulk-write-2026-12-13.md` | 93.9 s before the bulk-write tuning, 49.1 s after V4 (no row foreign keys), 45.7 s with unlogged staging, 42.1 s in this rerun on the final code (V5 index drop included). |
| Indexes | `index-review.md` | `offer_carrier_pkey` had no reader and was dropped in V5; isolated carrier insert 19.7 s to 16.3 s. Plans unchanged. |
| Pool size and cleanup, partitioning | `pool-and-cleanup.md` | Pool 10 kept. Delete of an expired 1M set 3.0 to 3.4 s; first Page p95 on another 1M set 1.1 ms while it ran (1.05 to 1.08 ms idle). Partitioning rule (delete over 30 s, or read p95 over 200 ms) not met, not adopted. |
| Timeouts | `timeouts-at-volume.md` | `PT60S` Provider_Timeout and `PT150S` Single_Flight_Wait for 1m, set above the measured 3 x 1M miss (about 42 to 46 s). Dedup and first Page are not covered by the Provider_Timeout. |

The HTTP p95 of a first Page and of a filtered keyset Page at 1M offers was **not measured**. What was measured at 1M is the database execution of the page queries, which is 0.1 to 5 ms against the 200 ms and 300 ms Targets. The remaining path (Spring, JSON, one pool connection) was measured on the 17.9k set at 2.1 ms and 2.3 ms p95, and nothing in it depends on the set size beyond the index read. That is an argument, not a measurement.

## Targets not met

No Target was found not met by any measurement in this report. The limit is the opposite one: the HTTP p95 Targets at 1M offers have no harness measurement, because the mock data shape cannot produce a 1M stored set through the Search_API (section "Limits"). Decision: record the Targets as met on the database part at 1M and on the full HTTP path at 17.9k, and do not claim a harness verdict at 1M. A 1M-set HTTP run needs a Mock that returns more than the searched route and date, or a seeded 1M set in Postgres read through the Search_API; neither is in the scope of spec 016.

## Limits of the measurements

- One laptop (Apple M1 Pro, 10 cores, 32 GiB), Docker with 10 CPUs and 7.7 GiB, one Backend instance, one Postgres with default settings. Nothing says how this behaves on other hardware or with several Backend instances.
- Data shape: the Mock returns only the searched route and date, so the harness stored set is about 17.9k offers (one Provider delivered them all). The 3 x 1M evidence uses generated offers in the slow tests, with a seeded price and carrier distribution, not real Provider data. Duplicate collisions across Providers (1,666,666 stored of 3,000,000) come from that generator.
- Mock latency and payload are those of the compose stack, not of real GDS Providers.
- The harness cold search and the stampede are one sample and 20 concurrent clients on one key. Miss time has no percentile over many misses.
- k6 read patterns hit the same stored set with the same fixed routes and seeds, so the buffer cache is warm. Cold-cache reads at 1M were seen at 1.0 to 5 ms in the SQL-only run, not through HTTP.
- The harness plans use literal values (custom plans). The generic-plan check at 1M was done in `plans-1m.md`.
- Container memory is not the JVM heap. The heap Target rests on `-Xmx512m`, no `OutOfMemoryError` in the log, and for 3 x 1M on the heap sampling of `MemoryBoundSlowTest`, which includes uncollected garbage and varies between runs (158 to 233 MiB).
- The slow tests run Postgres in Testcontainers and the Backend inside the test JVM, not the compose Backend image. The memory bound there is the JVM `-Xmx512m` of the test, not the container.
- Pool and cleanup runs: single runs or two runs each; wall times vary by about 10%. Cleanup was measured on freshly loaded sets (warm cache), and the vacuum after a delete was not measured.
- The Baseline_Run was taken with the same harness on a small stored set, so it cannot show the failure mode of the old Miss_Path at 3 x 1M (in-memory list of the whole response). That comparison at 1M is not available.
- The final run reports `git_dirty` files because the work is not committed yet. The commit shown is the base commit, not the tested code.
- No capacity claim is made beyond the profiles measured: `small`, `100k` and `1m` on this stack.

## Files used

`baseline-report-1m-2026-12-13.md`, `streaming-report-1m-2026-12-13.md` (intermediate run after the streaming change, before tuning), `plans-1m.md`, `tuning-notes-bulk-write-2026-12-13.md`, `index-review.md`, `pool-and-cleanup.md`, `timeouts-at-volume.md`.

---

# Generated report of the final run (unchanged)

## Performance report: profile 1m, final, 2026-12-13

Generated by `perf/run.sh` and `perf/report.py`. Nothing in this file is edited by hand. A value that the run did not produce is shown as `not measured`.

### Targets

Stored set size at the plan queries: 17,893 offers. The Targets are defined for a stored 1M-offer set, so a verdict at a smaller profile only says the run did not exceed the number.

| Target | Limit | Measured | Verdict |
|---|---|---|---|
| First Page p95 | 200 ms | 2.1 ms | PASS |
| Filtered keyset Page p95 | 300 ms | 2.3 ms | PASS |
| Backend heap | at most 512 MB, no OutOfMemoryError | -Xmx 512 MB, 0 OutOfMemoryError lines, peak container memory 454 MiB | PASS |

Recorded values, no verdict:

| Value | Recorded |
|---|---|
| Miss time (cold search, client side) | 5,170.9 ms |
| Cleanup time of the largest expired set (17,893 offers) | 17.9 ms |
| Cache hit rate (log lines `source=store` over all answered searches) | 100.0% (115474 store, 0 live) |

### Search patterns

| Pattern | p50 | p90 | p95 | p99 | max | Requests |
|---|---|---|---|---|---|---|
| Cold search (miss) | 5,170.9 ms | 5,170.9 ms | 5,170.9 ms | 5,170.9 ms | 5,170.9 ms | 1 requests, 0.0% failed |
| Concurrent identical cold searches | 2,146.1 ms | 2,147.6 ms | 2,147.8 ms | 2,147.8 ms | 2,147.8 ms | 20 requests, 0.0% failed |
| First Page on the stored set | 0.9 ms | 1.9 ms | 2.1 ms | 2.7 ms | 78.9 ms | 110422 requests, 0.0% failed |
| Filtered keyset traversal | 0.9 ms | 2.0 ms | 2.3 ms | 2.6 ms | 95.7 ms | 100601 requests, 0.0% failed |

Routes: LHR-MAD (cold, first Page, keyset) and MAD-LHR (stampede, 20 clients), date 2026-12-12. Keyset filter: max price 500, carrier IB, up to 20 pages per iteration, 4 virtual users for 30s.

### Phases of a miss

One row per cache miss, parsed from the Backend log line `Search miss`. Received counts the validated offers each Provider handed to the store, stored the offers of the ready set after deduplication.

| Key | Received alpha | Received beta | Received gamma | Stored | Fetch and staging | Deduplication and ready | First Page |
|---|---|---|---|---|---|---|---|
| 2026-12-12:LHR-MAD | 17,893 | 0 | 0 | 17,893 | 4,939.0 ms | 187.0 ms | 4.0 ms |
| 2026-12-12:MAD-LHR | 17,868 | 0 | 0 | 17,868 | 1,853.0 ms | 252.0 ms | 10.0 ms |

### Resource use

Sampled with `docker stats` every 2 seconds. Memory is the container's, not the JVM heap.

| Container | Peak memory | Peak CPU | Mean CPU |
|---|---|---|---|
| ota-perf-backend-1 | 454 MiB | 323% | 178% |
| ota-perf-mock-alpha-1 | 1,765 MiB | 110% | 7% |
| ota-perf-mock-beta-1 | 1,470 MiB | 12% | 1% |
| ota-perf-mock-gamma-1 | 1,488 MiB | 13% | 1% |
| ota-perf-postgres-1 | 111 MiB | 132% | 101% |

### Environment

| Item | Value |
|---|---|
| Volume profile | 1m |
| Itineraries per Provider per day | 1000000 |
| Host CPU | Apple M1 Pro |
| Host cores | 10 |
| Host memory | 32.0 GiB |
| Operating system | Darwin 27.2.0 arm64 |
| Docker server | 29.10.1 |
| Docker CPUs | 10 |
| Docker memory | 7.7 GiB |
| Backend container memory limit | 1g |
| Backend JVM options | -Xmx512m |
| Mock container memory limit | 3g |
| Mock JVM options | -Xmx2g |
| Provider timeout | PT60S |
| Single-flight wait | PT150S |
| Postgres image | postgres:17-alpine |
| k6 image | grafana/k6:1.0.0 |
| Git commit | da09d47 (69 uncommitted files) |
| Started (UTC) | 2026-12-13T18:27:03Z |

### Query plans

`EXPLAIN (ANALYZE, BUFFERS)` of the page queries of `PostgresResultStore.filteredPageSql` on the largest stored set, with literal values (a custom plan). Source: `perf/sql/explain.sql`.

```
Time: 1.725 ms
Time: 1.768 ms
Time: 0.880 ms
Time: 4.252 ms
PERF_SET id=ec5a4593-7475-48e9-9884-23dffbfe018a offers=17893 position=262.17/VY|VY833282|LHR|MAD|2026-12-12T18:00:00Z max_price=366.99 carriers=KL,AF

=== Key lookup (newest ready set of a search key)
                                                               QUERY PLAN                                                                
-----------------------------------------------------------------------------------------------------------------------------------------
 Limit  (cost=0.14..8.16 rows=1 width=24) (actual time=0.010..0.010 rows=1 loops=1)
   Buffers: shared hit=2
   ->  Index Scan using result_set_lookup_idx on result_set  (cost=0.14..8.16 rows=1 width=24) (actual time=0.009..0.009 rows=1 loops=1)
         Index Cond: ((search_date = '2026-12-12'::date) AND (origin = 'LHR'::bpchar) AND (destination = 'MAD'::bpchar))
         Buffers: shared hit=2
 Planning:
   Buffers: shared hit=14
 Planning Time: 0.099 ms
 Execution Time: 0.024 ms
(9 rows)

Time: 0.796 ms

=== First Page (no filter, no position)
                                                               QUERY PLAN                                                               
----------------------------------------------------------------------------------------------------------------------------------------
 Limit  (cost=0.41..21.98 rows=51 width=341) (actual time=0.011..0.089 rows=51 loops=1)
   Buffers: shared hit=54
   ->  Index Scan using offer_keyset_idx on offer  (cost=0.41..7574.39 rows=17916 width=341) (actual time=0.011..0.085 rows=51 loops=1)
         Index Cond: (result_set_id = 'ec5a4593-7475-48e9-9884-23dffbfe018a'::uuid)
         Buffers: shared hit=54
 Planning:
   Buffers: shared hit=48
 Planning Time: 0.282 ms
 Execution Time: 0.110 ms
(9 rows)

Time: 0.545 ms

=== Keyset Page forward (position, no filter)
                                                                                   QUERY PLAN                                                                                    
---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------
 Limit  (cost=0.41..39.10 rows=51 width=341) (actual time=0.015..0.094 rows=51 loops=1)
   Buffers: shared hit=54
   ->  Index Scan using offer_keyset_idx on offer  (cost=0.41..6835.61 rows=9010 width=341) (actual time=0.015..0.090 rows=51 loops=1)
         Index Cond: ((result_set_id = 'ec5a4593-7475-48e9-9884-23dffbfe018a'::uuid) AND (ROW(final_price, id) > ROW(262.17, 'VY|VY833282|LHR|MAD|2026-12-12T18:00:00Z'::text)))
         Buffers: shared hit=54
 Planning Time: 0.042 ms
 Execution Time: 0.121 ms
(7 rows)

Time: 0.407 ms

=== Filtered keyset Page: max price, forward from the first Page
                                                               QUERY PLAN                                                               
----------------------------------------------------------------------------------------------------------------------------------------
 Limit  (cost=0.41..27.88 rows=51 width=341) (actual time=0.012..0.055 rows=51 loops=1)
   Buffers: shared hit=54
   ->  Index Scan using offer_keyset_idx on offer  (cost=0.41..7221.98 rows=13410 width=341) (actual time=0.012..0.051 rows=51 loops=1)
         Index Cond: ((result_set_id = 'ec5a4593-7475-48e9-9884-23dffbfe018a'::uuid) AND (final_price <= 366.99))
         Buffers: shared hit=54
 Planning:
   Buffers: shared hit=3
 Planning Time: 0.085 ms
 Execution Time: 0.064 ms
(9 rows)

Time: 0.307 ms

=== Filtered keyset Page: max price, forward from a position
                                                                                                 QUERY PLAN                                                                                                  
-------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------
 Limit  (cost=0.41..50.71 rows=51 width=341) (actual time=0.014..0.035 rows=51 loops=1)
   Buffers: shared hit=54
   ->  Index Scan using offer_keyset_idx on offer  (cost=0.41..6651.54 rows=6744 width=341) (actual time=0.014..0.031 rows=51 loops=1)
         Index Cond: ((result_set_id = 'ec5a4593-7475-48e9-9884-23dffbfe018a'::uuid) AND (final_price <= 366.99) AND (ROW(final_price, id) > ROW(262.17, 'VY|VY833282|LHR|MAD|2026-12-12T18:00:00Z'::text)))
         Buffers: shared hit=54
 Planning Time: 0.071 ms
 Execution Time: 0.046 ms
(7 rows)

Time: 0.228 ms

=== Filtered keyset Page: max price, backward from a position
                                                                                                 QUERY PLAN                                                                                                  
-------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------
 Limit  (cost=0.41..51.25 rows=51 width=341) (actual time=0.015..0.098 rows=51 loops=1)
   Buffers: shared hit=56
   ->  Index Scan Backward using offer_keyset_idx on offer  (cost=0.41..6645.22 rows=6666 width=341) (actual time=0.015..0.093 rows=51 loops=1)
         Index Cond: ((result_set_id = 'ec5a4593-7475-48e9-9884-23dffbfe018a'::uuid) AND (final_price <= 366.99) AND (ROW(final_price, id) < ROW(262.17, 'VY|VY833282|LHR|MAD|2026-12-12T18:00:00Z'::text)))
         Buffers: shared hit=56
 Planning Time: 0.121 ms
 Execution Time: 0.114 ms
(7 rows)

Time: 0.422 ms

=== Filtered keyset Page: one carrier and max price, forward from a position
                                                                                                                       QUERY PLAN                                                                                                                        
---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------
 Nested Loop  (cost=0.84..363.90 rows=26 width=400) (actual time=0.052..0.250 rows=51 loops=1)
   Buffers: shared hit=209
   ->  Limit  (cost=0.41..5.37 rows=51 width=59) (actual time=0.035..0.048 rows=51 loops=1)
         Buffers: shared hit=5
         ->  Index Only Scan using offer_carrier_keyset_idx on offer_carrier  (cost=0.41..194.26 rows=1994 width=59) (actual time=0.035..0.044 rows=51 loops=1)
               Index Cond: ((result_set_id = 'ec5a4593-7475-48e9-9884-23dffbfe018a'::uuid) AND (carrier_code = 'KL'::text) AND (final_price <= 366.99) AND (ROW(final_price, offer_id) > ROW(262.17, 'VY|VY833282|LHR|MAD|2026-12-12T18:00:00Z'::text)))
               Heap Fetches: 0
               Buffers: shared hit=5
   ->  Memoize  (cost=0.42..8.29 rows=1 width=341) (actual time=0.004..0.004 rows=1 loops=51)
         Cache Key: offer_carrier.offer_id
         Cache Mode: logical
         Hits: 0  Misses: 51  Evictions: 0  Overflows: 0  Memory Usage: 23kB
         Buffers: shared hit=204
         ->  Index Scan using offer_pkey on offer o  (cost=0.41..8.28 rows=1 width=341) (actual time=0.003..0.003 rows=1 loops=51)
               Index Cond: ((result_set_id = 'ec5a4593-7475-48e9-9884-23dffbfe018a'::uuid) AND (id = offer_carrier.offer_id))
               Buffers: shared hit=204
 Planning:
   Buffers: shared hit=17
 Planning Time: 0.270 ms
 Execution Time: 0.283 ms
(20 rows)

Time: 0.761 ms

=== Filtered keyset Page: two carriers and max price, forward from a position
                                                                                                                                QUERY PLAN                                                                                                                                 
---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------
 Nested Loop  (cost=1.25..428.71 rows=26 width=389) (actual time=0.052..0.201 rows=51 loops=1)
   Buffers: shared hit=212
   ->  Limit  (cost=0.84..6.53 rows=51 width=48) (actual time=0.040..0.065 rows=51 loops=1)
         Buffers: shared hit=8
         ->  Unique  (cost=0.84..12.21 rows=102 width=48) (actual time=0.040..0.062 rows=51 loops=1)
               Buffers: shared hit=8
               ->  Merge Append  (cost=0.84..11.70 rows=102 width=48) (actual time=0.039..0.053 rows=52 loops=1)
                     Sort Key: offer_carrier.final_price, offer_carrier.offer_id COLLATE "C"
                     Buffers: shared hit=8
                     ->  Limit  (cost=0.41..5.37 rows=51 width=59) (actual time=0.017..0.022 rows=35 loops=1)
                           Buffers: shared hit=4
                           ->  Index Only Scan using offer_carrier_keyset_idx on offer_carrier  (cost=0.41..194.26 rows=1994 width=59) (actual time=0.017..0.020 rows=35 loops=1)
                                 Index Cond: ((result_set_id = 'ec5a4593-7475-48e9-9884-23dffbfe018a'::uuid) AND (carrier_code = 'KL'::text) AND (final_price <= 366.99) AND (ROW(final_price, offer_id) > ROW(262.17, 'VY|VY833282|LHR|MAD|2026-12-12T18:00:00Z'::text)))
                                 Heap Fetches: 0
                                 Buffers: shared hit=4
                     ->  Limit  (cost=0.41..5.30 rows=51 width=59) (actual time=0.021..0.024 rows=18 loops=1)
                           Buffers: shared hit=4
                           ->  Index Only Scan using offer_carrier_keyset_idx on offer_carrier offer_carrier_1  (cost=0.41..189.86 rows=1978 width=59) (actual time=0.021..0.023 rows=18 loops=1)
                                 Index Cond: ((result_set_id = 'ec5a4593-7475-48e9-9884-23dffbfe018a'::uuid) AND (carrier_code = 'AF'::text) AND (final_price <= 366.99) AND (ROW(final_price, offer_id) > ROW(262.17, 'VY|VY833282|LHR|MAD|2026-12-12T18:00:00Z'::text)))
                                 Heap Fetches: 0
                                 Buffers: shared hit=4
   ->  Index Scan using offer_pkey on offer o  (cost=0.41..8.28 rows=1 width=341) (actual time=0.002..0.002 rows=1 loops=51)
         Index Cond: ((result_set_id = 'ec5a4593-7475-48e9-9884-23dffbfe018a'::uuid) AND (id = offer_carrier.offer_id))
         Buffers: shared hit=204
 Planning Time: 0.189 ms
 Execution Time: 0.259 ms
(26 rows)

Time: 0.689 ms
```

### Limits of this measurement

- One laptop, one Backend instance, one Postgres, with the Docker limits listed above.
- Mock latency and data shape are those of the compose stack; nothing here says how real Providers behave.
- Plans use literal values; the JDBC driver may switch to a generic plan after five executions.
- Container memory is not the JVM heap. The heap verdict rests on `-Xmx` and the absence of `OutOfMemoryError` in the log.

