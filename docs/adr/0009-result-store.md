# 0009. Result store

- Status: Accepted, amended by spec 016 (schema changes and measured numbers, see "Amendment")
- Date: 2026-12-13
- Spec: 012_cached_search_results

## Context

Every search aggregates live today. The Backend queries the three Providers, then deduplicates, validates and prices the offers. A repeated search repeats all the provider calls. Spec 012 adds a store for the outcome of an aggregation, so that a repeated search is answered without calling the Providers until a TTL expires. Later specs build on it: cursor pagination (013), max price and carrier filters (014), stale serving and stampede protection (015), and streaming, large volumes and index tuning (016). The choice of technology is hard to change once those specs depend on it, so it is recorded first. No spike was done: the decision rests on the access patterns below and on documented behaviour of the options, not on measurements.

### What is stored

- Search-scoped Result_Sets, one per Search_Key (date, origin, destination).
- The offers after deduplication, validation and markup, so one cheapest offer per itinerary with its final price. Each offer keeps its provenance: base price, markup percent, winning Provider and the Provider's offer id.
- The carriers and segments of each offer.
- The Provider_Statuses of the aggregation (provider, status, elapsed time), the partial flag, the offer count, `created_at` and `expires_at`.

Nothing else is stored. There is no user data, no booking and no data that must survive for longer than the TTL. The data can always be rebuilt by a live aggregation, so losing it costs only provider calls.

### Access patterns

1. Key lookup: find the newest ready Result_Set for a Search_Key that has not expired.
2. Filters by max price and by carrier on the offers of one Result_Set (spec 014). A filter on any carrier of an itinerary is needed.
3. Sort by final price, then by itinerary id, as a total order.
4. Keyset pagination over that order (spec 013), so a page costs the same at any depth and the page boundary survives equal prices.
5. Bulk write of up to 1M offers per Result_Set (spec 016), made visible only when complete.
6. TTL expiry: a Result_Set stops being served at `expires_at`, and expired sets and their offers are deleted.

Reads dominate writes by the hit ratio. Writes are bursts of many rows for one key. The data is relational in shape: a set has many offers, an offer has several carriers and a set has a status per Provider.

### Constraints

- The Compose_Stack must start with one command and the project is run by reviewers on a laptop, so every extra service has a cost for them.
- The domain must not depend on the store technology ([architecture principles](../../.kiro/steering/architecture.md)), so a change must stay possible behind a port.
- A stored result may be stale for the length of the TTL. That is accepted and is recorded in `SOLUTION.md`.

## Options

### Option A: Postgres

- Description: Result_Sets and offers in relational tables. The offer table has the primary key (`result_set_id`, `id`) and a keyset index on (`result_set_id`, `final_price`, `id`). Expiry is a column checked on read and a cleanup job deletes expired rows.
- Benefits: Keyset pagination, sort by price then id and range filters are what a B-tree index does. Data lives on disk, so size is limited by disk and not by RAM, which suits 1M rows per set. Transactions let a set be written as `building` and become `ready` in one step. Foreign keys with cascade delete remove a set with its offers (as designed in spec 012; since V4 a `before delete` trigger does this, see "Amendment"). Migrations give a reviewable schema. SQL gives flexible filters for spec 014 without a new query language.
- Costs: A new service in the Compose_Stack. Expiry is not built in, so a cleanup job is needed. Reads from disk and buffer cache are slower than from RAM. Bulk writes of 1M rows need batching.

### Option B: Redis with the Redis Query Engine

- Description: Each offer is a JSON or hash document, indexed by the Query Engine (RediSearch) for filters, sort and cursor-based reads, with a key TTL for expiry.
- Benefits: Reads from memory are the fastest of the options. Key expiry is built in. Filtering and sorting are available through the Query Engine.
- Costs: The whole data set and its indexes must fit in RAM, and up to 1M offers per set across many keys multiplies that. Sorted, filtered pagination goes through the Query Engine, whose cursor and large-offset behaviour has limits that would have to be designed around, and it is an extra module with its own query language. There are no multi-row transactions with a ready flag as in SQL, so the `building` to `ready` protocol must be built by hand. Persistence is optional and weaker by default. Expiry of a key does not remove the entries of a set as a unit unless every offer is its own key with its own expiry. It would be a new technology for the team and for reviewers.

### Option C: Postgres plus Redis

