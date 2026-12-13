# Design Document

## Overview

Spec 014 adds two filters, `maxPrice` and `carrier`, to the Search_API and extends the minimal Search_Page with filter inputs and next and previous controls. It builds on spec 012 (the stored Result_Set and the `offer_carrier` table of ADR 0010) and spec 013 (keyset pages and signed cursors).

Key decisions:

- **Filters are outside the Search_Key.** The store lookup, the saved set and the TTL do not change. The filter is a read-time parameter of the Page query, so every filter combination is served by one stored set and no Provider is called.
- **A domain value `OfferFilter`** (optional max price, set of carrier codes) owns the matching rule, its normalisation and its equality. The Postgres adapter implements the same rule in SQL. A reference-model property test keeps the two equal.
- **Any-segment carrier semantics.** `offer_carrier` already holds one row per distinct carrier of an offer, so "any segment" is the natural reading and needs no extra data.
- **Cursor bound to the filter.** The cursor payload gains the filter, the version moves from 1 to 2, and the controller rejects a cursor whose filter differs from the request filter. Cursors from spec 013 (version 1) become invalid (400). They live at most one TTL (5 minutes), so no migration path is worth its complexity.
- **Carrier index with denormalised price.** Migration V2 adds `final_price` to `offer_carrier` and an index on (`result_set_id`, `carrier_code`, `final_price`, `offer_id`). This is the option ADR 0010 left open to this spec. A one-carrier page is an ordered range scan of that index. Several carriers use one bounded ordered branch per carrier, merged and de-duplicated, so the rows read depend on the page size and the number of carriers, not on the size of the set.
- **Miss path filters in memory.** On a cache miss the unfiltered set is saved, and the first page is built from the sorted live result with `OfferFilter.matches`. This avoids a second read just after the write and keeps the miss path working when the save fails.
- **Frontend stays small.** The Search_Page keeps the last submitted query separately from the editable form values and pages with the submitted query plus the cursor. No new dependency.

## Architecture

```mermaid
flowchart LR
  UI[Search_Page] -->|origin, destination, date, maxPrice, carrier, cursor| API[ItinerariesController]
  API --> Parser[SearchRequestParser]
  API --> Codec[CursorCodec v2]
  API --> Port[PagedFlightSearcher]
  Port --> Cached[CachedFlightSearch]
  Cached -->|miss| Live[FlightSearcher]
  Cached --> Store[ResultStore port]
  Store --> PG[(PostgresResultStore)]
  PG --> OFFER[offer + keyset idx]
  PG --> OC[offer_carrier + carrier idx]
```

Request flow for a filtered first page:

1. The parser validates every parameter and builds a `FlightSearch` and an `OfferFilter`. Any error returns 400 before the store or a Provider is touched.
2. `CachedFlightSearch.firstPage(search, filter)` looks up a ready set by `SearchKey` (no filter). On a hit it reads the filtered page from the store. On a miss it runs the live search, saves the unfiltered set, filters and sorts the live result in memory, and returns the first page.
3. For a cursor, the controller checks the key and the filter against the cursor. `CachedFlightSearch.page(search, anchor)` reads the set by id and the filtered page, with the filter taken from the anchor.

The domain stays free of Spring and JDBC. The SQL is in `PostgresResultStore`. The cursor and the request parsing are in the delivery layer.

## Components and Interfaces

### Domain (`com.ota.domain`)

```java
public record OfferFilter(Optional<BigDecimal> maxPrice, Set<String> carriers) {
    public static final OfferFilter NONE = new OfferFilter(Optional.empty(), Set.of());
    // Compact constructor: carriers upper-cased and copied into an immutable sorted set,
    // maxPrice rescaled to two decimals (so 200 and 200.00 are equal) and checked >= 0.
    public boolean matches(PricedItinerary offer) { /* price <= max && carriers intersect (or empty) */ }
    public boolean isEmpty()
}
```

