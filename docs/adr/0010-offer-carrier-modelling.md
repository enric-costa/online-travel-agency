# 0010. Offer carrier modelling

- Status: Accepted, amended by spec 016 (foreign key and primary key removed, see "Amendment")
- Date: 2026-12-13
- Spec: 012_cached_search_results

## Context

[ADR 0009](0009-result-store.md) stores each search-scoped Result_Set in Postgres. An offer is an itinerary that can have several segments, each operated by a carrier, so one offer can have several carriers. Spec 014 filters a stored set by carrier and by max price, and spec 013 pages through it with a keyset cursor on (final price, itinerary id). Spec 012 has to store the carriers now, so that 014 can filter on any carrier of an itinerary (Requirement 7.5). It does not add the carrier index (design, "Data models").

Constraints and evidence:

- The main read is the first page and every later page: offers of one Result_Set ordered by final price then id, using the keyset index `offer_keyset_idx` on (`result_set_id`, `final_price`, `id`).
- A carrier filter must return its matches in that same order and must stop after one page, without reading or sorting every match.
- A set can hold up to 1M offers and is written in bulk (Requirement 1.2). Sets expire and are deleted as a whole, so deletes cascade from `result_set`.
- An offer has a handful of distinct carriers, so a carrier row per offer is a small multiplier on the offer count.
- The segments are already stored as `jsonb` for reading back an offer. They are not a filtering structure.
- The decision is material because it is hard to change once a large table is populated and indexed, and because it fixes the shape of the query in spec 014.

## Options

### Option A: `offer_carrier` child table

- Description: One row per distinct carrier of an offer, with the primary key (`result_set_id`, `offer_id`, `carrier_code`) and a foreign key to `offer` with `on delete cascade`. Spec 014 adds an index for the carrier filter.
- Benefits:
  - A B-tree index can lead with `result_set_id` and `carrier_code`, so rows come out in index order. If price is denormalised into the child index as (`result_set_id`, `carrier_code`, `final_price`, `offer_id`), a carrier-filtered page is an ordered index range scan with `limit`. No sort is needed and the keyset condition is a range predicate on the same index.
  - A filter on several carriers is a union of ordered ranges. It uses standard B-tree access and standard SQL.
  - The carrier code is a normal column. It has a primary key, a foreign key and ordinary statistics, so the planner can estimate carrier selectivity per value.
  - Whether to denormalise the price is left open to spec 014 and can be measured then.
- Costs:
  - More rows to write: a few per offer in the same batch, so bulk writes of up to 1M offers carry a few million extra rows.
  - More storage and one more index to maintain.
  - A carrier filter has to join `offer_carrier` to `offer` (or carry the price in the child index) and de-duplicate offers that match several requested carriers.

### Option B: array column with a GIN index

- Description: A `carriers text[]` column on `offer`, with a GIN index for containment and overlap (`&&`) queries.
- Benefits:
  - One row per offer, so the write path and the storage are smaller and there is no join.
  - Overlap with a set of carriers is a single predicate and needs no de-duplication.
- Costs:
  - A GIN index has no price or id order. A carrier filter yields a bitmap of matches, which the executor then has to sort by final price then id. Keyset paging then needs a sort of every match for each page, or a scan of the (`result_set_id`, `final_price`, `id`) keyset index with the carrier test applied as a filter. The first is proportional to the number of matches and the second to the offers skipped, and neither stops after one page when the carrier is rare.
  - A GIN index cannot be restricted to one Result_Set by its leading column. Using `btree_gin` to add `result_set_id` helps lookup but not order. One GIN index spans every set, and a bulk load of up to 1M offers pays the GIN insertion cost, or relies on the pending list and its cleanup.
  - Deleting an expired set has to remove its entries from the shared GIN index, which adds vacuum work to the cleanup of every set.
  - The planner has weak selectivity estimates for array overlap, which makes plan choice less predictable.

### Option C: carriers only inside the `segments` jsonb

- Description: Filter with jsonb path or containment operators on `segments`, with or without a GIN index on the jsonb column.
- Benefits: No new column or table.
- Costs: It has the same ordering problem as Option B, a larger index, and the filter depends on the JSON layout. It makes a stored representation a query contract.

