# Design Document: Keyset pagination

## Overview

The Search_API pages through a stored Result_Set with an opaque, signed Cursor. The order is fixed (final price ascending, then itinerary id ascending). Each Page is one index range scan on the keyset index of spec 012, so its cost does not depend on its depth. No count is ever taken.

Key decisions:

- **A new domain port for paged search.** `FlightSearcher` (live search, returns `AggregatedResult`) is unchanged. A new port `PagedFlightSearcher` returns a `SearchPage` and accepts an optional `PageAnchor`. `CachedFlightSearch` implements the new port and wraps the live `FlightSearcher`. When the store is disabled, `UnpagedFlightSearch` adapts the live searcher to the same port (all offers, no cursors, any anchor rejected). The controller depends only on `PagedFlightSearcher`.
- **The anchor is domain, the cursor is delivery.** `PageAnchor` (set id, search key, direction, sort position) is a domain record. `CursorCodec` in `infrastructure.web` turns it into a signed string and back. The store never sees a cursor.
- **No count and no extra query to know the neighbours.** A forward query reads `limit + 1` rows and the extra row tells whether a next Page exists. A Page reached by a Next_Cursor always has a previous Page (the anchor row precedes it), and a Page reached by a Previous_Cursor always has a next Page. The first Page has no previous Page. Only the "more in this direction" fact is read from the database.
- **The first Page after a miss needs no re-read.** `ResultStore.save` returns the id of the stored set. `CachedFlightSearch` builds the first Page and its Next_Cursor from the sorted live result.
- **A cursor never triggers a search.** An anchor is resolved with `findReadyById`. An absent, expired or `building` set is `ResultSetExpiredException` (410). The expiry time is compared against the application `Clock`, as in spec 012.
- **Cursor integrity by HMAC.** The cursor is `base64url(payload) + "." + base64url(HMAC-SHA256(secret, payload))`. The payload is compact JSON with a version field. The signature is checked in constant time before the payload is parsed. The cursor does not hide its content, it only makes it tamper-evident. The ADR says so.
- **Row-value comparison, never OFFSET.** Forward: `(final_price, id) > (?, ?) order by final_price, id`. Backward: `(final_price, id) < (?, ?) order by final_price desc, id desc`, reversed in Java. Both are served by the keyset index (forward and backward scan). The parameter collation question for `id` (`COLLATE "C"`) is settled by the tie tests and the `EXPLAIN` test, not assumed.

## Architecture

```mermaid
flowchart TD
  C[ItinerariesController] --> CC[CursorCodec]
  C --> PS[PagedFlightSearcher port]
  PS -.implemented by.-> CFS[CachedFlightSearch]
  PS -.implemented by.-> UFS[UnpagedFlightSearch]
  CFS -->|miss| SF[SearchFlights live aggregation]
  CFS --> RS[ResultStore port]
  UFS --> SF
  RS -.implemented by.-> PG[PostgresResultStore]
  PG --> DB[(Postgres: offer keyset index)]
```

Page request with a cursor (no provider is called):

```mermaid
sequenceDiagram
  participant API as ItinerariesController
  participant K as CursorCodec
  participant C as CachedFlightSearch
  participant S as ResultStore
  API->>K: decode(cursor)
  alt malformed, bad signature or other search key
    K-->>API: InvalidCursorException (400 INVALID_CURSOR)
  end
  API->>C: page(search, anchor)
  C->>S: findReadyById(anchor.setId, now)
  alt absent, expired or building
    C-->>API: ResultSetExpiredException (410 RESULT_SET_EXPIRED)
  else ready
    C->>S: readPage(ref, direction, position, pageSize)
    S-->>C: offers + hasMore
    C-->>API: SearchPage(offers, stored statuses, next, previous)
  end
```

## Components and interfaces

### Domain (`com.ota.domain`)