- `PageAnchor` gains an `OfferFilter filter` component.
- `PagedFlightSearcher.firstPage(FlightSearch search, OfferFilter filter)`. `page(FlightSearch, PageAnchor)` is unchanged: the filter comes from the anchor.
- `ResultStore.readPage(ReadySetRef set, OfferFilter filter, Direction direction, Optional<SortPosition> from, int limit)`. Ordering, `hasMore` and "strictly after or before the position" semantics are those of spec 013, over the matching offers only.
- `CachedFlightSearch` builds next and previous anchors with the filter it was called with, and filters the live result with `OfferFilter.matches` on a miss, on a failed save and on a failed read.
- `UnpagedFlightSearch.firstPage(search, filter)` returns every matching offer, with no cursors.

### Delivery (`com.ota.infrastructure.web`)

- `SearchRequestParser.parse(origin, destination, date, maxPrice, carriers)` returns a `ParsedSearch(FlightSearch search, OfferFilter filter)` and reports every invalid parameter together. New codes: `INVALID_MAX_PRICE`, `INVALID_CARRIER`.
  - `maxPrice`: matches `\d{1,10}(\.\d{1,2})?`, so it is non-negative, has at most two decimals and is at most 9,999,999,999.99. Blank is invalid.
  - `carrier`: each value matches `[A-Za-z0-9]{1,3}`. Values are upper-cased and de-duplicated. More than 10 distinct values is invalid. A blank value is invalid.
- `ItinerariesController` takes `@RequestParam(required = false) String maxPrice` and `@RequestParam(required = false) List<String> carrier`. For a cursor it checks `anchor.key()` and `anchor.filter()` against the request and throws `InvalidCursorException` on a mismatch, before reading the store.
- `CursorCodec` writes version 2 with two new fields: `"m"` (max price plain string or null) and `"c"` (sorted array of carrier codes, possibly empty). Version 1 and any other version are rejected as `InvalidCursorException`. The signature check stays first and constant time. The payload validation stays strict (exact field set).
- `ItinerariesExceptionHandler` needs no new handler: the new codes use the existing `INVALID_REQUEST` errors array.

### Infrastructure (`com.ota.infrastructure.store`)

`PostgresResultStore.readPage` chooses one of three fixed SQL texts, all with bound parameters and `limit ?`, never `OFFSET`:

1. **No carrier filter** (with or without max price). The spec 013 query on `offer`, with `and final_price <= ?` added when a max price is present. It uses `offer_keyset_idx` with the price bound as an index condition.
2. **One carrier.** An ordered scan of the carrier index, joined to `offer` by primary key for the row data:

```sql
select o.<columns>
from (select offer_id, final_price from offer_carrier
       where result_set_id = ? and carrier_code = ?
         [and final_price <= ?]
         [and (final_price, offer_id) > (?, ?)]      -- keyset, forward; < for backward
       order by final_price, offer_id                -- desc, desc for backward
       limit ?) c
join offer o on o.result_set_id = ? and o.id = c.offer_id
order by c.final_price, c.offer_id
```

3. **Several carriers.** One branch per carrier, each ordered and limited to `limit + 1`, merged with `UNION` (which removes an offer found under two carriers), ordered again and limited:

```sql
select o.<columns>
from (select final_price, offer_id from (
         (select final_price, offer_id from offer_carrier where result_set_id = ? and carrier_code = ? ... order by final_price, offer_id limit ?)
         union
         (select final_price, offer_id from offer_carrier where result_set_id = ? and carrier_code = ? ... order by final_price, offer_id limit ?)
      ) u
      order by final_price, offer_id limit ?) c
join offer o on o.result_set_id = ? and o.id = c.offer_id
order by c.final_price, c.offer_id
```

The branch count is at most 10, so the SQL text is built from a fixed template repeated n times, with only `?` placeholders. Correctness: any offer in the global first `limit + 1` distinct matches is within the first `limit + 1` of every branch that contains it, so bounding each branch loses nothing. The `hasMore` flag still comes from reading `limit + 1` rows.

Migration `V2__offer_carrier_price.sql`:

```sql
alter table offer_carrier add column final_price numeric(12, 2);
update offer_carrier c set final_price = o.final_price
  from offer o where o.result_set_id = c.result_set_id and o.id = c.offer_id;
alter table offer_carrier alter column final_price set not null;
create index offer_carrier_keyset_idx
    on offer_carrier (result_set_id, carrier_code, final_price, offer_id);
```

