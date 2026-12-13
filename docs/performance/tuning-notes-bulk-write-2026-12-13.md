# Tuning notes: bulk write of 1M offers per Provider (task 8.3)

Workload: `MemoryBoundSlowTest` (`mvn test -Pslow -Dtest=MemoryBoundSlowTest`), three Providers with 1,000,000 offers each, 1,666,666 offers stored after deduplication, Backend in `-Xmx512m`, Postgres 17 (alpine, default settings) in Testcontainers, laptop with Docker. Single runs, so differences of about 1 to 2 s are noise.

## Where the time went (EXPLAIN on the same data)

The `complete()` statement was run with `EXPLAIN (ANALYZE, BUFFERS, WAL)` on a standalone Postgres 17 holding 3,000,000 synthetic staging rows (two-segment itineraries, 1,666,666 distinct ids, 2 GB):

| Part | Time |
| --- | --- |
| Seq scan of staging | 0.9 s |
| Sort for `distinct on` (external merge, 1.5 GB on disk) | 4.4 s to 5.7 s |
| Insert into `offer` (PK + keyset index) | about 11 s |
| Insert into `offer_carrier` (3.3M rows) | about 8 s |
| Foreign key trigger `offer.result_set_id -> result_set` | 15.6 s (1.67M calls) |
| Foreign key trigger `offer_carrier -> offer` | 42.4 s (3.33M calls) |
| WAL | 1.48 GB, 10M records |

Without EXPLAIN overhead the statement took 88.3 s and 88.6 s (two runs, table truncated and checkpoint before each run). The sort is small, the deduplication is already one pass (the `winner` CTE feeds both tables), so a temp table for the winners would not help. The foreign key triggers were 58 s of the 88 s.

## Options, one at a time

All figures are the statement alone in psql (first block) or the full miss of the slow test (second block).

| Option | Before | After | Decision |
| --- | --- | --- | --- |
| Drop FK `offer_carrier -> offer` | 88.3 s | 50.0 s | Keep |
| Also drop FK `offer -> result_set` | 50.0 s | 35.1 s | Keep |
| Replace the carrier FK by one to `result_set` | 35.1 s | 78.9 s (with the offer FK too) | Rejected, a result_set FK also costs a trigger per row |

Full miss in the slow test:

| Step | Miss | Fetch + staging | Dedup + ready (insert) |
| --- | --- | --- | --- |
| After 8.1 (starting point) | 93.9 s | 33.1 s | 60.7 s (57.9 s) |
| V4: no per-row foreign keys on `offer`, `offer_carrier`, `offer_staging`, delete trigger | 49.1 s | 20.0 s | 28.9 s (23.3 s) |
| V4 + unlogged staging, run 1 | 45.7 s | 19.6 s | 26.1 s (23.9 s) |
| V4 + unlogged staging, run 2 | 45.8 s | 19.3 s | 26.5 s (23.9 s) |
| V4 without unlogged (control, run 2) | 50.5 s | 20.0 s | 30.6 s (26.0 s) |
| `chunk-size` 5000 (unlogged) | | 20.1 s | 26.7 s |
| `chunk-size` 20000 (unlogged) | | 20.3 s | 25.7 s |

Peak heap stayed at 158 MiB sampled (166 MiB pools) in the V4 run.

### Applied

- `V4__bulk_write_without_row_foreign_keys.sql`: drops the foreign keys of `offer`, `offer_carrier` and `offer_staging` to their parents. The three tables are written only by `PostgresResultSetWriter`, so the checks cost time and add no protection. A `before delete` row trigger on `result_set` deletes the rows of the set from `offer_carrier`, `offer` and `offer_staging`, so `delete from result_set` (cleanup, abort, tests) still removes everything. `provider_status` keeps its cascading foreign key (a few rows per set).
- The same migration makes `offer_staging` unlogged: miss time 49.1 s / 50.5 s to 45.7 s / 45.8 s, about 9 %, and the staging delete and status steps got shorter. After a crash the table is emptied by Postgres; the building sets involved are removed by `deleteExpired`.
- Cost of the change: referential integrity of the three tables is no longer enforced by the database. Orphans can only appear if code writes rows for a set that does not exist, and the writer always inserts the set first. The delete trigger is set-based, which is also cheaper than the per-row cascade (to be measured in task 8.5).

### Tried, not kept

- `work_mem` 256 MB for the ready transaction (task 8.1): no gain, the sort is 4 s to 6 s of the statement and the time is in the inserts. Not re-tried.
- `chunk-size` 5000 and 20000 against the default 1000: no gain; fetch + staging stays near 20 s because the time is the generation and parse of 3M offers, not the staging insert. The setting was passed as `-Dresult-store.chunk-size=N` to the forked test JVM and was not echoed in the logs, so treat the equality as indicative. Default stays at 1000.
- Staging index (the design option): not tried. The sort it would replace is 4.4 s to 5.7 s of the statement, and maintaining an index over 3M inserted rows costs more than that.
- Single deduplication pass into a temp table: not needed, the statement already deduplicates once.

## What remains

After V4 the ready statement (about 24 s) is dominated by inserting 1.67M offers (PK and keyset index) and 3.33M carrier rows (PK and keyset index) with 1.3 GB of WAL. Reducing that is index work, handled by task 8.4.

## Reproduction

1. Start `postgres:17-alpine`, apply V1 to V3, fill `offer_staging` with generated rows.
2. Truncate `offer, offer_carrier`, `checkpoint`, run the statement of `PostgresResultSetWriter.complete` with `\timing`.
3. Full miss: `mvn test -Pslow -Dtest=MemoryBoundSlowTest`, read the `Search miss` and `Ready set` log lines.