- Description: Postgres holds the sets and Redis holds hot pages or hot keys in front of it.
- Benefits: Postgres durability and flexible queries, with memory speed for the hottest reads.
- Costs: Two stores to run, two failure modes, and invalidation and consistency between them. Without a measured need for the second layer it is complexity for an unproven gain.

### Option D: Embedded database (for example H2 or SQLite)

- Description: A database inside the Backend process, with the same relational model.
- Benefits: No extra service. Indexes and SQL are available.
- Costs: The store is private to one Backend instance, so it cannot be shared and does not survive a container replacement unless a volume is added. It does not show the model a deployed system would use. SQLite has no good Java server story, and a single writer limits bulk writes. It gives no path to scaling out the Backend.

### Option E: In-process cache (for example a map or Caffeine)

- Description: Result_Sets held in the Backend heap with a size limit and a TTL.
- Benefits: The simplest and fastest option, with no new service and no serialisation.
- Costs: A heap limit makes 1M offers per set unrealistic, and every set competes with the application for memory. It is lost on restart and not shared between instances. Sorted, filtered keyset pagination must be written by hand over in-memory structures. It cannot meet the access patterns for large sets.

## Decision

Postgres, behind a domain port, is the Result_Store.

1. **Access patterns fit the relational index.** Patterns 2, 3 and 4 are one ordered index scan over (`result_set_id`, `final_price`, `id`). A page of any depth starts from a key and reads a bounded range. Carrier filters are a join on a child table whose index is designed in spec 014. The ordering is a total order that is the same in memory and in SQL by using byte order for the id.
2. **The volume is bounded by disk, not RAM.** Up to 1M offers per set and many sets would put the whole data set and its indexes into memory in Redis. With Postgres the working set is the hot part in the buffer cache and the rest stays on disk.
3. **A set becomes visible only when complete.** The `building` to `ready` step in a transaction gives the all-or-nothing visibility that pattern 5 needs, with no custom protocol. Deleting the `result_set` row gives pattern 6 as one operation per set (a cascade in spec 012, a `before delete` trigger since V4).
4. **The cost is acceptable.** One more service in the Compose_Stack is a small price for reviewers, and a cleanup job for expiry is a short scheduled delete. Redis would also add a service, and the second technology of Option C would add two.
5. **Simplicity.** A single storage technology and plain SQL keep the system easy to read and operate. A second layer needs evidence that this project does not yet have.

### The RAM estimate is not measured

The argument that Redis needs far more memory than Postgres for the target volume is an estimate from the shape of the data (offers with segments and several indexes held entirely in RAM, for many sets of up to 1M offers). It was not measured. No spike with Redis or the Query Engine was run, and no load test compares the two. The decision does not rest on this estimate alone: the pagination, transaction and expiry fit above stand without it. If the estimate is wrong by a wide margin, the decision is weakened but not reversed, and the conditions below say what would change it.

### The stored set is the cache

There is no separate cache layer. The stored Result_Set is the cache. It only avoids Provider calls. It never replaces the aggregation logic: the stored offers are exactly the output of the live aggregation (deduplicated, validated, marked up) and are never re-priced or re-filtered on a read. A miss, an expired set, a `building` set and a store error all fall back to the live aggregation. The store never makes a search fail.

### When Redis would be the better choice

- Measured latency of key lookup or first page from Postgres misses a target that users notice, even after index tuning (spec 016), and memory-speed reads would fix it.
- Result_Sets are small and short-lived enough that the whole working set fits comfortably in RAM, so the memory cost is not an issue.
- Hit rates are so high and reads so frequent that the load on Postgres, and not the aggregation, is the bottleneck.
- Many Backend instances need a shared hot cache with built-in per-key expiry, and the data is not required to be sorted and paged in a range.
- The team already runs and monitors Redis in production, so the new-service cost no longer applies.

In that case the first step is not to replace Postgres but to add Redis as a read-through decorator in front of it (Option C), driven by measurements.

## Consequences

- Positive: One storage technology with a schema under version control, and indexes that match the ordering, filters and pagination of the next specs.
- Positive: A set is visible only when complete, and deleting it removes its offers.
- Positive: Disk size and not RAM limits the stored volume.
- Positive: With the store disabled by a setting the Backend starts without a database and behaves as in spec 011.
- Negative: A new Postgres service for the Compose_Stack and for the tests, which need Docker for Testcontainers.
- Negative: Cleanup of expired sets is the job of the application, and the table grows until it runs.
- Negative: A hit costs a database read. It is slower than memory and is accepted until measurements say otherwise.
- Negative: A cached result can be stale for the TTL. The markup and the validation thresholds are baked into the stored set. This is documented as a trade-off in `SOLUTION.md`.
- Risk: The RAM argument against Redis is unmeasured. Mitigation: the decision is justified by the access patterns, and the revisit conditions name the evidence that would change it.
- Risk: A change of technology could spread through the code. Mitigation: containment by the port, below.

