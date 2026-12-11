# Implementation Plan: 006_minimal_search_page

## Overview

Adds one minimal React + TypeScript search page to `frontend/src`. Work order: API types and module, display helpers, form and results components, page wiring, tests, stack checks, then documentation. No backend, mock, nginx or compose change, and no new dependency. Commit messages use the prefix `006`.

## Notes

- No property-based tests: the design marks this feature as UI rendering, so all tests are example-based.
- The smoke check in task 7.3 is run on demand and stays out of the default test run.
- Only `frontend/src` and documentation files change. Do not edit the backend, the mocks, `nginx.conf` or `docker-compose.yml`.

## Tasks

- [x] 1. Add the API contract and the search module
  - [x] 1.1 Create `api/searchTypes.ts` with the Segment, Offer, ProviderStatus, SearchResponse and ProblemResponse types
    - Type only the fields the page reads, as listed in the design
    - _Requirements: 9.4_
  - [x] 1.2 Create `api/searchApi.ts` with `searchItineraries(query, signal)` and the `SearchResult` union
    - Build the relative URL `/api/itineraries` with `URLSearchParams`, without changing the case of the values
    - Map each outcome to `success`, `validation`, `server`, `network`, `invalid` or `aborted`, and never throw
    - Add a hand-written type guard for the Search_Response that rejects offers with no segments
    - Never expose raw bodies or exception text
    - _Requirements: 1.4, 1.5, 1.7, 6.1, 6.2, 6.3, 6.4, 6.6, 8.1, 9.3_
  - [x] 1.3 Write unit tests in `api/searchApi.test.ts` for every `SearchResult` kind
    - Cover the encoded query string, 400 with `errors`, 400 without `errors`, 500, a rejected `fetch`, an `AbortError`, invalid JSON, a missing segment field and an offer with an empty `segments` array
    - _Requirements: 6.1, 6.2, 6.3, 6.4, 10.2, 10.5_

- [x] 2. Add the display helpers
  - [x] 2.1 Create `format.ts` with `airlineNames`, `flightNumbers`, `formatUtc` and `formatPrice`
    - Collapse only adjacent identical carrier names, join flight numbers with a comma and a space, format UTC as `YYYY-MM-DD HH:mm` from the UTC fields, show an unparsable instant unchanged, and format the price with two decimals and the currency
    - _Requirements: 3.3, 3.4, 3.6, 3.7_
  - [x] 2.2 Write unit tests in `format.test.ts`
    - Cover repeated and non-adjacent carriers, a single segment, a UTC date boundary such as `2026-01-01T23:59:00Z`, an unparsable instant, and prices such as `86.94`, `100` and `0.5`
    - _Requirements: 3.3, 3.4, 3.6, 3.7_

- [x] 3. Build the form and results components
  - [x] 3.1 Create `SearchForm.tsx`
    - Three labelled controlled inputs (origin and destination as text, date as `type="date"`) in a `<form noValidate>` with a submit button that can be disabled
    - _Requirements: 1.1, 1.2, 1.3, 1.6, 2.2_
  - [x] 3.2 Create `ResultsTable.tsx`
    - Columns Airline, Flight numbers, Departure (UTC), Arrival (UTC), Price and Provider, with `<th scope="col">`, rows keyed by `offerId` in API order, first departure and last arrival per offer, and no grouping, sorting or price changes
    - _Requirements: 3.1, 3.2, 3.5, 3.6, 3.8, 3.9, 3.11, 3.12_
  - [x] 3.3 Create `ResultsView.tsx`
    - Show the Provider_Warning naming each non-`SUCCESS` provider and its status, the offer count above the table, and `No results` in a `role="status"` element only when there are no offers and every provider is `SUCCESS`
    - _Requirements: 3.10, 4.1, 4.2, 4.3, 5.1, 5.2, 5.3, 5.4, 6.8_

- [x] 4. Create the page and wire it into the app
  - [x] 4.1 Create `SearchPage.tsx` with the `PageState` union (`idle`, `loading`, `success`, `failure`)
    - Keep the three form values in separate state so a failure never clears them
    - On submit, show an error that names the empty fields and send no request when a field is blank
    - Otherwise abort the previous request, create a new `AbortController`, set `loading`, call `searchItineraries`, and map the result to `success` or `failure` with the fixed texts from the design, using an exhaustive `switch` with a `never` check
    - Ignore `aborted` results and results of a controller that is no longer current
    - Abort the current request on unmount
    - Show the Loading_Message in a `role="status"` live region and the Error_Message in a `role="alert"` element, and disable the button while loading
    - _Requirements: 1.4, 1.8, 2.1, 2.2, 2.3, 2.4, 6.1, 6.2, 6.3, 6.4, 6.5, 6.7, 6.8, 7.1, 7.2, 9.1, 9.5_
  - [x] 4.2 Update `App.tsx` to render the title, `SearchPage` and the existing `HealthPage`
    - Add at most one small `index.css` imported by `main.tsx` if the table needs basic readability, with no framework
    - _Requirements: 8.3, 8.4, 9.2, 9.3_

