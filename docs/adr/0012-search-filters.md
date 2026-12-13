# 0012. Search filters: max price and carrier

- Status: Accepted
- Date: 2026-12-14
- Spec: 014_search_filters_and_ui

## Context

Spec 013 pages through a stored Result_Set with a signed Cursor, in the fixed order of final price then itinerary id. Spec 014 adds two optional filters to the Search_API, `maxPrice` and `carrier`, and the UI to set them. The filters must work on sets of up to 1M Offers, and a filtered Page must cost about the same as an unfiltered one.

Facts that shape the decisions:

- A stored Result_Set is immutable and is the outcome of one aggregation for one Search_Key (date, origin, destination). Calling Providers is the expensive part of a search.
- `offer_carrier` (ADR 0010) holds one row per distinct carrier of an Offer. The mock data has no marketing versus operating carrier distinction.
- The keyset index `offer_keyset_idx` on (`result_set_id`, `final_price`, `id`) serves unfiltered Pages as a range scan with no sort (ADR 0011).
- ADR 0010 left two points to this spec: the carrier index, and whether to denormalise the final price into it.
- A Cursor of spec 013 holds a Sort_Position only, so on its own it does not say which filter produced the Page.
- Cursors live at most one TTL (5 minutes by default).

## Options

The decision has five parts. The first four are small, the carrier index is the material one.

### Part 1: where filters sit relative to the Search_Key

#### Option A: filters are part of the Search_Key

- Description: Each filter combination is its own stored Result_Set.
- Benefits: Each stored set is exactly what the user sees. No filter is needed in the Page query.
- Costs: Changing a filter looks up a different key, misses the store and calls every Provider. Filter combinations multiply the stored data and the provider cost.

#### Option B: filters are read-time parameters of the Page query

- Description: The Search_Key stays (date, origin, destination). The filter is applied in the database over the stored set, before the keyset condition and before the limit.
- Benefits: One stored set serves every filter combination. Changing a filter never calls a Provider. The TTL, the lookup and the save do not change.
- Costs: The Page query needs filter support and an index for it.

### Part 2: carrier semantics

#### Option A: any segment

- Description: An Offer matches when at least one segment is operated by a requested carrier.
- Benefits: Matches the `offer_carrier` rows, which already hold the distinct carriers of an Offer. No extra data. Easy to explain.
- Costs: An Offer with one requested-carrier segment and other carriers still matches.

#### Option B: every segment

- Description: An Offer matches only when all its segments are operated by requested carriers.
- Benefits: Strict "fly only with these airlines" reading.
- Costs: Needs a different query (a not-exists over the other carriers, or a count comparison), which cannot be served by a leading-carrier ordered index scan.

#### Option C: first or marketing carrier

- Description: Match only the carrier that sells the itinerary.
- Benefits: Matches how airlines market a ticket.
- Costs: The mock data has no such field, so it would be invented.

### Part 3: max price

Inclusive (`<=`) on the final price, markup included, against exclusive (`<`) or on the base price. Inclusive matches the usual reading of "up to a price". The final price is the only price the user sees, and the base price is never exposed.

### Part 4: the Cursor and the filter

#### Option A: the Cursor does not carry the filter

- Description: The client repeats the filter with every Cursor, and the server uses the request filter.
- Benefits: Smaller Cursor.
- Costs: A client can send a Cursor with other filters. The position then belongs to a different filtered sequence, and the user sees skipped or repeated Offers without any error.

#### Option B: the Cursor carries the filter and the server compares it

- Description: The signed payload holds the filter. A Cursor sent with a different filter is rejected.
- Benefits: A Page cannot be mixed with another filter set. The check needs no store read.
- Costs: A larger Cursor, a new payload version, and the invalidation of old Cursors.

### Part 5: carrier index

All options must serve a carrier-filtered Page in Sort_Position order with a cost that depends on the Page_Size, not on the size of the set.

#### Option A: semi-join driven by the keyset index