`insertChunk` writes the price into every carrier row. The `offer_id` column keeps the `"C"` collation, so the SQL order equals `String.compareTo`, as for `offer.id`.

### Frontend (`frontend/src`)

- `api/searchTypes.ts`: `SearchResponse` gains `page: { size: number; nextCursor: string | null; previousCursor: string | null }`.
- `api/searchApi.ts`: `SearchQuery` gains `maxPrice?: string`, `carriers?: string[]` and `cursor?: string`. The URL has `maxPrice` and one `carrier` per code only when present. `SearchResult` gains `{ kind: 'expired' }` for 410. The response guard validates `page`.
- `SearchForm.tsx`: two new labelled inputs, "Max price" and "Carriers" (comma or space separated).
- `parseCarriers(text)`: splits on commas and whitespace and drops empty parts. Upper-casing and validation stay in the backend, whose messages the page shows.
- `SearchPage.tsx`: state holds the form values, the last submitted query and the page state. A submit sets the submitted query and requests without a cursor. A paging click requests the submitted query with the cursor. The existing abort-and-ignore-stale logic stays. A 410 becomes a failure state with its own message and no offers.
- `Pager.tsx` (new, small): previous and next buttons, disabled when the cursor is null or while loading.
- `ResultsView.tsx`: unchanged partial warning (it already reads the Provider_Statuses of any page) plus the pager. The count text becomes "N offers on this page".

## Data Models

- `offer_carrier(result_set_id, offer_id, carrier_code, final_price)`, new column and index as above. The primary key and foreign key are unchanged.
- Cursor payload v2: `{"v":2,"d":"F|B","s":"<uuid>","k":"date|ORI|DST","p":"<price>","i":"<itinerary id>","m":"<maxPrice>|null","c":["AA","BB"]}`.
- API response: unchanged shape. No new field. The `page` field of spec 013 carries the cursors.
- Request: `GET /api/itineraries?origin=&destination=&date=[&maxPrice=][&carrier=]...[&cursor=]`.

## Error Handling

| Condition | Result |
|---|---|
| Invalid `maxPrice` or `carrier` | 400 `INVALID_REQUEST` with entries `INVALID_MAX_PRICE` or `INVALID_CARRIER`, reported with any other invalid parameter |
| Cursor with a different filter, wrong key, bad signature, version 1, or store disabled | 400 `INVALID_CURSOR`, no store read, no cursor content in the body |
| Cursor of an expired set | 410 `RESULT_SET_EXPIRED` (spec 013) |
| Page read fails for a cursor | 503 `SEARCH_UNAVAILABLE` (spec 013) |
| Page read fails on a first search | Logged, live search runs and is filtered in memory |
| Save fails on a miss | Logged, filtered first page of the live result, no next cursor |
| Every provider failed | 503 `ALL_PROVIDERS_UNAVAILABLE`, whatever the filter (spec 010) |
| Filter matches nothing | 200, empty page, no cursors, provider statuses present |

Frontend: 400 shows the response messages, 410 shows "The results expired. Please search again.", other failures show the existing generic messages. A failed paging request keeps the previous page's controls usable and shows the error.

## Testing Strategy

Property-based tests use the project's existing approach: JUnit 5 parameterized tests over seeds (`Random(seed)`), at least 100 seeds, with the tag `Feature: 014_search_filters_and_ui, Property N: ...`. No new library. Frontend tests use the existing Vitest and Testing Library setup, as examples, because the frontend has no property-testing library and its logic is state and rendering.

| Area | Strategy |
|---|---|
| `OfferFilter` matching, normalisation, equality | Property tests (domain, no I/O) |
| Request parsing and validation | Property tests over generated valid and invalid values, plus examples for boundaries |
| `CursorCodec` v2 | Round-trip property, tamper and version examples |
| Controller binding of filters | Property over generated filter pairs, with a fake searcher that must not be called on mismatch |
| `CachedFlightSearch` with filters | Fake store and clock: hit, miss, failed save, failed read, cursors carry the filter |
| `PostgresResultStore` | Testcontainers Postgres: reference-model equivalence, paging properties, price invariant, migration test, `EXPLAIN` tests |
| API with mocks | Spring integration test counting provider calls across filter changes |
| Frontend | Component tests for filters, pager, 410, empty, error and partial notice |
| End to end | One manual or Playwright check on the compose stack (M2 demo script) |