```java
public enum Direction { FORWARD, BACKWARD }

/** Sort position of an offer: final price, then itinerary id. Unique within a result set. */
public record SortPosition(BigDecimal price, String itineraryId) {
    public static SortPosition of(PricedItinerary offer);
}

/** What a cursor stands for: a set, the search it belongs to, a direction and a position. */
public record PageAnchor(UUID resultSetId, SearchKey key, Direction direction, SortPosition position) { }

/** Offers read from a set, in ascending order, and whether more exist in the direction read. */
public record StoredPage(List<PricedItinerary> offers, boolean hasMore) { }

/** One page of an answer. next and previous are empty when there is no such page. */
public record SearchPage(List<PricedItinerary> offers, List<ProviderOutcome> outcomes,
                         Optional<PageAnchor> next, Optional<PageAnchor> previous) {
    public boolean isTotalFailure();   // same rule as AggregatedResult
}

public interface PagedFlightSearcher {
    SearchPage firstPage(FlightSearch search);
    /** Throws ResultSetExpiredException or CursorNotSupportedException. */
    SearchPage page(FlightSearch search, PageAnchor anchor);
}

public interface ResultStore {
    Optional<ReadySetRef> findReady(SearchKey key, Instant now);
    Optional<ReadySetRef> findReadyById(UUID id, Instant now);          // new
    StoredPage readPage(ReadySetRef set, Direction direction,           // replaces firstPage
                        Optional<SortPosition> from, int limit);
    UUID save(ResultSet set);                                           // returns the set id
}
```

`readPage` semantics: with `FORWARD` and no position it reads from the start. With `FORWARD` and a position it reads the offers strictly after it. With `BACKWARD` the position is required and it reads the offers strictly before it, returned in ascending order. In every case at most `limit` offers are returned and `hasMore` tells whether at least one more exists in that direction. The `limit` is positive.

Exceptions (all unchecked, in the domain package): `ResultSetExpiredException`, `CursorNotSupportedException` (thrown by `UnpagedFlightSearch.page`), `PageUnavailableException` (store failure while reading a Page for a cursor, with the cause).

`CachedFlightSearch(FlightSearcher live, ResultStore store, ResultTtl ttl, int pageSize, Clock clock)`:

- `firstPage(search)`: as in spec 012. On a hit it finds the set, calls `readPage(ref, FORWARD, empty, pageSize)` and builds the `SearchPage` (next from the last offer when `hasMore`, no previous). A store read error is logged and falls back to live. On a miss it runs the live search; a total failure is returned unchanged (empty page, outcomes, no cursors); otherwise it sorts, saves, and builds the first Page from the sorted list: next is present when more than `pageSize` offers exist **and the save succeeded**. A failed save is logged and the page has no next cursor (Requirement 9.3).
- `page(search, anchor)`: `findReadyById`, then `readPage`. Not found: `ResultSetExpiredException`. Any `RuntimeException` from the store: logged with the cause and rethrown as `PageUnavailableException`. It never calls `live`.
- Building the neighbours: after reading offers `o`:
  - FORWARD page: `next = hasMore ? anchor(FORWARD, last(o)) : none`; `previous = from.isPresent() ? anchor(BACKWARD, first(o)) : none`.
  - BACKWARD page: `previous = hasMore ? anchor(BACKWARD, first(o)) : none`; `next = anchor(FORWARD, last(o))`.
  - An empty `o` yields no cursors.

`UnpagedFlightSearch(FlightSearcher live)`: `firstPage` returns all offers of the live result sorted as today and no cursors. `page` throws `CursorNotSupportedException`.

`OfferOrder.firstOf` stays and is used by the miss path. `FlightSearch` to `SearchKey` stays `SearchKey.of`.

### Delivery (`com.ota.infrastructure.web`)

| Class | Responsibility |
|---|---|
| `CursorCodec` | `String encode(PageAnchor)` and `PageAnchor decode(String)`. Payload: `{"v":1,"d":"F|B","s":"<uuid>","k":"2027-03-01|LIS|AMS","p":"123.45","i":"<itinerary id>"}`. HMAC-SHA256 with the configured secret. Any parse, signature, version or field error becomes `InvalidCursorException`, with no cursor content in its message. Created with `result-store.cursor-secret`, which must not be blank (message names the setting). |
| `InvalidCursorException` | Delivery exception for a bad cursor (also used for a wrong search key and for `CursorNotSupportedException`). |
| `ItinerariesController` | Takes the optional `cursor` request parameter. Without it: `firstPage`. With it: decode, check `anchor.key() == SearchKey.of(search)` (else `InvalidCursorException`), then `page`. Encodes `next` and `previous` through the codec. A total failure on a first Page keeps the 503 of spec 010. |
| `SearchResponse` | Adds `page`: `{"size": <offers in the page>, "nextCursor": <string or null>, "previousCursor": <string or null>}`. `offers` and `providers` do not change. The fields are always present. |
| `ItinerariesExceptionHandler` | Adds 400 `INVALID_CURSOR`, 410 `RESULT_SET_EXPIRED` and maps `PageUnavailableException` to 503 `SEARCH_UNAVAILABLE`. Bodies carry no cursor, signature, message or stack trace. Details go to the log, sanitised as today. |