- Description: No new index. Scan `offer_keyset_idx` in order and test each Offer with `exists (select 1 from offer_carrier ...)`.
- Benefits: No migration, no extra write cost, no duplicate Offers.
- Costs: The scan reads Offers in price order and discards those that do not match. For a rare carrier (about 1 percent), a Page reads about 100 rows per row returned, and a carrier that is absent reads the whole set. The cost depends on the selectivity of the carrier and the size of the set, not on the Page_Size. A probe of `offer_carrier` per scanned row adds to it.

#### Option B: array column with a GIN index

- Description: As in ADR 0010 Option B, `carriers text[]` on `offer` with a GIN index and an overlap predicate.
- Benefits: One row per Offer and no de-duplication.
- Costs: GIN has no price or id order, so a Page needs a sort of all matches or a scan of the keyset index with a filter. Both depend on the size of the set. One shared index spans every set, adds write and vacuum cost, and the planner estimates overlap selectivity poorly. The facts of ADR 0010 have not changed.

#### Option C: `offer_carrier` with the final price denormalised and a composite index, bounded branches per carrier

- Description: Migration V2 adds `final_price` to `offer_carrier` and the index (`result_set_id`, `carrier_code`, `final_price`, `offer_id`). One carrier is an ordered range scan of that index. Several carriers use one ordered branch per carrier, each limited to Page_Size plus one rows, merged with `UNION` (which removes duplicates) and limited again. Only the Page's rows are joined to `offer` by primary key.
- Benefits: The order comes from the index, so there is no sort step for one carrier and the keyset condition is a range predicate on the same index. Rows read depend on the Page_Size and the number of carriers (at most 10), not on the set. The planner has ordinary statistics per carrier value. The index does not need the `offer` table to produce the order.
- Costs: One extra column and index on `offer_carrier`, which means more storage and write cost (a few rows per Offer). The price is stored twice, so the save must write it in every carrier row. A migration must backfill existing rows. The several-carrier query has a final sort of at most (carriers x (Page_Size + 1)) rows.

## Decision

1. **Filters are not part of the Search_Key** (Part 1, Option B). One Result_Set serves every filter combination, and changing a filter calls no Provider. The lookup of a ready set, the save and the TTL do not include the filter.
2. **A carrier filter matches on any segment** (Part 2, Option A). An Offer matches when at least one of its distinct carriers is in the filter. The reasons are that `offer_carrier` already represents exactly this, the mock data has no marketing or operating distinction, and the "any" reading is served by a leading-carrier index. "Every segment" is a different product question and would need a different query shape.
3. **Max price is inclusive and applies to the final price.** An Offer matches when its final price (markup included) is less than or equal to the Max_Price. `maxPrice=0` is valid. The base price is never compared or exposed.
4. **The Cursor is bound to the filter** (Part 4, Option B). The signed payload holds the Max_Price and the sorted carrier codes. The Cursor version moves from 1 to 2. The Search_API compares the filter of the Cursor with the filter of the request and answers 400 `INVALID_CURSOR`, without reading the store, when they differ. Filters are compared by value: `200` equals `200.00`, and carrier order, case and repeats do not matter, because the filter is normalised when it is built. Next and previous Cursors carry the filter of the Page they come with. Version 1 Cursors, and any other version, are rejected with `INVALID_CURSOR`. They live at most one TTL, so no migration path is worth its complexity, and the error is the same as for any invalid Cursor.
5. **Carrier index: Option C.** A Page for one carrier is an ordered scan of the carrier index, joined to `offer` by primary key for the Page's rows only. A Page for several carriers reads at most Page_Size plus one rows from each carrier branch, merges them with `UNION` and keeps the first Page_Size plus one.
   - Correctness of the bound: an Offer that belongs to the first Page_Size plus one distinct matches in the merged order is within the first Page_Size plus one rows of every branch that contains it, so limiting each branch loses nothing. The extra row still decides `hasMore`.
   - An Offer matching several requested carriers appears in several branches with the same (final price, offer id), so `UNION` returns it once. This also holds when the Page boundary falls between its copies.
   - The Max_Price is an additional bound on the same index (`final_price <= ?`). When only a Max_Price is requested, the query uses the spec 012 keyset index on `offer` with the bound as a condition, because no carrier is involved.
   - The SQL text is fixed: one template for no carrier, one for one carrier, and one for n carriers repeated up to the limit of 10. Filter values are bound parameters and are never concatenated. There is no `OFFSET`.
   - Existing rows are backfilled by the migration (`update ... from offer`), then the column is set `not null`. The save writes the price into every carrier row.
