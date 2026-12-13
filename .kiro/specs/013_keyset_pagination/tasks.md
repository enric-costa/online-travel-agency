# Implementation Plan: Keyset pagination

## Overview

Write the ADR first, then add the domain pagination model and the decorator, then the Postgres page query, then the cursor and the API, then the documentation. Backend is Java 25 with Spring Boot 4.2.0 and Maven. Each step leaves the build green. With the store disabled the behaviour equals spec 011. There is no schema change.

## Tasks

- [x] 1. Record the decision
  - [x] 1.1 Write the keyset versus offset ADR
    - Add `docs/adr/0011-keyset-pagination.md` from the template and register it in `docs/adr/README.md`. Cover keyset against offset, the immutable set (so changing rows is not the reason), the `OFFSET n` scan cost, no count, the next/previous-only cost, the omitted total count, the 410 on an expired cursor, the fixed order and the index and cursor consequence of another order, cursor integrity (tamper-evident, not secret), and the known limit of a set deleted between lookup and read.
    - _Requirements: 1.1, 1.2, 1.3, 1.4, 1.5, 1.6, 1.7, 1.8, 7.4_

- [x] 2. Add the domain pagination model
  - [x] 2.1 Add the value types and exceptions
    - Add `Direction`, `SortPosition`, `PageAnchor`, `StoredPage`, `SearchPage`, `ResultSetExpiredException`, `CursorNotSupportedException` and `PageUnavailableException` in `com.ota.domain`, with argument validation in the style of the existing records.
    - _Requirements: 4.12, 8.1, 8.4_
  - [x] 2.2 Add the `PagedFlightSearcher` port and change the `ResultStore` port
    - Add `PagedFlightSearcher`. In `ResultStore`, add `findReadyById`, replace `firstPage` with `readPage` (semantics in the design) and make `save` return the set id. Adapt the in-memory fakes and the Postgres adapter signatures so the build compiles, the adapter bodies come in task 4.
    - _Requirements: 8.1, 8.2_
  - [x] 2.3 Rework `CachedFlightSearch` to implement `PagedFlightSearcher`
    - Rename the `responseBound` constructor argument to `pageSize`. Implement `firstPage` (hit, miss, no save and no cursor on a total failure, no next cursor after a failed save, fallback on a read error) and `page` (`findReadyById`, `readPage`, `ResultSetExpiredException`, `PageUnavailableException`, never calls `live`). Build the next and previous anchors as in the design.
    - _Requirements: 3.1, 4.2, 4.3, 4.4, 4.5, 4.9, 4.10, 4.11, 7.1, 7.2, 7.5, 9.1, 9.2, 9.3_
  - [x] 2.4 Add `UnpagedFlightSearch`
    - First Page is the full sorted live result with no cursors. `page` throws `CursorNotSupportedException`.
    - _Requirements: 3.5, 6.9_
  - [x] 2.5 Write the decorator tests with a fake store and a controllable clock
    - Fake store implements the `readPage` semantics in memory. Examples: hit and miss first Page, next and previous anchors for forward and backward Pages, last Page without next, first Page without previous, empty set, expired set gives `ResultSetExpiredException` and calls no provider, failing read on `page` gives `PageUnavailableException`, failing save gives a first Page with no next cursor, failing read on a first search falls back to live.
    - **Property 4: First Page is consistent with the stored pages**
    - **Validates: Requirements 3.1, 4.2, 5.1**
    - **Property 7: Expiry follows the clock for cursors** (domain level, with the clock)
    - **Validates: Requirements 7.1, 7.2, 7.5**
    - _Requirements: 3.1, 4.10, 5.6, 7.1, 7.2, 9.1, 9.2, 9.3, 11.4_

- [x] 3. Checkpoint: domain
  - Run the backend tests. Ensure all tests pass and ask the user if questions arise.

- [x] 4. Implement the page query in the Postgres adapter
  - [x] 4.1 Implement `findReadyById`, `readPage` and the new `save` return
    - `readPage` reads `limit + 1` rows with a row-value comparison on (`final_price`, `id`), forward ascending and backward descending then reversed, and never uses `OFFSET`. Remove `firstPage`.
    - _Requirements: 2.4, 4.6, 4.7, 4.9, 7.5, 8.5_
  - [x] 4.2 Write the adapter tests against Postgres
    - **Property 1: Forward traversal is complete and ordered**
    - **Validates: Requirements 2.1, 2.3, 4.2, 4.3, 4.6, 5.1, 5.2, 5.3**
    - **Property 2: Backward traversal mirrors forward**
    - **Validates: Requirements 4.4, 4.5, 4.7, 4.8, 5.4**
    - **Property 3: Cursors are repeatable**
    - **Validates: Requirements 5.5**
    - Generate sets with heavy price ties (few distinct prices) and several page sizes, at least 100 seeded cases. Add examples: 1,000 offers in 40 pages, exact multiple of the page size, empty set, `findReadyById` for a `building`, expired and ready set. If the ties expose a collation difference between the `id` column and the parameter, fix the query and note it in the ADR.
    - _Requirements: 4.6, 4.7, 4.8, 5.1, 5.2, 5.3, 5.4, 5.5, 5.6, 7.1, 11.1, 11.2_
  - [x] 4.3 Write the `EXPLAIN` test
    - Store a set of 200,000 offers, run `ANALYZE`, and assert for the forward and the backward Page query that the plan uses `offer_keyset_idx` and has no sort node.
    - _Requirements: 2.4, 11.6_