### Containment by the port

The Result_Store_Port is a domain interface in domain terms: find a ready set by Search_Key, save a Result_Set and read a bounded first page. It uses domain types only and no SQL, rows, JSON or driver types. The Postgres adapter in the infrastructure package implements it, and the Cached_Search decorator in the domain depends only on the port. The domain package does not depend on the adapter, the JDBC driver, the migration tool or Spring, which an ArchUnit rule checks. The adapter is wired at the composition root. A move to Redis, to Postgres plus Redis, or to another store means a new adapter, or a decorator implementing the same port, with no change to the domain rules. Later specs add keyset and filter methods to the port in domain terms, so each addition has to be expressible without storage-specific types. A technology whose ordering or visibility rules differ must reproduce the order by price then id and the all-or-nothing visibility of a set.

### Revisit when

- Measurements of the first page or the key lookup, after index tuning, miss the target (see the Redis conditions above).
- The volume per set or the number of stored sets grows until the Postgres storage or the cleanup cost becomes a problem.
- The Backend runs in several instances and the database becomes the shared bottleneck.
- Spec 016 shows that bulk writes or pagination cannot meet their goals on Postgres.

## Rejected alternatives

- Option B (Redis with the Redis Query Engine): rejected for now. It must hold the full data set and indexes in RAM, its sorted and filtered pagination over very large sets needs more design than a B-tree index, the ready-when-complete step and cascading expiry must be built by hand, and it adds a technology new to this project. It is the better choice under the conditions above.
- Option C (Postgres plus Redis): rejected for now. Two stores, two failure modes and invalidation between them, with no measurement that shows the need. It stays the first step if the need appears.
- Option D (embedded database): rejected. The store would be private to one Backend instance, would not be shared or kept across instances, and does not show a deployable model.
- Option E (in-process cache): rejected. The heap cannot hold sets of up to 1M offers, the data is lost on restart and not shared, and sorted, filtered keyset pagination would have to be written by hand.

## Amendment (2026-12-13, spec 016): schema changes and measured numbers

Spec 016 measured the Postgres store at 1M offers. The decision stands: no measurement met a condition for Redis, and the Result_Store_Port was not touched. The schema changed in three migrations, decided in [ADR 0014](0014-large-volume-miss-path.md):

- **V3** adds `offer_staging`, an unindexed table where the streaming writer puts priced offers until the set is completed.
- **V4** drops the row foreign keys of `offer`, `offer_carrier` and `offer_staging` to their parents (`result_set` and `offer`) and adds a `before delete` trigger on `result_set` that deletes the rows of the set from those three tables. It also makes `offer_staging` unlogged. `provider_status` still has its cascading foreign key. The cascade described in Option A and in decision 3 is now this trigger. The database no longer enforces referential integrity on the three tables, because only the writer writes them.
- **V5** drops `offer_carrier_pkey`. `offer_carrier` has no primary key afterwards. The primary key (`result_set_id`, `id`) of `offer` and the indexes `offer_keyset_idx` and `offer_carrier_keyset_idx` stay.

### Measured numbers

One laptop (Apple M1 Pro, 10 cores, 32 GiB, Docker 10 CPUs and 7.7 GiB), `postgres:17-alpine` with default settings, one Backend with `-Xmx512m`. Offers are generated with a seeded distribution (prices `60 + 1400 * u^2.2`, markup 10 %, 1 to 3 segments, 12 carriers). Single runs unless stated.

