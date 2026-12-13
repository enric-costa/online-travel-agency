# Pool size and cleanup of an expired 1M set (spec 016, task 8.5)

## Method

- Test: `PoolSizeAndCleanupSlowTest` (`@Tag("slow")`, `cd backend && mvn test -Pslow -Dtest=PoolSizeAndCleanupSlowTest`). It uses the real `PostgresResultStore` writer (`begin`, three Provider intakes in parallel, `complete`, first Page) against `postgres:17-alpine` (Testcontainers, default settings, 10 CPUs and 8 GB for Docker), migrations V1 to V5, chunk size 1000, `reWriteBatchedInserts=true`, Hikari with `maximumPoolSize` = the value under test and a 10 min connection timeout (so waiting is measured, not turned into an error). The test JVM runs with `-Xmx512m`. Raw output goes to `backend/target/slow/pool-and-cleanup.txt`.
- Generated offers, not HTTP: the pool is contended by the writer, so the Mock and the parsers are left out. This measures the database side only.
- Pool test: 8 concurrent distinct cold searches (8 Search_Keys, no single-flight sharing), each with 3 Providers of 100,000 offers (300,000 offers per search, 2.4M offers per run), the tables truncated between runs. While they run, 2 reader threads read the first Page and a carrier + max price Page of another stored set (30,000 offers) through the same pool, because in production hits and misses share it.
- Cleanup test: two stored sets of 1,000,000 offers each (about 1.88M `offer_carrier` rows each). Set A is expired, set B is valid. 4 reader threads read the first Page and a filtered Page of B, first for 8 s with no delete, then while `deleteExpired` removes A.
- Total runtime of the three runs of the test, about 15 min on a laptop. Each pool value was run at least twice.

## Pool size under concurrent cold searches

Wall time is from the start of the 8 searches to the last first Page. Because `complete` of every search starts after its staging and all searches stage at about the same speed, they finish close together, so median and p95 per search are about the wall time.

| `pool-size` | Wall, 8 searches (runs) | Offers/s | First Page reads of another set meanwhile |
|---|---|---|---|
| 4 | 46.3 s, 44.2 s | 52k, 54k | p95 3.6 and 1.5 ms, **max 19.0 s and 0.32 s**, 2.4k to 7.1k reads done |
| 6 | 50.1 s, 51.3 s, 49.6 s | 46k to 48k | p95 1.1 to 1.2 ms, **max 28.3 s, 29.5 s and 0.11 s**, 14k to 17k reads done |
| 8 | 55.8 s, 55.4 s | 43k | p95 5.3 and 33 ms, **max 44.1 s and 0.14 s**, 1.3k to 2.9k reads done |
| **10 (default)** | 58.0 s, 64.5 s, 65.5 s | 37k to 41k | p95 1.1 ms, max 161 ms and 102 ms, about 63k reads done |
| 20 | 57.0 s, 67.8 s | 35k to 42k | p95 1.2 ms, max 59 ms, 64k reads done |

(The first run of 4, 10 and 20 had the readers of an earlier version of the test without the concurrent hit reads, with wall times 46.3, 58.0 and 57.0 s. They agree with the table.)

Findings:

1. The database is the bottleneck, not the pool. More connections than about 4 give no more throughput: 4 connections are the fastest (about 45 s), 10 and 20 are 25 to 45 % slower because the 8 `complete` statements (about 40 s of `distinct on` sort and insert each when they run together) compete for the same CPU, I/O and `work_mem`.
2. A small pool does not fail, it starves the other users. Each `complete` holds one connection for its whole transaction. When the number of concurrent cold searches reaches the pool size, every connection is held by a `complete` and the readers of stored sets wait for the whole length of it. With 8 searches, pools of 4, 6 and 8 had first Page reads blocked for 19 to 44 s in one of two runs each (only 1.3k to 17k reads completed in the same time against 63k at pool 10 and 20). Pools of 10 and 20 had at least two free connections and a worst read of 161 ms. The Target is a p95 of 200 ms for the first Page; p95 itself stays low at every size because most reads are fast, so the maximum and the number of completed reads are the evidence.
3. Pool 20 buys nothing over 10 here: same throughput, same read behaviour, more connections open on the database.

## Decision on the pool

Keep `result-store.database.pool-size` = **10**. The data does not justify a change: it is the smallest of the sizes tested that kept the readers of stored sets served (max read 0.1 to 0.16 s) under 8 concurrent distinct cold searches, and a larger pool is not faster. Sizing rule from finding 2: the pool must be larger than the number of cold searches of distinct keys that can write at the same time, plus a few connections for reads. With the default 10, up to 8 or 9 concurrent distinct 300k-offer misses keep reads available. Raise `RESULT_STORE_POOL_SIZE` above the expected number of concurrent distinct misses if more are expected, and lower it only knowing that reads will wait behind a running `complete`.

No change to `application.yml`, `docker-compose.yml`, `ResultStoreProperties` or their tests.

Limits: one machine, Postgres in a container with its default configuration, writer driven directly (no HTTP, no Mock), 300k offers per search rather than 3M, so the `complete` transactions are about 40 s here and are longer for 1M per Provider. Run-to-run variation of the wall time is about 10 %. The 4, 6 and 8 maximum read waits vary a lot between runs (0.1 s to 44 s) because they depend on whether the reader gets a connection in the gap between two `complete` statements; the table lists both runs.

## Cleanup of an expired 1M set

Set A, 1,000,000 offers and 1,881,807 `offer_carrier` rows, deleted by `PostgresResultStore.deleteExpired` (`delete from result_set`, the V4 `before delete` trigger removes the offer, `offer_carrier` and `offer_staging` rows, `provider_status` cascades). Reads of set B (1,000,000 offers, not touched), pool 10, 4 reader threads. Two runs:

| | Run 1 | Run 2 |
|---|---|---|
| `deleteExpired` of A | 3,439 ms | 2,975 ms |
| First Page of B, delete idle | p50 0.75, **p95 1.08 ms**, max 27.8 ms (n=17,246) | p50 0.75, **p95 1.05 ms**, max 21.3 ms (n=17,223) |
| First Page of B, delete running | p50 0.76, **p95 1.13 ms**, max 7.8 ms (n=11,380) | p50 0.77, **p95 1.10 ms**, max 17.6 ms (n=10,415) |
| Carrier + max price Page of B, idle | p95 1.43 ms | p95 1.45 ms |
| Carrier + max price Page of B, running | p95 1.53 ms | p95 1.50 ms |

The slow test asserts that after the delete no row of set A remains in `result_set`, `offer`, `offer_carrier`, `offer_staging` or `provider_status`, and that set B keeps all its `offer` and `offer_carrier` rows and its `result_set` row. It does not assert timings: the numbers belong to the compose stack run of the harness.

## Partitioning decision (rule of the design)

Partition `offer`, `offer_carrier` and `offer_staging` by creation time only if, at 1M offers, (a) the delete of one expired set takes more than 30 s, or (b) the p95 of first-Page reads of another stored set while it runs is above 200 ms.

- (a) 3.0 to 3.4 s against 30 s: not met, a factor of about 9.
- (b) p95 1.1 ms while it runs against 200 ms, the same as with the delete idle: not met.

**Partitioning is not adopted.** No `created_on` column, no migration, no ADR section for it; ADR 0014 records these numbers. Revisit if a set grows well above 1M offers per search, if the delete is measured above 30 s on the target hardware, or if autovacuum after a delete is seen to hurt reads (the test measures the delete itself, not the vacuum that follows, and the sets had just been loaded, so the pages were in cache; a cold delete reads them from disk and takes longer).