## Decision

Use Option A, the `offer_carrier` child table, with one row per distinct carrier of an offer.

The reason is index order. The product reads an ordered stream (final price, then id) and pages through it with a keyset cursor, and the carrier filter has to keep that order and stop after one page. A B-tree on the child table can carry the filter column and the sort columns in one index, so the filtered read is an ordered range scan. A GIN index answers "which offers match" but not "in what order", so the executor would need a sort over all the matches, and the cost of a page would grow with the size of the result set rather than the size of the page. That is the cost the keyset design (spec 013) is meant to avoid.

The write cost of Option A is bounded and acceptable. An offer has a few carriers, rows are inserted in the same 1,000-row batches as offers, and the cascade delete of an expired set removes them with the offers. The extra rows are small in comparison with the `segments` jsonb of the offer.

Spec 012 creates only the table, its primary key and its foreign key. The carrier index, and whether to denormalise the final price into it, are decided in spec 014 by measuring the query plan.

## Consequences

- Easier: carrier filtering that stays in price-then-id order and pages by keyset in index order. The schema is plain relational and each carrier value has its own statistics.
- Harder: each save writes one extra row per distinct carrier of every offer, and spec 014 has to de-duplicate offers that match several of the requested carriers (for example with `exists` or `distinct`).
- Operational: the extra rows and the future carrier index add storage that grows with the offer count and is removed with the set by the existing cascade.
- Risk: if 014 finds that a carrier-filtered page still needs the join to `offer` for the price, it can denormalise the price into the child table with a migration. This costs a larger child table and the duplication of one value, but it does not change the port.
- Revisit this decision if the filters become set-valued conditions with no order requirement (for example counting offers per carrier), or if measurements show that the extra rows dominate the write time of a 1M-offer set.

## Rejected alternatives

- Option B, array column with GIN: rejected because the index has no price or id order, so a filtered keyset page needs a sort of all matches or a scan that skips non-matching offers, and one shared GIN index adds write and vacuum cost for every set.
- Option C, carriers in the `segments` jsonb: rejected because it has the same ordering problem as Option B and turns the stored JSON layout into a query contract.

## Amendment (2026-12-13, spec 016): no row foreign key and no primary key on `offer_carrier`

The text above describes the schema of spec 012. Two parts changed, with the measurements in [ADR 0014](0014-large-volume-miss-path.md):

- **V4 removed the foreign keys.** The foreign key of `offer_carrier` to `offer` with `on delete cascade` (and the one of `offer` to `result_set`) is gone. A `before delete` trigger on `result_set` now deletes the rows of the set from `offer_carrier`, `offer` and `offer_staging`, so deleting an expired set still removes its carrier rows. The reason was write time: at 3,000,000 staging rows the two foreign key triggers cost 15.6 s (`offer` to `result_set`) and 42.4 s (`offer_carrier` to `offer`) of an 88 s ready statement (`docs/performance/tuning-notes-bulk-write-2026-12-13.md`). The statements "has a primary key, a foreign key and ordinary statistics" and "removed with the set by the existing cascade" now read: ordinary statistics, and removed with the set by the trigger. `provider_status` keeps its cascading foreign key.
- **V5 dropped `offer_carrier_pkey`** (`result_set_id`, `offer_id`, `carrier_code`). No query reads it: carrier pages scan `offer_carrier_keyset_idx` and join `offer` by its primary key, and the delete trigger reads by `result_set_id`, which the keyset index also leads with. Dropping it cut the isolated carrier insert from 19.7 s to 16.3 s (`docs/performance/index-review.md`). The writer inserts distinct carriers once per offer, so the database no longer needs to reject a duplicate carrier row, and it no longer does.

The decision itself (a child table with one row per distinct carrier, ordered by the keyset index) is unchanged. The carrier index decided in spec 014 is `offer_carrier_keyset_idx` (`result_set_id`, `carrier_code`, `final_price`, `offer_id`). Its measured cost on 1.67M offers is about 13 s of the insert, and it is the only access path for the carrier filter, with page plans of 0.5 to 1.3 ms at 1M (`index-review.md`, `plans-1m.md`).
