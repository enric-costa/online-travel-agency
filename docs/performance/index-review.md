# Index review (spec 016, task 8.4)

## Method

- Write cost per index: standalone `postgres:17-alpine` (defaults) with the schema of V1 to V4. A scratch table of 1,666,666 offers (the size of the stored set of `MemoryBoundSlowTest`) feeds `insert into offer ... order by id` (1.67M rows) and `insert into offer_carrier` (about 3.2M rows, two carriers per offer). Each variant: truncate, `checkpoint`, one timed insert. Single runs. The first variant also pays for a cold start, so differences under about 1 s are noise.
- End-to-end: `mvn test -Pslow -Dtest=MemoryBoundSlowTest` (1.67M stored, Backend `-Xmx512m`, log lines `Ready set` and `Search miss`), and `PostgresResultStorePlansAtOneMillionSlowTest` for the plans.
- Read side: `docs/performance/plans-1m.md` (plans at 1M and the index each query uses).

## Every index and constraint

| Index or constraint | Read by | Write cost (isolated insert, with / without) | Decision |
|---|---|---|---|
| `result_set_pkey` | Primary key lookups of the set, `provider_status` | One row per search, not measurable | Keep |
| `result_set_lookup_idx` | Key lookup of the newest ready set (`result_set_lookup_idx` in the plan table) | One row per search | Keep |
| `result_set_expiry_idx` | `deleteExpired` | One row per search | Keep |
| `offer_pkey (result_set_id, id)` | Join from the carrier path (`Index Scan` or `Bitmap Index Scan offer_pkey` in every carrier shape), uniqueness of an itinerary | 8.4 s with both `offer` indexes, 6.6 s with the keyset index only (so about 1.7 s for the primary key) | Keep |
| `offer_keyset_idx (result_set_id, final_price, id)` | First Page, forward and backward keyset, max price (6 of the 12 plan shapes) | 3.3 s with the primary key only, 8.4 s with both (about 5 s for this index), 2.2 s with no index | Keep |
| `offer_carrier_keyset_idx (result_set_id, carrier_code, final_price, offer_id)` | All carrier shapes, read as an ordered index only scan | The carrier insert is 16.3 s with this index alone against 3.3 s with none: the cost is 13 s, because rows arrive in `id` order and the index is ordered by carrier then price | Keep: it is the only access path for the carrier filter (plans in 0.5 to 1.3 ms) |
| `offer_carrier_pkey (result_set_id, offer_id, carrier_code)` | Nothing. No query reads it (carrier pages read the keyset index and join `offer_pkey`), and the delete trigger of V4 deletes by `result_set_id`, which the keyset index also leads with | 19.7 s with both indexes, 16.3 s with the keyset index only: about 3.3 s | **Dropped in V5** |

Notes:

- The `offer_carrier` primary key only enforced that a carrier appears once per offer. The writer never needs that check: `OfferRowMapper.carriersOf` returns distinct carriers, and the rows come once from the deduplicated winner set. Cost of the change: the database no longer rejects a duplicate carrier row written by buggy code. `offer_carrier` has no primary key afterwards.
- The primary key could instead have been turned into a unique keyset index. That keeps the guarantee but rebuilds the more expensive of the two indexes with a unique check, so it was not chosen.
- No other index is a candidate: the others have a reader in the plan tables and are small or cheap per row.
- `offer_staging` has no index by design (task 8.3 notes).

## Write time before and after (V5)

`MemoryBoundSlowTest`, three Providers with 1M offers each, 1,666,666 stored, Backend in `-Xmx512m`.

| Run | `dedup_insert_ms` | `dedup_ready_ms` |
|---|---|---|
| Before (V4), run 1 | 24,024 | 25,528 |
| Before (V4), run 2 | 21,085 | 22,635 |
| After (V5), run 1 | 21,871 | 23,807 |
| After (V5), run 2 | 20,943 | 22,492 |

`PostgresResultStorePlansAtOneMillionSlowTest` (1M offers, 1.9M carrier rows, one provider): `complete` 22.5 s before (task 8.2 run, V1 to V4) against 19.9 s after (dedup + insert 21.7 s against 19.1 s).

Reading: the end-to-end runs overlap (the spread between two runs of the same code is about 3 s, as large as the gain), so the end-to-end gain of V5 is 1 to 3 s of about 22 s (5 to 10 %). The isolated insert shows the gain without that noise: 3.3 s of the 19.7 s carrier insert (17 %) and less WAL. It is small but positive in every comparison, and the index has no reader, so it is dropped.

## Plans unchanged

`PostgresResultStorePlansAtOneMillionSlowTest` after V5 passes with the same plans as in `plans-1m.md`: no Seq Scan on `offer`, `offer_keyset_idx` for page shapes, `offer_carrier_keyset_idx` plus `offer_pkey` for carrier shapes, no unbounded sort. Execution times of the run: first Page 0.32 ms before and 0.12 ms after ANALYZE, one carrier + max price forward 1.29 and 0.62 ms, two carriers + max price backward 1.21 and 0.81 ms. The plan tests of specs 013 and 014 (`PostgresResultStoreFilterPlanTest` and the keyset plan test) are in the default `mvn test` run, which passes without changes.

## Remaining write cost

The ready statement stays at about 22 s for 1.67M offers. What is left is the `offer_carrier_keyset_idx` maintenance (about 13 s isolated, because carrier rows are inserted in `id` order and the index is ordered by carrier and price) and the `offer_keyset_idx` (about 5 s). Both are read paths of the Targets. Inserting the carrier rows ordered by `(carrier_code, final_price, offer_id)` would make that index build mostly sequential, but needs a second sort of 3.3M rows. That was not measured here and is a candidate if the write time becomes a Target.

## Deviation from the task text

The migration is `V5__drop_unused_indexes.sql`, not `V4__drop_unused_indexes.sql`: V4 was taken by `V4__bulk_write_without_row_foreign_keys.sql` (task 8.3). The design table also lists `offer_carrier` primary key as "candidate to drop" with a replacement path for the cascade delete as part of the evidence: V4 had already replaced the cascade with a delete trigger by `result_set_id`, which `offer_carrier_keyset_idx` serves, so no replacement is needed.
