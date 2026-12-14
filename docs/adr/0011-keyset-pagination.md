# 0011. Keyset pagination

- Status: Accepted
- Date: 2026-12-13
- Spec: 013_keyset_pagination

## Context

Spec 012 stores every Result_Set in Postgres and returns only the first N Offers, with no way to reach the rest. Spec 013 replaces that interim bound with pagination, so a user can browse a Result_Set that holds up to 1M Offers, one Page at a time, forward and backward.

Facts that shape the decision:

- A stored Result_Set is immutable. It is written once as `building`, becomes `ready` in one step and is never updated. Offers do not appear, disappear or change price while a user pages through it.
- Offers have a total order: final price ascending, then itinerary id ascending (byte order). The itinerary id is unique within a set, so the pair is unique.
- Spec 012 already created the keyset index `offer_keyset_idx` on (`result_set_id`, `final_price`, `id`), which matches that order.
- Spec 014 adds filters, and spec 016 deals with large volumes and index tuning. A pagination method that needs a count of a filtered set would make filters expensive.
- The ordering is fixed. Users do not choose a sort order (out of scope).

## Options

### Option A: Offset pagination

- Description: The client sends a page number or an offset. The query is `order by final_price, id limit n offset k`.
- Benefits: Simple to explain and to implement. Users can jump to any Page N. A total count gives a "page x of y" display.
- Costs: `OFFSET k` makes Postgres read and discard k rows before it returns the Page, even with the keyset index, so the latency of a Page grows with its depth. A total count is a second query that scans every row of the set, or of the filtered set once spec 014 exists.

### Option B: Keyset (cursor) pagination

- Description: Each Page response carries opaque Cursors. A Cursor holds the Result_Set id, a direction and the Sort_Position (final price, itinerary id) of the last or first Offer of the Page. The next Page is `where (final_price, id) > (?, ?) order by final_price, id limit n + 1`. The previous Page uses `<` and the reverse order, and the adapter restores the ascending order.
- Benefits: Each Page is one range scan that starts at a key in the keyset index, so its cost does not depend on depth. No count is needed: the extra row (`limit + 1`) tells whether more Offers exist in the direction read. Ties on price are safe because the position includes the unique id.
- Costs: Users can go to the next or previous Page, not jump to Page N. No total is available. A Cursor is tied to the Result_Set, so deep paging is bounded by the TTL of the set. The Cursor needs an encoding and integrity protection.

## Decision

Keyset pagination, in the fixed order of final price ascending then itinerary id ascending.

### Why keyset, and why not "rows change while paging"

The usual argument for keyset is that rows are inserted or deleted while a user pages, so offset skips or repeats rows. That argument does not apply here, because a stored Result_Set is immutable. It is not the reason for this decision.

The reasons are:

1. **`OFFSET n` scans and discards n rows.** The latency of a deep Page grows with its depth. On a 1M-Offer set the last Pages are the slowest under offset. A keyset Page starts from a key, reads `limit + 1` rows and stops, so its latency does not grow with depth. The `EXPLAIN` test (`PostgresResultStorePlanTest`) shows that the Page query uses `offer_keyset_idx` with no sort node, so it is a range scan from a key.
2. **Keyset needs no count.** Offset UIs usually pair with a total count, which scans the whole set, and spec 014 will make that a filtered set. Keyset decides whether a neighbouring Page exists from the one extra row, or from the direction of travel, with no count query.

### The cost, accepted

Users can move to the next or previous Page. They cannot jump to Page N, and there is no "page x of y". This suits a ranked list of the cheapest Offers, where a user rarely needs Page 400, and the frontend (spec 014) shows next and previous controls.

### Total count: omitted

The Search_API returns no total. Reasons:

- Counting the Offers of a set is a scan of all its rows, and it is the cost that keyset is chosen to avoid.
- Spec 014 adds filters. A total for a filtered set would need a count per filter combination, which cannot use a stored `offer_count`.
- A Page reports only what is cheap and certain: the number of Offers it holds, and whether a Next_Cursor and a Previous_Cursor exist.

The response never contains a total, so a later change that adds one is a deliberate contract change.

### Expired Cursor: 410 Gone

A Cursor that refers to a Result_Set that expired, was deleted or is not `ready` is answered with 410 and the problem detail code `RESULT_SET_EXPIRED`. The Backend does not restart the search silently and calls no Provider.

Reasons:

- A new live search can return different Offers or prices from the old set. Silently serving it under an old Cursor would shift, skip or repeat Offers under the user, and would break the guarantee that every Offer is seen exactly once.
- Starting a search from a Cursor would hide provider cost behind a call that looks like a cheap read. A Cursor never calls a Provider.
- 410 tells the client what to do: repeat the search without a Cursor. That request follows the cache flow of spec 012. The expiry is decided by the application clock, never by `now()` in SQL.

### Fixed order, and what another order would need

The order is fixed. The Search_API accepts no parameter that changes it, and the keyset index serves every Page query with no sort step.

Another order, such as duration or departure time, would need:

- its own index on (`result_set_id`, sort key, `id`), because the keyset query is an index range scan and a sort step over a large set would bring back the cost this decision avoids;
- a Cursor bound to that order, because a Sort_Position is only meaningful in the order that produced it. The Cursor would carry the order and the matching key values, and a Cursor of one order must be rejected for another.

That work is out of scope and would be recorded in its own ADR.

### Collation of the id in the Page query