- [x] 5. Checkpoint: adapter
  - Run the backend tests. Ensure all tests pass and ask the user if questions arise.

- [x] 6. Add the cursor and the API
  - [x] 6.1 Add the settings
    - In `ResultStoreProperties` replace `responseBound` with `pageSize` and add `cursorSecret`. In `ResultStoreConfiguration` validate `result-store.page-size` and wire `CachedFlightSearch` as a `PagedFlightSearcher`. Remove `result-store.response-bound` everywhere, including the test properties.
    - _Requirements: 3.2, 3.3, 3.4, 10.1, 10.2, 10.3_
  - [x] 6.2 Add `CursorCodec`, `InvalidCursorException` and the wiring
    - Encode and verify the signed cursor, check the signature in constant time before parsing, and keep cursor content out of messages. Add `PagingConfiguration` to create the codec with the validated secret in both modes, and provide `UnpagedFlightSearch` when the store is disabled.
    - _Requirements: 6.1, 6.2, 6.3, 6.4, 6.6, 6.7, 6.8, 6.10, 8.3_
  - [x] 6.3 Write the codec tests
    - **Property 5: Cursor round trip and tamper evidence**
    - **Validates: Requirements 6.1, 6.2, 6.3, 6.4**
    - **Property 8: Invalid settings fail with their name**
    - **Validates: Requirements 3.3, 6.8**
    - Add examples for garbage, truncated, another secret, another version and a message that must not contain the cursor.
    - _Requirements: 6.3, 6.4, 6.8, 6.10, 11.3_
  - [x] 6.4 Update the controller, the response and the error handler
    - Add the `cursor` parameter, check the anchor key against the request, return `page` with `size`, `nextCursor` and `previousCursor` (always present, null when absent), and add 400 `INVALID_CURSOR`, 410 `RESULT_SET_EXPIRED` and 503 `SEARCH_UNAVAILABLE` for `PageUnavailableException`. Keep `SearchRequestParser` validation first.
    - _Requirements: 4.1, 4.2, 4.3, 4.4, 4.5, 4.12, 4.13, 6.4, 6.5, 6.9, 6.10, 7.1, 9.2_
  - [x] 6.5 Write the controller and wiring tests
    - **Property 6: Cursor is bound to its search**
    - **Validates: Requirements 6.5, 6.6**
    - Examples: first Page shape, next and previous cursors, tampered, wrong-key and disabled-store cursors give 400 `INVALID_CURSOR` and no store read, expired set gives 410, store failure on a cursor gives 503, bodies hold no cursor or stack trace, no total in the body. Adapt existing controller and wiring tests to `PagedFlightSearcher` and the `page` field.
    - _Requirements: 4.12, 4.13, 6.4, 6.5, 6.9, 6.10, 7.1, 9.2, 11.3, 11.4, 11.7_
  - [x] 6.6 Write the end-to-end test with the mocks
    - Search, follow the Next_Cursors through every Page, count provider calls (none after the first search), then move the clock past the TTL and assert 410 with no provider call, and that repeating the search without a cursor calls the providers again.
    - _Requirements: 4.10, 4.11, 7.2, 7.3, 11.4, 11.5_

- [x] 7. Checkpoint: API
  - Run the backend tests and `docker compose up --build`, then request a first Page and follow its `nextCursor` by hand. Ensure all tests pass and ask the user if questions arise.

- [x] 8. Documentation
  - [x] 8.1 Update `SOLUTION.md`, the API documentation and the ADR
    - In `docs/adr/0011-keyset-pagination.md`, remove the "Benchmark result" section and the sentences that point to a benchmark, so the depth argument is stated as reasoning from how the two queries execute.
    - Replace the "Response bound" section with the pagination section (order, keyset query, cursor, 410, no total, keyset reasoning). Replace the `response-bound` setting row with `page-size` and `cursor-secret`. Update the sequence diagram that mentions `firstPage`. Document the `cursor` parameter, the `page` field and the 400 and 410 responses. Add to Assumptions and trade-offs that deep paging is bounded by the TTL and that users cannot jump to Page N.
    - _Requirements: 12.1, 12.2, 12.3, 7.4_
  - [x] 8.2 Add the AI_WORKFLOW entry
    - Add the entry for this spec to `docs/AI_WORKFLOW.md`.
    - _Requirements: 12.4_

- [x] 9. Final checkpoint
  - Run the full backend test suite. Ensure all tests pass and ask the user if questions arise.
