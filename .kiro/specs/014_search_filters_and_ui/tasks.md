# Implementation Plan: Search filters and UI

## Overview

Deliver in two reviewable steps: the API first (ADR, domain filter, migration and Postgres query, request parsing and cursor), then the UI on top. Backend is Java 25 with Spring Boot and Maven. Frontend is React and TypeScript with Vitest. Each step leaves the build green and `docker compose up --build` working. With the store disabled the filters apply to the live result.

## Tasks

- [x] 1. Record the decision
  - [x] 1.1 Write the search filters ADR
    - Add `docs/adr/0012-search-filters.md` from the template and register it in `docs/adr/README.md`. Cover filters outside the Search_Key, any-segment carrier semantics, inclusive final-price max, the cursor bound to the filter and the invalidation of version 1 cursors, the carrier index options (semi-join driven by the keyset index, array and GIN as in ADR 0010, and the chosen denormalised index with bounded branches), and the single return of an offer that matches several carriers.
    - _Requirements: 1.1, 1.2, 1.3, 1.4, 1.5, 1.6_

- [x] 2. Add the filter to the domain
  - [x] 2.1 Add `OfferFilter`
    - Add the record in `com.ota.domain` with `NONE`, `matches`, `isEmpty`, carrier upper-casing and de-duplication into a sorted immutable set, and max price rescaled to two decimals and checked non-negative. Domain types only.
    - _Requirements: 2.2, 2.4, 3.2, 3.6, 6.4, 9.1, 9.4_
  - [x] 2.2 Write property test for the filter selection
    - **Property 1: The filter selects exactly the matching offers**
    - **Validates: Requirements 2.2, 2.4, 3.2, 4.4**
  - [x] 2.3 Write property test for normalisation and equality
    - **Property 2: Filter normalisation and equality are order, case and scale insensitive**
    - **Validates: Requirements 3.6, 6.4**
  - [x] 2.4 Change the ports
    - Add `OfferFilter filter` to `PageAnchor`. Change `PagedFlightSearcher.firstPage` to take the filter. Add the filter parameter to `ResultStore.readPage`. Adapt the fakes and the Postgres adapter signatures so the build compiles (adapter body in task 4).
    - _Requirements: 6.1, 9.2_
  - [x] 2.5 Apply the filter in `CachedFlightSearch` and `UnpagedFlightSearch`
    - On a hit read the filtered page. On a miss save the unfiltered set, then filter and sort the live result in memory. On a failed save return the filtered page with no next cursor. On a failed read fall back to live and filter. Build every anchor with the filter. `UnpagedFlightSearch` filters the live result and returns no cursors. Total failure answers as before.
    - _Requirements: 5.5, 5.6, 5.7, 6.5, 7.1, 7.2, 7.3, 7.4, 7.6_
  - [x] 2.6 Write decorator tests with a fake store
    - Examples: saved set is unfiltered, hit and miss with filters, failed save, failed read fallback, store disabled, no provider call for a second filter on a stored set, filter matching nothing gives an empty page with statuses.
    - **Property 6: Cursors carry the filter of their page**
    - **Validates: Requirements 6.5**
    - _Requirements: 4.3, 5.5, 5.7, 7.1, 7.2, 7.3, 7.4, 7.6_

- [x] 3. Checkpoint: domain
  - Run the backend tests. Ensure all tests pass and ask the user if questions arise.