6. **Offers matching several requested carriers are returned once**, by the `UNION` above, and by the fact that the in-memory filter tests a set intersection.

The in-memory evaluation (`OfferFilter.matches`, used on a cache miss, a failed save, a failed read and when the store is disabled) and the SQL must select the same Offers. A reference-model property test checks it over generated sets.

## Consequences

- Positive: Changing a filter is a cheap read of the stored set. No Provider is called.
- Positive: A filtered Page costs one index range scan per carrier branch plus a primary-key join of at most Page_Size rows, whatever the size of the set or the rarity of the carrier.
- Positive: Every Page except the last is full, because the filter is applied before the limit.
- Positive: A Cursor can never be used with another filter, and the rejection needs no store read.
- Negative: `offer_carrier` gets a column and an index. A few rows per Offer carry the duplicated price, which adds storage and write time for large sets, and V2 must rewrite existing rows.
- Negative: Version 1 Cursors become invalid after the upgrade. A user who holds one sees a 400 and must repeat the search. The exposure is at most one TTL.
- Negative: No total count of matches, as in ADR 0011, because a count of a filtered set is a scan.
- Negative: The any-segment reading cannot express "only these airlines".
- Negative: The several-carrier query is more complex than the one-carrier query, and its branch count is capped at 10 distinct carriers.
- Risk: The planner may not choose the carrier index on small sets. Mitigation: `EXPLAIN` tests on a set large enough (200,000 Offers with a skewed carrier mix), asserting the index, no sort node above the one-carrier scan, and a bounded row count for several carriers.
- Risk: The price in `offer_carrier` drifts from the price in `offer`. Mitigation: it is written once, in the same save, sets are immutable, and a property test checks that every carrier row holds the price of its Offer.

### Revisit when

- Users need "only these carriers" semantics, which needs a new query shape.
- The cap of 10 carriers is too low, or measurements show the n-branch query is slower than another plan for many carriers.
- The write cost of the extra rows matters for 1M-Offer sets. Spec 016 measured it: `offer_carrier_keyset_idx` costs about 13 s of the insert of 1.67M offers, and the plans at 1M take 0.5 to 1.3 ms (`docs/performance/index-review.md`, `plans-1m.md`; [ADR 0014](0014-large-volume-miss-path.md)). Since V5 `offer_carrier` has no primary key and, since V4, no foreign key to `offer`.
- A total count of matches becomes necessary.

## Rejected alternatives

- Part 1, Option A (filters in the Search_Key): rejected. Each filter change would miss the store and call every Provider, and filter combinations would multiply the stored data.
- Part 2, Option B (every segment): rejected. It needs a query that the leading-carrier index cannot serve in order, and the requirement is the simpler "any segment" reading.
- Part 2, Option C (marketing carrier): rejected. The data has no such field.
- Part 4, Option A (Cursor without the filter): rejected. A Cursor used with another filter would silently skip or repeat Offers.
- Part 5, Option A (semi-join driven by the keyset index): rejected. Its cost depends on the selectivity of the carrier and the size of the set. A rare or absent carrier makes the scan read most of the set, which is the cost keyset paging is meant to avoid.
- Part 5, Option B (array column with GIN): rejected for the reasons of ADR 0010. The index has no order, so a Page needs a sort of all matches or a filtered scan, and one shared index adds write and vacuum cost.
- Keeping version 1 Cursors valid with an empty filter: rejected. It would keep a second payload format alive for at most 5 minutes of benefit.