### Test Data

The `EXPLAIN` tests store a set of 200,000 offers with a skewed carrier mix (a rare carrier on about 1 percent), run `ANALYZE`, then check the plans of the one-carrier and the several-carrier queries and the max-price-only query. Plan assertions look for the index names and the absence of a `Sort` node above the scan that feeds the limit (the final sort of at most `limit` joined rows is allowed in the several-carrier query and is asserted to read a bounded row count).

## Correctness Properties

*A property is a characteristic that should hold across all valid executions. Properties are the bridge between the requirements and the automated tests.*

### Property 1: The filter selects exactly the matching offers

*For any* list of offers and any Offer_Filter, the offers for which `matches` is true are exactly those whose final price is at most the max price (when present) and which have at least one carrier in the filter (when present). An empty filter selects every offer.

**Validates: Requirements 2.2, 2.4, 3.2, 4.4**

### Property 2: Filter normalisation and equality are order, case and scale insensitive

*For any* Offer_Filter, rebuilding it from the same carriers in another order, with other letter case and repeats, and from a max price with another scale, yields an equal filter.

**Validates: Requirements 3.6, 6.4**

### Property 3: Parameter classification

*For any* `maxPrice` string, the parser accepts it exactly when it is a non-negative decimal with at most two decimals and at most 9,999,999,999.99, and otherwise reports `INVALID_MAX_PRICE`. *For any* list of `carrier` values, the parser accepts it exactly when every value is one to three letters or digits and at most 10 distinct codes remain after normalisation, and otherwise reports `INVALID_CARRIER`. *For any* combination of invalid parameters, every invalid parameter is reported in the same response.

**Validates: Requirements 2.5, 3.7, 4.1**

### Property 4: Cursor round trip with filter

*For any* anchor, including any Offer_Filter, decoding the encoded cursor returns an equal anchor.

**Validates: Requirements 6.1**

### Property 5: A cursor works only with its own filter

*For any* two Offer_Filters and any cursor created with the first, the Search_API accepts the cursor when the request filter equals the first and rejects it with `INVALID_CURSOR`, without reading the store, when it differs.

**Validates: Requirements 6.2, 6.3, 6.4**

### Property 6: Cursors carry the filter of their page

*For any* filtered search and any page it returns, the next and previous anchors carry the Offer_Filter of the search.

**Validates: Requirements 6.5**

### Property 7: The Postgres filter equals the in-memory filter

*For any* generated stored set and any Offer_Filter, the offers the Postgres_Adapter selects (read through all pages) equal the offers `OfferFilter.matches` selects from the same set, each returned once.

**Validates: Requirements 7.5, 3.5, 5.3**

### Property 8: Filtered forward traversal is complete, ordered and full

*For any* generated stored set (with heavy price ties and multi-carrier offers), any Offer_Filter and any page size, following next cursors returns every matching offer exactly once in ascending Sort_Position order, returns no non-matching offer, and every page except the last holds exactly the page size.

**Validates: Requirements 5.1, 5.2, 5.3**

### Property 9: Filtered backward traversal mirrors forward

*For any* generated stored set, Offer_Filter and page size, paging forward to the last page and then backward by previous cursors returns the same pages in reverse order.

**Validates: Requirements 5.4**

### Property 10: Carrier rows keep the offer price

*For any* saved result set, every `offer_carrier` row holds the final price of its offer, and the set of carrier codes of an offer equals the distinct carriers of its segments.

**Validates: Requirements 8.2, 8.4**

## Documentation and ADR

ADR `0012-search-filters.md` records the decisions of the Introduction, the carrier query alternatives (semi-join with `exists` driven by the keyset index, array and GIN as rejected in ADR 0010, and the chosen denormalised carrier index with bounded branches), the cursor binding and the old-cursor invalidation. `SOLUTION.md` gets the filters and frontend updates. The README gets the M2 demo steps. `docs/AI_WORKFLOW.md` gets the spec 014 entry.