- [x] 4. Add the carrier index and the filtered page query
  - [x] 4.1 Add migration V2
    - Add `V2__offer_carrier_price.sql`: add `final_price`, backfill from `offer`, set not null, create `offer_carrier_keyset_idx` on (`result_set_id`, `carrier_code`, `final_price`, `offer_id`).
    - _Requirements: 8.1, 8.2, 8.3_
  - [x] 4.2 Write the migration test
    - Apply V1, insert an offer with two carriers, apply V2, assert the carrier rows have the offer price, the column is not null and the index exists.
    - _Requirements: 8.3, 13.8_
  - [x] 4.3 Write the final price into the carrier rows on save
    - Update `insertChunk` in `PostgresResultStore`.
    - _Requirements: 8.4_
  - [x] 4.4 Implement the filtered `readPage`
    - Three fixed SQL shapes: no carrier (keyset query with an optional price bound), one carrier (ordered carrier index scan joined to `offer`), several carriers (bounded ordered branch per carrier, `UNION`, order, limit, join). Forward and backward, no `OFFSET`, bound parameters only.
    - _Requirements: 2.2, 3.2, 3.5, 5.1, 8.5, 8.6, 8.7, 8.8, 9.5_
  - [x] 4.5 Write property test for the price invariant of carrier rows
    - **Property 10: Carrier rows keep the offer price**
    - **Validates: Requirements 8.2, 8.4**
  - [x] 4.6 Write property test for Postgres versus in-memory filtering
    - Generate sets with heavy price ties and multi-carrier offers, at least 100 seeded cases.
    - **Property 7: The Postgres filter equals the in-memory filter**
    - **Validates: Requirements 7.5, 3.5, 5.3**
  - [x] 4.7 Write property test for filtered forward traversal
    - **Property 8: Filtered forward traversal is complete, ordered and full**
    - **Validates: Requirements 5.1, 5.2, 5.3**
  - [x] 4.8 Write property test for filtered backward traversal
    - **Property 9: Filtered backward traversal mirrors forward**
    - **Validates: Requirements 5.4**
  - [x] 4.9 Write the adapter examples and the `EXPLAIN` tests
    - Examples: prices 100, 200 and 300 with `maxPrice=200`; carrier on any segment; an offer matching two requested carriers once; max price 0; a filter matching nothing. Plans on a 200,000-offer set with a rare carrier after `ANALYZE`: one carrier uses `offer_carrier_keyset_idx` with no sort node under the limit, several carriers read a bounded number of rows, max price only uses `offer_keyset_idx`.
    - _Requirements: 2.3, 2.6, 3.3, 3.4, 3.5, 4.3, 8.5, 8.6, 8.8, 13.1, 13.2, 13.7_

- [x] 5. Checkpoint: adapter
  - Run the backend tests. Ensure all tests pass and ask the user if questions arise.

- [x] 6. Expose the filters in the API
  - [x] 6.1 Extend `SearchRequestParser`
    - Add `maxPrice` and `carrier` parsing and the `ParsedSearch` result. Codes `INVALID_MAX_PRICE` and `INVALID_CARRIER`. Validate before any store or provider call and report every error together.
    - _Requirements: 2.1, 2.5, 2.6, 3.1, 3.6, 3.7, 4.1, 4.2_
  - [x] 6.2 Write property test for parameter classification
    - **Property 3: Parameter classification**
    - **Validates: Requirements 2.5, 3.7, 4.1**
  - [x] 6.3 Move `CursorCodec` to version 2 
    - Add the `m` and `c` fields, reject other versions and any unexpected field set, keep the signature check first.
    - _Requirements: 6.1, 6.6, 6.7_
  - [x] 6.4 Write property test for the cursor round trip
    - **Property 4: Cursor round trip with filter**
    - **Validates: Requirements 6.1**
  - [x] 6.5 Bind the cursor to the filter in `ItinerariesController`
    - Accept `maxPrice` and a repeatable `carrier`, pass the filter to `firstPage`, and compare the anchor filter with the request filter before reading the store.
    - _Requirements: 6.2, 6.3, 6.4, 6.5_
  - [x] 6.6 Write property test for cursor and filter binding
    - **Property 5: A cursor works only with its own filter**
    - **Validates: Requirements 6.2, 6.3, 6.4**
  - [x] 6.7 Write the API tests
    - Each invalid `maxPrice` and `carrier` value answers 400 with its code, errors reported together, a version 1 cursor answers 400, `200` and `200.00` and carriers in another order or case are accepted, the invalid cursor body leaks nothing, the disabled store filters the live result, and with the mocks a second search with other filters calls no provider.
    - _Requirements: 4.1, 4.2, 5.5, 6.6, 6.7, 7.4, 13.4, 13.5, 13.6_

- [x] 7. Checkpoint: API
  - Run the backend tests. Ensure all tests pass and ask the user if questions arise.