The request is still validated by `SearchRequestParser` first, so a bad `origin`, `destination` or `date` is reported before the cursor is looked at.

### Infrastructure (`com.ota.infrastructure.store`)

`PostgresResultStore` changes:

- `findReadyById`: `select id, offer_count, expires_at from result_set where id = ? and status = 'ready' and expires_at > ?`, then the provider statuses as today.
- `readPage` forward:

```sql
select ... from offer
where result_set_id = ? and (final_price, id) > (?, ?)
order by final_price, id
limit ?            -- limit + 1
```

  Without a position the row condition is omitted. Backward uses `<` and `order by final_price desc, id desc`, and the adapter reverses the rows. `hasMore` is true when `limit + 1` rows came back, and the extra row is dropped.
- `save` returns the generated id.
- `firstPage` is removed.

`ResultStoreProperties`: `responseBound` becomes `pageSize` (`result-store.page-size`, default 25) and `cursorSecret` is added (`result-store.cursor-secret`, development default `dev-only-change-me-cursor-secret`). `ResultStoreConfiguration` validates `page-size` with the same message shape as today (`result-store.page-size must be a positive number but was '0'`). The `CursorCodec` bean is created where it is needed in both modes, in a small `PagingConfiguration` in `infrastructure.web`, which reads the secret from the same `result-store.cursor-secret` property and validates it. `SearchConfiguration` (or a new configuration conditional on `result-store.enabled=false` or absent) provides the `UnpagedFlightSearch` bean, the exact complement of the enabled condition of `ResultStoreConfiguration`. `CachedFlightSearch` replaces the `@Primary FlightSearcher` bean with a `PagedFlightSearcher` bean, so the live `SearchFlights` bean remains the only `FlightSearcher`.

### Configuration

| Setting | Environment variable | Default |
|---|---|---|
| `result-store.page-size` | `RESULT_STORE_PAGE_SIZE` | `25` |
| `result-store.cursor-secret` | `RESULT_STORE_CURSOR_SECRET` | `dev-only-change-me-cursor-secret` |

`result-store.response-bound` and `RESULT_STORE_RESPONSE_BOUND` are removed. `docker-compose.yml` needs no change because the defaults work. The test `application.properties` keeps the store disabled.

## Data models

No schema change and no migration. The keyset index `offer_keyset_idx` on `offer` (`result_set_id`, `final_price`, `id`) from spec 012 already matches the order. `final_price` is `numeric(…, 2)`, so the position price is a plain decimal string in the cursor, parsed with `new BigDecimal(String)`.

## Error handling

| Situation | Behaviour |
|---|---|
| Cursor malformed, bad signature, wrong version, bad field | 400 `INVALID_CURSOR`. The store is not read. |
| Cursor of another Search_Key than the request | 400 `INVALID_CURSOR`. The store is not read. |
| Cursor sent while the store is disabled | 400 `INVALID_CURSOR`. |
| Result set absent, expired, deleted or `building` | 410 `RESULT_SET_EXPIRED`. No provider call. |
| Store failure while reading a Page for a cursor | Log with cause, 503 `SEARCH_UNAVAILABLE`. No provider call. |
| Store failure on a first search | As spec 012: log, run the live search. |
| Save failure on a miss | As spec 012: log, answer the live first Page with no next cursor. |
| `page-size` zero, negative or missing; blank `cursor-secret` | The context fails at startup naming the setting. |

Known limit: a set that the cleanup job deletes between `findReadyById` and `readPage` returns an empty Page with no cursors. The window is milliseconds, and the client treats an empty Page with no cursors as the end. This is recorded in the ADR and not defended against.

## Testing strategy

The project uses seeded generators and JUnit parameterised tests with 100 or more cases, with no property-testing library. The same style is used here.