The `id` column is `text collate "C"` (spec 012), so SQL order equals the Java `String.compareTo` order. The Page query compares it with a bound parameter, `(final_price, id) > (?, ?)`. The adapter tests (`PostgresResultStorePagingTest`) use sets with few distinct prices and ids that mix upper case, lower case, digits and `|-_`, which a locale collation would order differently. Forward and backward traversals return every Offer once in the order of `OfferOrder`, so the parameter takes the column collation and the query needs no explicit `COLLATE "C"`. No query change was needed.

### Cursor integrity: tamper-evident, not secret

The Cursor is `base64url(payload) + "." + base64url(HMAC-SHA256(secret, payload))`. The payload holds a version, the Result_Set id, the direction, the Search_Key and the Sort_Position. The signature is verified in constant time before the payload is parsed. A malformed, modified or foreign Cursor answers 400 with the code `INVALID_CURSOR`, without reading the store.

The Cursor is **tamper-evident, not secret**. The payload is only encoded, not encrypted, so a client can read it. Nothing in it is confidential: the Result_Set id, the search the user already sent, and a price and itinerary id the user was already shown. What the signature prevents is a client forging a position or a set id to probe the store, or a malformed value reaching the query. The Cursor carries the Search_Key, so a Cursor used with a different `origin`, `destination` or `date` is rejected without a store read. The content is not part of the API contract, and clients must treat the Cursor as opaque. The secret is configured (`result-store.cursor-secret`) and the default is a development value that must be replaced in production. Rotating the secret invalidates all open Cursors, which is acceptable because the sets live only for the TTL.

### Known limit: a set deleted between lookup and read

A Page for a Cursor takes two steps: `findReadyById` checks that the set is ready and not expired, and `readPage` reads the Offers. If the cleanup job deletes the set between the two steps, the delete removes its Offers (a cascade in spec 013, the `before delete` trigger of V4 since spec 016, see [ADR 0009](0009-result-store.md)) and `readPage` returns an empty Page with no Cursors. A client treats an empty Page with no Cursors as the end of the results.

This is a known and accepted limit. The window is milliseconds and needs a set to expire at that moment. Defending against it would need a transaction that holds the set, or a re-check after the read, for a rare case with a mild outcome, and the next request would answer 410. It is not defended against. It would be revisited if cleanup becomes more aggressive or the window is observed in practice.

## Consequences

- Positive: Every Page costs one index range scan, whatever its depth. No count query is ever run.
- Positive: Ties on price never skip or repeat an Offer, because the position includes the unique id.
- Positive: A Cursor never calls a Provider, and the expired case is explicit and testable.
- Positive: Filters in spec 014 do not need a count.
- Negative: Users cannot jump to Page N and see no total. Deep paging is bounded by the TTL of the Result_Set.
- Negative: The order is fixed. Another order needs its own index and a Cursor bound to it.
- Negative: A client with an expired Cursor must repeat the search, so it sees a 410 it has to handle.
- Negative: A signing secret is one more setting to manage, and its rotation invalidates open Cursors.
- Risk: The empty Page with no Cursors after a deletion between lookup and read is mistaken for the end. Accepted, see above.
- Risk: The planner may not choose the keyset index on small sets. Mitigation: an `EXPLAIN` test on a set large enough, asserting the index and no sort node.

### Revisit when

- Users need to jump to a Page or to see a total, and the cost of a count is acceptable for the filtered sets in use.
- A second sort order is needed (see above).
- Measurements on real data contradict the reasoning about the cost of deep Pages.
- The cleanup window problem is observed.

## Rejected alternatives

- Option A (offset pagination): rejected. `OFFSET n` scans and discards n rows, so deep Pages of a large set are slow, and the usual total count scans every row. The reason is not that rows change while paging, because the set is immutable. Its benefit, jumping to Page N, is not needed for a ranked list of cheapest Offers.
- Restarting the search silently on an expired Cursor: rejected. The new set may differ from the old one, so Pages would shift under the user, and a cheap-looking read would trigger Provider calls. 410 lets the client restart explicitly.
- Returning a total count: rejected. It costs a scan of the set, and it cannot be kept cheap once spec 014 adds filters.
- An unsigned or encrypted Cursor: an unsigned Cursor was rejected because a forged position or set id could reach the store. Encryption was rejected as not needed, because the content is not confidential and a signature is simpler.

### Amendment (2026-12-13, spec 016)

The window above is now the length of the delete of the set. Deleting an expired 1M-offer set took 3.0 s to 3.4 s, and the first Page of another set stayed at a p95 of 1.10 to 1.13 ms during it (`docs/performance/pool-and-cleanup.md`). The accepted limit is unchanged and the delete is not measured against a reader of the same set.

### Amendment (2026-12-14): the total count is reported on the first page

The decision above omitted the total count. The dashboard now shows "N results, Page x of y", so the Search_API reports `page.total` on a first page (null on a page reached through a Cursor). The reasons for keyset do not change: pages still never count. What changed is that one count runs per search:

- An unfiltered set uses `offer_count` of the stored set, with no query.
- A filtered set runs one count over the same indexes as the page query (`offer` for a price bound, `offer_carrier_keyset_idx` for carriers). One carrier uses `count(*)`, because the carrier table has one row per distinct carrier of an offer. Several carriers use `count(distinct offer_id)`, which needs a sort.
- A set of 1,000,000 offers and 2.9M carrier rows, generated in a scratch Postgres 17: one carrier with a price bound 30 ms, and several carriers with about 1.3M matching rows 550 ms with the sort (one carrier with `count(distinct)` was 470 ms before the `count(*)` change). Not measured through HTTP.
- The front end keeps the total from the first page and counts the page number itself. Cursors move one page at a time and a stored set is immutable, so the counter is exact. "Page x of y" is therefore not available after a reload or from a cursor alone.
- A failing count leaves the total out and the page is still served.

Jumping to page N is still not offered.