| Measure | Number | Source |
|---|---|---|
| Plans at 1M offers (1,000,000 offers, about 1.9M carrier rows), database execution, first read after ready without `ANALYZE` | First Page 0.31 ms, keyset 0.36 to 0.39 ms, max price 0.10 to 0.23 ms, one carrier 1.0 to 1.21 ms, two carriers 0.73 to 1.16 ms. All use `offer_keyset_idx` or `offer_carrier_keyset_idx`, no Sort over the set, no Seq Scan on `offer` | `plans-1m.md` |
| Same after `ANALYZE` | First Page 0.11 ms, one carrier 0.49 to 0.53 ms, two carriers 0.50 to 0.78 ms | `plans-1m.md` |
| Worst observed page query at 1M | 5.2 ms (rare carrier, tight price bound, SQL-only run) | `plans-1m.md` |
| Cold buffer cache, first run | First Page 1.0 ms, one carrier 4.8 ms | `plans-1m.md` |
| `ANALYZE` of the three tables of a 1M set | about 0.55 s, not run after ready | `plans-1m.md` |
| HTTP p95 on the harness stored set (17,893 offers, not 1M) | First Page 2.1 ms, filtered keyset 2.3 ms | `final-report-1m-2026-12-13.md` |
| Miss with 3 x 1M offers (1,666,666 stored), client side | 93.9 s at the starting point, 49.1 s after V4, 45.7 s with unlogged staging, 42.1 s in the final run (fetch and staging 19.4 s, dedup and ready 22.6 s, first Page 5 ms) | `tuning-notes-bulk-write-2026-12-13.md`, `final-report-1m-2026-12-13.md` |
| Backend heap at 3 x 1M | Completed with no `OutOfMemoryError`. Sampled peak 225 MiB (final run), 158 to 166 MiB (earlier run) | `final-report-1m-2026-12-13.md`, `tuning-notes-bulk-write-2026-12-13.md` |
| Cost of the row foreign keys in the ready statement (3M staging rows) | 58 s of 88 s | `tuning-notes-bulk-write-2026-12-13.md` |
| Carrier insert, 3.2M rows, with and without `offer_carrier_pkey` | 19.7 s and 16.3 s | `index-review.md` |
| Index write cost on 1.67M offers | `offer_pkey` about 1.7 s, `offer_keyset_idx` about 5 s, `offer_carrier_keyset_idx` about 13 s | `index-review.md` |
| Delete of an expired 1M set (1,881,807 carrier rows) | 3.0 to 3.4 s (two runs) | `pool-and-cleanup.md` |
| First Page p95 of another 1M set while that delete runs | 1.10 to 1.13 ms (1.05 to 1.08 ms idle) | `pool-and-cleanup.md` |
| Pool size under 8 concurrent cold searches of 300k offers | Pool 10 kept the maximum read wait at 102 to 161 ms. Pools 4, 6 and 8 had waits of 19.0 s to 44.1 s in one of two runs each | `pool-and-cleanup.md` |

What this does not show: the HTTP p95 of a first Page on a stored 1M set was not measured (the Mock returns only the searched route and date), the vacuum after a delete was not measured, and nothing was measured with several Backend instances or on other hardware.

### Effect on the revisit conditions

- The first Page and the key lookup from Postgres are far below the Targets (database part 0.1 to 5 ms against 200 ms and 300 ms), so the Redis condition on latency is not met.
- Bulk writes of 1M offers per Provider meet their goals on Postgres. The miss at 3 x 1M is 42.1 s on the final code, and the heap target holds.
- Cleanup of an expired 1M set is 3.0 to 3.4 s with no effect on reads, so the cleanup cost condition is not met. Partitioning was considered and not adopted (ADR 0014).


## Amendment (2026-12-14): migrations squashed

The schema had never been deployed, so migrations V1 to V5 were squashed into one `V1__result_store.sql` with the same final schema, and `provider_status` was folded into `result_set` as a `provider_statuses jsonb` column (three small entries per set, always read with the set). There are now four tables: `result_set`, `offer`, `offer_carrier` and `offer_staging`. The V2 to V5 labels in this ADR, in [ADR 0010](0010-offer-carrier-modelling.md), [ADR 0012](0012-search-filters.md), [ADR 0014](0014-large-volume-miss-path.md) and in `docs/performance/` name the steps that were measured, and they are kept as the history of the decisions.

## Amendment (2026-12-14): in-memory deduplication

[ADR 0015](0015-deduplicate-in-memory.md) replaced the streaming write of ADR 0014. The store now receives an already deduplicated, validated and priced set and writes it in one pass. The `offer_staging` table, the delete trigger and the removal of the foreign keys are gone: `offer` and `offer_carrier` have their foreign keys with `on delete cascade` again, and `offer_carrier` has its primary key. The schema has three tables: `result_set`, `offer` and `offer_carrier`. The numbers of the Amendment above were measured on the previous design.