- **Domain unit tests (no database):** `CachedFlightSearch` over a fake `ResultStore` that implements the `readPage` semantics in memory, with a controllable clock: first page on hit and miss, next/previous anchors for FORWARD and BACKWARD pages, expired anchor, failed save, failing read, no provider call on `page`. `UnpagedFlightSearch`.
- **Codec tests:** round trip, tamper on every position, truncated, wrong secret, wrong version, garbage input, no cursor content in exception messages.
- **Adapter tests against Postgres (Testcontainers):** `readPage` over generated sets with heavy price ties in both directions and several page sizes; exact-multiple size; empty set; 1,000 offers in 40 pages; `findReadyById` honours `ready` and `expires_at`.
- **Controller and wiring tests:** 400, 410 and 503 bodies, `page` field shape, cursor with another search key, disabled store.
- **End-to-end with the mocks:** following the cursors calls no provider, and an expired set answers 410.
- **`EXPLAIN` test:** on a 200,000-offer set after `ANALYZE`, the forward and backward Page queries use `offer_keyset_idx` and contain no sort node.
- **ArchUnit:** the existing rules already keep the domain free of Spring, JDBC and infrastructure. A rule keeps `CursorCodec` out of the store package.
- Existing tests that use `responseBound`, `firstPage` or a `FlightSearcher` controller are adapted.

## Correctness Properties

*Each property is run over at least 100 seeded generated cases.*

### Property 1: Forward traversal is complete and ordered

*For any* stored Result_Set (including heavy price ties and sizes that are exact multiples of the page size) and any positive page size, following Next_Cursors from the first Page returns every Offer exactly once in ascending Sort_Position order, every Page except the last has the page size, and the last Page has no Next_Cursor.

**Validates: Requirements 2.1, 2.3, 4.2, 4.3, 4.6, 5.1, 5.2, 5.3**

### Property 2: Backward traversal mirrors forward

*For any* stored Result_Set and page size, paging forward to the last Page and then following Previous_Cursors returns the same Pages in reverse order, and the first Page has no Previous_Cursor.

**Validates: Requirements 4.4, 4.5, 4.7, 4.8, 5.4**

### Property 3: Cursors are repeatable

*For any* Cursor of a ready Result_Set, sending it twice returns the same Page.

**Validates: Requirements 5.5**

### Property 4: First Page is consistent with the stored pages

*For any* live result and page size, the first Page returned on a miss followed by the Pages read through its Next_Cursor equals the whole sorted result, each Offer exactly once.

**Validates: Requirements 3.1, 4.2, 5.1**

### Property 5: Cursor round trip and tamper evidence

*For any* anchor, `decode(encode(anchor))` equals the anchor. *For any* single-character change of an encoded Cursor, or any truncation, or any signature made with another secret, `decode` fails with `InvalidCursorException`.

**Validates: Requirements 6.1, 6.2, 6.3, 6.4**

### Property 6: Cursor is bound to its search

*For any* anchor and any request whose Search_Key differs from the anchor's, the Search_API answers 400 `INVALID_CURSOR` without reading the store.

**Validates: Requirements 6.5, 6.6**

### Property 7: Expiry follows the clock for cursors

*For any* stored Result_Set and any instant, a Cursor is served if and only if the set is `ready` and the instant is earlier than its `expires_at`; otherwise the answer is 410 and no Provider is called.

**Validates: Requirements 7.1, 7.2, 7.5**

### Property 8: Invalid settings fail with their name

*For any* missing, zero or negative `page-size`, or blank `cursor-secret`, startup validation fails with a message that contains the setting name.

**Validates: Requirements 3.3, 6.8**

## Requirements coverage

| Requirement | Covered by |
|---|---|
| 1 ADR | ADR task, review. |
| 2 Fixed order | `readPage`, keyset index, `EXPLAIN` test, Properties 1 and 2. |
| 3 First Page | `CachedFlightSearch.firstPage`, `UnpagedFlightSearch`, Properties 4 and 8. |
| 4 Paging with a Cursor | `PagedFlightSearcher`, `readPage`, `SearchResponse.page`, Properties 1, 2 and 3. |
| 5 Completeness | Properties 1, 2 and 3, the 1,000-offer test. |
| 6 Cursor format and integrity | `CursorCodec`, controller, Properties 5, 6 and 8. |
| 7 Expired sets | `findReadyById`, exception handler, Property 7. |
| 8 Boundaries | Domain ports, `CursorCodec` in delivery, ArchUnit, adapter review. |
| 9 Failure behaviour | `CachedFlightSearch`, handler, fake-store failure tests. |
| 10 Configuration | `ResultStoreProperties`, `ResultStoreConfiguration`, Compose check. |
| 11 Verification | The test strategy above. |
| 12 Documentation | `SOLUTION.md`, ADR, API docs, AI_WORKFLOW. |