- [x] 8. Extend the search page
  - [x] 8.1 Extend the API client and types
    - Add `page` to `SearchResponse` and its guard, `maxPrice`, `carriers` and `cursor` to `SearchQuery`, the URL building that sends only present values, and the `expired` result for 410. Extend `searchApi.test.ts`.
    - _Requirements: 10.3, 10.4, 11.9, 12.6_
  - [x] 8.2 Add the filter inputs and carrier parsing
    - Add the labelled "Max price" and "Carriers" inputs to `SearchForm.tsx` and a `parseCarriers` helper that splits on commas and whitespace.
    - _Requirements: 10.1, 10.2_
  - [x] 8.3 Add the pager and wire paging in `SearchPage`
    - Add `Pager.tsx`. Keep the submitted query apart from the form values, page with the submitted query and the cursor, discard cursors on submit, disable the form and the pager while loading, show the expired message on 410 without offers, and keep the controls usable after a failed paging request.
    - _Requirements: 10.3, 10.5, 10.6, 11.1, 11.2, 11.3, 11.4, 11.5, 11.6, 11.7, 11.8, 11.9, 11.10, 12.1, 12.7_
  - [x] 8.4 Update `ResultsView`
    - Show the pager, "N offers on this page", the empty state and the partial notice on every page. Keep the final price and provider columns.
    - _Requirements: 12.2, 12.3, 12.4, 12.5, 12.8_
  - [x] 8.5 Write the component tests
    - Filter inputs and the request they produce, carrier parsing examples, pager enabled and disabled states, paging with the submitted query after editing the form, cursors discarded on a new search, 410 message, empty state, 400 messages, malformed body, partial notice on first and later pages, stale answer ignored.
    - _Requirements: 10.1, 10.2, 10.3, 10.4, 10.5, 11.1, 11.2, 11.3, 11.4, 11.5, 11.6, 11.7, 11.8, 11.9, 11.10, 12.1, 12.2, 12.3, 12.4, 12.6, 12.7, 13.9_

- [x] 9. Checkpoint: frontend
  - Run the frontend build and tests. Ensure all tests pass and ask the user if questions arise.

- [x] 10. Verify on the stack and document
  - [x] 10.1 Check the stack end to end
    - Run `docker compose up --build`, search, filter by carrier and max price, move next and previous, and repeat a search with other filters to confirm no provider call. Record the steps as the M2 demo script. Add a Playwright check only if the project already has one.
    - _Requirements: 5.5, 13.10_
  - [x] 10.2 Update `SOLUTION.md` and the README
    - Search API filters section, frontend section, assumptions and trade-offs (any-segment semantics, inclusive final price, old cursors invalid after upgrade, no total count), and the M2 demo steps.
    - _Requirements: 14.1, 14.2, 14.3, 14.4_
  - [x] 10.3 Add the `docs/AI_WORKFLOW.md` entry
    - Prompts, agents and steering, what the AI got wrong and how it was corrected, and how the output was verified.
    - _Requirements: 14.5_

## Notes

- Property tests follow the project's seeded JUnit pattern, with at least 100 seeds. No new test library is added.
- Version 1 cursors from spec 013 stop working after this spec. They live at most one TTL.
- Commits use the prefix `014`, and only when the user asks.

## Task Dependency Graph

```json
{
"waves": [
  { "id": 0, "tasks": ["1.1"] },
  { "id": 1, "tasks": ["2.1"] },
  { "id": 2, "tasks": ["2.2", "2.3", "2.4"] },
  { "id": 3, "tasks": ["2.5"] },
  { "id": 4, "tasks": ["2.6"] },
  { "id": 5, "tasks": ["3"] },
  { "id": 6, "tasks": ["4.1"] },
  { "id": 7, "tasks": ["4.2", "4.3"] },
  { "id": 8, "tasks": ["4.4"] },
  { "id": 9, "tasks": ["4.5", "4.6", "4.7", "4.8", "4.9"] },
  { "id": 10, "tasks": ["5"] },
  { "id": 11, "tasks": ["6.1", "6.3"] },
  { "id": 12, "tasks": ["6.2", "6.4", "6.5"] },
  { "id": 13, "tasks": ["6.6", "6.7"] },
  { "id": 14, "tasks": ["7"] },
  { "id": 15, "tasks": ["8.1", "8.2"] },
  { "id": 16, "tasks": ["8.3"] },
  { "id": 17, "tasks": ["8.4"] },
  { "id": 18, "tasks": ["8.5"] },
  { "id": 19, "tasks": ["9"] },
  { "id": 20, "tasks": ["10.1", "10.2", "10.3"] }
]
}
```
