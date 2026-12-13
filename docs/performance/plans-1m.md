# Query plans and statistics at 1M offers (spec 016, task 8.2)

## Method

- Standalone `postgres:17-alpine` (same image as `docker-compose.yml`, defaults: `shared_buffers` 128MB, `work_mem` 4MB), migrations V1 to V3 applied with psql in order. Container removed afterwards. No Maven or backend involved.
- One ready result set of 1,000,000 offers and 1,901,452 `offer_carrier` rows, written in the same shape and order as `PostgresResultSetWriter.complete`: rows inserted in `id` order (so heap order is uncorrelated with price), one carrier row per distinct carrier of the offer. Table sizes: `offer` 684 MB, `offer_carrier` 514 MB (with indexes).
- Distributions: prices `60 + 1400 * u^2.2` with two decimals, final price = base * 1.10; segments 1/2/3 (0/1/2 stops) at 20/55/25 %; 12 carriers with a skewed choice (the rarest has about 94k carrier rows); three providers.
- Autovacuum was switched off so the "before" state is deterministic: no statistics (`pg_stats` empty, `reltuples = -1`), no visibility map. That is the state of the first read after `complete()`, which does not run `ANALYZE`.
- Queries: `perf/sql/explain.sql` (the shapes of `PostgresResultStore.filteredPageSql`, custom plans, page size 50 plus one). Each run twice, the second (warm) run is reported. Position at the middle of the set (400.20), max price at three quarters (884.79), carriers IB and VY.

## Results

Execution time in ms, warm cache. Targets: first Page p95 200 ms, keyset 300 ms (database part only).

| Query | Plan | Before ANALYZE | After ANALYZE |
|---|---|---|---|
| Key lookup | Index Scan `result_set_lookup_idx` (Seq Scan + 1-row sort after ANALYZE, one row in the table) | 0.03 | 0.04 |
| First Page | Index Scan `offer_keyset_idx`, Limit, no Sort | 0.72 | 0.25 |
| Keyset forward | Index Scan `offer_keyset_idx`, no Sort | 0.44 | 0.25 |
| Max price, first | Index Scan `offer_keyset_idx`, no Sort | 0.06 | 0.04 |
| Max price, forward | Index Scan `offer_keyset_idx`, no Sort | 0.08 | 0.07 |
| Max price, backward | Index Scan Backward `offer_keyset_idx`, no Sort | 0.24 | 0.23 |
| One carrier + max price | Index Only Scan `offer_carrier_keyset_idx`, Nested Loop to `offer_pkey` | 0.91 | 1.47 |
| Two carriers + max price | Merge Append of two ordered index scans, Nested Loop to `offer_pkey`, no Sort | 0.45 | 0.51 |

First run on a cold buffer cache (first run in the container): first Page 1.0 ms, keyset 1.0 ms, one carrier 4.8 ms, two carriers 2.2 ms.

Extra patterns checked after ANALYZE:

| Pattern | Result |
|---|---|
| Generic plans (`plan_cache_mode = force_generic_plan`, what the JDBC driver reaches after five executions): first Page, forward, backward | Same indexes, no Sort, 0.15 / 0.64 / 0.43 ms |
| Generic plan, one carrier + max price + position | Same plan, 3.6 ms (cold) |
| Rare carrier (SN, 94k rows) with a tight price bound (<= 90, 16.6k rows) | Ordered scan of `offer_carrier_keyset_idx`, 5.2 ms |
| Carrier absent from the set | Index Only Scan returns zero rows, 0.13 ms, the join is never executed |

## Findings

1. Every page query on `offer` uses `offer_keyset_idx` with no Sort node, and every carrier query reads `offer_carrier_keyset_idx` in order and joins by primary key, with and without statistics, with custom and generic plans. The plans are chosen from the index shape, not from the estimates: the number of rows read is bounded by the Limit (page size + 1 rows per carrier branch).
2. All timings are far below the targets (worst case 5 ms against 200 ms and 300 ms). The database is not the bottleneck of reads at 1M.
3. Without statistics the estimates are the defaults (for example 11,188 rows for the first Page, bitmap heap scans for the primary key lookups). The shapes stay the same, only the primary key join uses a Bitmap Heap Scan instead of an Index Scan, and the difference in time is below 1 ms.
4. `ANALYZE` of the three tables takes about 0.55 s for this set (offer 439 ms, offer_carrier 91 ms, result_set 3 ms). That is added to the miss path, in or after the ready transaction, and gives no measurable gain in read time.

## Decision

No change to the writer or the schema is needed. `complete()` should not run `ANALYZE` and no statistics setting is needed:

- The plans without statistics already meet the intended shape (index, no sort) and the targets by more than an order of magnitude.
- It would add about 0.5 s per 1M-offer miss, and `ANALYZE` cannot run inside the ready transaction without holding it open longer (and a plain `ANALYZE` of `offer` would sample all sets, not only the new one).
- Autovacuum analyses the tables once enough rows were inserted, which is the normal path for later reads.

Revisit if a future change alters the shape of the queries (for example a new sort order) or if the plan tests of the slow test start to show a Sort or a Seq Scan on `offer` in the first read after `complete`.

## Slow test and end-to-end numbers (real writer)

`PostgresResultStorePlansAtOneMillionSlowTest` (`@Tag("slow")`, `mvn test -Pslow`, default image `postgres:17-alpine`, migrations V1 to V4) fills one ready set of 1,000,000 offers through `PostgresResultStore.begin`, the three Provider intakes (chunk size 1000) and `complete`, with a seeded distribution like the one above (prices `60 + 1400 * u^2.2`, markup 10 %, segments 1/2/3 at 20/55/25 %, 12 carriers with a skewed choice). It does not run `ANALYZE`, checks that `reltuples` of `offer` is not above 0, and explains each shape of `filteredPageSql` right after `complete` (`explain (analyze, format json)`, custom plans, page size 50 plus one, position at the middle of the set, max price at three quarters, carriers IB and VY). It asserts no Seq Scan on `offer`, the expected indexes (`offer_keyset_idx`; `offer_carrier_keyset_idx` and `offer_pkey` for carrier shapes) and no Sort node. Then it runs `ANALYZE` and repeats the same checks for the record. Write of 1M offers in this run: staging about 22.7 s (includes the Java generation of the offers), `complete` about 22.5 s (dedup + insert 21.7 s, status/ready 0.4 s, staging delete 0.4 s).

Execution time in ms (one run, warm):

| Query | Plan, first read after `complete` (no ANALYZE) | Before ANALYZE | After ANALYZE |
|---|---|---|---|
| First Page | Index Scan `offer_keyset_idx` | 0.31 | 0.11 |
| Keyset forward | Index Scan `offer_keyset_idx` | 0.39 | 0.18 |
| Keyset backward | Index Scan `offer_keyset_idx` | 0.36 | 0.18 |
| Max price, first | Index Scan `offer_keyset_idx` | 0.10 | 0.10 |
| Max price, forward | Index Scan `offer_keyset_idx` | 0.23 | 0.15 |
| Max price, backward | Index Scan `offer_keyset_idx` | 0.19 | 0.18 |
| One carrier, first | Index Only Scan `offer_carrier_keyset_idx`, Bitmap Heap/Index Scan `offer_pkey` | 1.00 | 0.49 |
| One carrier + max price, forward | same | 1.21 | 0.53 |
| One carrier + max price, backward | same | 1.15 | 0.53 |
| Two carriers, first | two Index Only Scans `offer_carrier_keyset_idx`, Bitmap Heap/Index Scan `offer_pkey` | 0.73 | 0.50 |
| Two carriers + max price, forward | same | 0.87 | 0.62 |
| Two carriers + max price, backward | same | 1.16 | 0.78 |

The numbers of the first runs of the same test vary by a few ms (for example one carrier, first: 1.0 to 4.2 ms; one carrier + max price, forward: 1.2 to 4.4 ms); all stay far below the targets (200 ms first Page, 300 ms keyset).

### Difference from the SQL-only result

The plans of the real writer match the SQL-only analysis with one exception. Two carriers with a max price and a position, backward, was planned in one run (no statistics) as `Limit` over `Sort` over `Unique` over `Sort` over `Append` of the two bounded, ordered carrier branches (each a Limit over a backward Index Only Scan of `offer_carrier_keyset_idx`), then a Nested Loop to `offer_pkey`. The `union` of the design (needed because an offer with two selected carriers appears in both branches) is deduplicated by sorting at most 2 x 51 = 102 rows (actual 102), takes about 1 ms, and never reads `offer`. Other runs and shapes chose a hash aggregate or ordered merge instead, with no Sort at all. The slow test therefore forbids a Sort everywhere except over the bounded union of a several-carrier shape (rows at most carriers x row limit). No Seq Scan on `offer`, no sort over the set and no unbounded read occurred in any run.

### Decision confirmed

The first read after `complete` already has the intended plans and meets the targets by more than two orders of magnitude, so no `ANALYZE` after ready and no statistics setting is added (the ANALYZE of the table takes about 0.5 s per 1M-offer miss and only turns the `offer_pkey` Bitmap Heap Scan into an Index Scan, a gain of under 1 ms). The only before/after figures for applying it are the two last columns above.