- [x] 5. Write the component tests
  - [x] 5.1 Create `SearchPage.test.tsx` for the success paths
    - Cover the labelled form fields, a successful search with rows in API order and all six columns, the offer count, a connecting offer with several segments, a repeated carrier, the UTC time and two-decimal price format, the exact query string sent including encoding and unchanged case, and submission with the Enter key
    - _Requirements: 1.1, 1.2, 1.4, 1.5, 1.6, 1.7, 3.1, 3.2, 3.3, 3.4, 3.5, 3.6, 3.7, 3.9, 3.10, 8.1, 10.1, 10.2, 10.5_
  - [x] 5.2 Add tests for loading, empty and provider-problem states
    - Cover the loading text and disabled button while `fetch` is pending, clearing of earlier results when a new search starts, `No results` with no table, a partial failure showing the warning and the table, a total failure with no offers showing the warning and no `No results`, and no warning when all providers are `SUCCESS`
    - _Requirements: 2.1, 2.2, 2.3, 2.4, 4.1, 4.2, 4.3, 5.1, 5.2, 5.3, 5.4, 10.2, 10.3_
  - [x] 5.3 Add tests for errors and validation
    - Cover empty fields (no request, message names only the empty fields), 400 with an `errors` array (messages listed, form values kept, no table), 400 without `errors`, a 500, a rejected `fetch`, an invalid response body, no raw body text in the DOM, and the `role="status"` and `role="alert"` regions
    - _Requirements: 1.8, 6.1, 6.2, 6.3, 6.4, 6.5, 6.6, 6.7, 6.8, 10.2, 10.4_
  - [x] 5.4 Add tests for stale responses and unmount
    - Use two deferred requests: the second resolves first, then the first resolves, and the page still shows the second result. Also unmount while a request is pending, resolve it, and assert no error and no state update
    - _Requirements: 7.1, 7.2, 10.6_
  - [x] 5.5 Extend `App.test.tsx` to assert the heading, the search form and the Health_Line are all present
    - Keep the existing health test passing
    - _Requirements: 8.3, 10.9_

- [x] 6. Checkpoint: frontend tests and build
  - Run `npm test` and `npm run build` in `frontend`, fix any failure, and report the results
  - _Requirements: 10.9_

- [x] 7. Verify against the running stack
  - [x] 7.1 Run `docker compose up --build -d --wait` and confirm the frontend image builds with the page and passes its healthcheck
    - _Requirements: 8.4, 8.5_
  - [x] 7.2 Confirm the Known_Route by reading the mock catalogue (`curl http://localhost:8081/itineraries`) and the backend answer for it
    - Record the route and date in the README demo steps. The compose file fixes one itinerary per day, so confirm it is offered by all three providers
    - _Requirements: 8.2_
  - [x] 7.3 Run the end-to-end smoke check on demand with the `playwright-cli` skill
    - Open `http://localhost:3000`, search the Known_Route, assert a table with rows for `ALPHA`, `BETA` and `GAMMA`, then search an unknown route and assert `No results`. Add no dependency to `package.json` and keep it out of `npm test`. Record the commands and the observed result for the AI_WORKFLOW entry
    - _Requirements: 8.2, 10.7, 10.8_
  - [x] 7.4 Stop the stack when finished (`docker compose down`)
    - _Requirements: 8.5_

- [x] 8. Update the documentation
  - [x] 8.1 Replace the pending frontend section 4.5 in `SOLUTION.md` with a short description of the Search_Page
    - Describe its states, the relative call to `/api/itineraries`, the provider warning and the same-origin proxy, and correct the stale "spec 005" references it touches
    - _Requirements: 11.1_
  - [x] 8.2 Add the M1 demo steps to `README.md`
    - Give the start command, the page address `http://localhost:3000` and the confirmed Known_Route
    - _Requirements: 11.2_
  - [x] 8.3 Add the assumptions and trade-offs of this spec to the Assumptions_Section of `SOLUTION.md`
    - Offers shown per provider without deduplication, times in UTC, client validation limited to empty fields, a hand-written response guard, and an on-demand smoke test
    - _Requirements: 11.4_
  - [x] 8.4 Add the entry for this spec to `docs/AI_WORKFLOW.md`
    - Record the prompts, the agents and steering used, what the AI got wrong and how it was corrected, and how the output was verified, including the test and smoke results
    - _Requirements: 11.3_
  - [x] 8.5 Check that the `ROADMAP.md` entry for this spec still matches what was delivered, and record any difference in its change log
    - _Requirements: 11.5_

- [x] 9. Final checkpoint
  - Re-run `npm test` and `npm run build`, confirm the backend tests are unaffected by running `mvn test` in `backend` if any shared file changed, and confirm that no file outside `frontend/src` and the documentation was modified

## Task Dependency Graph

```json
{
  "waves": [
    { "id": 0, "tasks": ["1.1", "2.1"] },
    { "id": 1, "tasks": ["1.2", "2.2", "3.1", "3.2"] },
    { "id": 2, "tasks": ["1.3", "3.3"] },
    { "id": 3, "tasks": ["4.1"] },
    { "id": 4, "tasks": ["4.2", "5.1", "5.2", "5.3", "5.4"] },
    { "id": 5, "tasks": ["5.5"] },
    { "id": 6, "tasks": ["6"] },
    { "id": 7, "tasks": ["7.1"] },
    { "id": 8, "tasks": ["7.2"] },
    { "id": 9, "tasks": ["7.3"] },
    { "id": 10, "tasks": ["7.4", "8.1", "8.2", "8.3"] },
    { "id": 11, "tasks": ["8.4", "8.5"] },
    { "id": 12, "tasks": ["9"] }
  ]
}
```
