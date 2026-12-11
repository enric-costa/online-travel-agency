# Requirements Document

## Introduction

Spec 006 is Milestone M1. A user opens the browser, types an origin, a destination and a departure date, and sees the real aggregated offers of the three mock providers in a table. It replaces the placeholder content of the frontend with one minimal search page that calls the Search_API delivered by spec 004 through the same-origin proxy of the frontend container.

The frontend is not the evaluation focus, so the page stays small: three inputs, a search button, a results table and plain text for loading, error and empty states. It adds no state library, router, UI kit or styling effort. The Health_Line from spec 000 stays on the page so the stack check keeps working.

The Search_API returns one offer per provider, so the same itinerary can appear up to three times with different prices (deduplication arrives in spec 007, cheapest selection and markup in spec 008). The page shows the offers exactly as received, in the received order, and does not group, sort, filter or compute anything. It also surfaces failed or timed-out providers, because an empty offer list with failed providers is not the same as a route without flights.

Out of scope: filters, sorting, pagination, a detailed itinerary view, routing, state libraries, styling effort, internationalisation, client-side price or date logic, changes to the backend or to the mock providers, and the UI for later features (spec 016 extends this page).

## Glossary

- **OTA**: Online Travel Agency, the system being built.
- **Search_Page**: The single React page that holds the Search_Form, the Results_Table and the status messages.
- **Search_Form**: The part of the Search_Page with the origin, destination and date inputs and the search button.
- **Search_API**: The backend endpoint `GET /api/itineraries` from spec 004, reached through the Frontend_Proxy.
- **Frontend_Proxy**: The nginx location in the frontend container (and the Vite dev proxy) that forwards `/api/` to the backend, so the browser uses one origin.
- **Search_Response**: The JSON object returned by the Search_API on success, with `offers` and `providers` arrays.
- **Offer**: One entry of `offers` in the Search_Response: provider, offer id, price and ordered segments.
- **Segment**: One flight leg of an Offer: carrier code, carrier name, flight number, origin, destination, departure and arrival.
- **Provider_Status**: One entry of `providers` in the Search_Response: provider, status (`SUCCESS`, `FAILED` or `TIMED_OUT`) and elapsed milliseconds.
- **Problem_Response**: The `application/problem+json` body returned by the Search_API for errors, with an optional `errors` array of `parameter`, `code` and `message` entries.
- **Results_Table**: The HTML table that shows one row per Offer.
- **Loading_Message**: The text shown while a search request is in flight.
- **Error_Message**: The text shown when a search fails.
- **Empty_Message**: The text `No results` shown when a search succeeds with no offers and no provider problem.
- **Provider_Warning**: The text shown when at least one Provider_Status is not `SUCCESS`, naming the affected providers.
- **Health_Line**: The status text from spec 000 that shows whether the backend is healthy.
- **Assumptions_Section**: The section of `SOLUTION.md` that gathers every assumption and trade-off made by the specs.
- **Compose_Stack**: The full system started with `docker compose up --build`.
- **Known_Route**: A route, date and mock configuration for which the mock providers return offers, documented in the README demo steps.

## Requirements

### Requirement 1: Search form

**User Story:** As a traveller, I want to enter an origin, a destination and a date and start a search, so that I can see the available flights.

#### Acceptance Criteria

1. THE Search_Page SHALL render a Search_Form with an origin input, a destination input, a date input and a search button.
2. THE Search_Form SHALL give each input an accessible label that names its field.
3. THE Search_Form SHALL use a date input that produces a value in ISO-8601 `yyyy-MM-dd` format.
4. WHEN the user submits the Search_Form, THE Search_Page SHALL send exactly one request to the Search_API with the values of the origin, destination and date inputs as the `origin`, `destination` and `date` query parameters.
5. THE Search_Page SHALL URL-encode the query parameter values it sends.
6. WHEN the user presses the Enter key in an input of the Search_Form, THE Search_Page SHALL submit the Search_Form.
7. THE Search_Page SHALL NOT change the case of the origin and destination values, because the Search_API accepts any letter case.
8. IF the origin, destination or date input is empty when the Search_Form is submitted, THEN THE Search_Page SHALL NOT send a request and SHALL show the Error_Message that names the empty fields.

### Requirement 2: Loading state

**User Story:** As a traveller, I want to know that my search is running, so that I do not submit it again or think the page is stuck.

#### Acceptance Criteria

1. WHILE a search request is in flight, THE Search_Page SHALL show the Loading_Message.
2. WHILE a search request is in flight, THE Search_Page SHALL disable the search button.
3. WHEN a search request starts, THE Search_Page SHALL remove the previous Results_Table, Empty_Message, Provider_Warning and Error_Message.
4. WHEN a search request completes, THE Search_Page SHALL remove the Loading_Message and enable the search button.

### Requirement 3: Results table

**User Story:** As a traveller, I want the offers in a readable table, so that I can compare the flights the providers returned.

#### Acceptance Criteria

1. WHEN the Search_Response contains at least one Offer, THE Search_Page SHALL show a Results_Table with one row for each Offer.
2. THE Results_Table SHALL show these columns for each row: airline, flight numbers, departure time, arrival time, price and provider.
3. THE Results_Table SHALL show the carrier names of the Segments of an Offer in segment order, without repeating a carrier name that is adjacent to an identical one.
4. THE Results_Table SHALL show the flight numbers of the Segments of an Offer in segment order, separated by a comma and a space.
5. THE Results_Table SHALL show the departure time of the first Segment and the arrival time of the last Segment of an Offer.
6. THE Results_Table SHALL show times in UTC with the date and the hour and minute, and SHALL state in the column header that times are UTC.
7. THE Results_Table SHALL show the price amount with exactly two decimals followed by the currency code received from the Search_API.
8. THE Results_Table SHALL show the provider identifier received from the Search_API.
9. THE Results_Table SHALL list the rows in the order of the `offers` array.
10. THE Search_Page SHALL show the number of offers shown above the Results_Table.
11. THE Results_Table SHALL have column headers that are marked as table headers for assistive technologies.
12. THE Search_Page SHALL NOT group, sort, filter, deduplicate or alter the price of the Offers.

### Requirement 4: Empty results

**User Story:** As a traveller, I want a clear message when no flights match, so that I know the search worked and I can try another route.

#### Acceptance Criteria

1. WHEN the Search_Response contains no Offer and every Provider_Status is `SUCCESS`, THE Search_Page SHALL show the Empty_Message.
2. WHEN the Empty_Message is shown, THE Search_Page SHALL NOT show a Results_Table.
3. WHEN the Search_Response contains no Offer and at least one Provider_Status is not `SUCCESS`, THE Search_Page SHALL NOT show the Empty_Message.

### Requirement 5: Provider problems

**User Story:** As a traveller, I want to know when some providers did not answer, so that I do not mistake a partial list for the complete one.

#### Acceptance Criteria

1. WHEN at least one Provider_Status in the Search_Response is `FAILED` or `TIMED_OUT`, THE Search_Page SHALL show a Provider_Warning that names each affected provider.
2. WHEN the Search_Response contains offers and a Provider_Warning applies, THE Search_Page SHALL show both the Provider_Warning and the Results_Table.
3. WHEN every Provider_Status is `SUCCESS`, THE Search_Page SHALL NOT show a Provider_Warning.
4. WHEN the Search_Response contains no Offer and every provider is `FAILED` or `TIMED_OUT`, THE Search_Page SHALL show the Provider_Warning and SHALL NOT show the Empty_Message.

### Requirement 6: Errors

**User Story:** As a traveller, I want a clear message when the search fails, so that I know whether to fix my input or try again later.

#### Acceptance Criteria

1. IF the Search_API responds with HTTP 400 and a Problem_Response that has an `errors` array, THEN THE Search_Page SHALL show an Error_Message that lists the `message` of each entry.
2. IF the Search_API responds with a status outside 200 to 299 other than the case in criterion 1, THEN THE Search_Page SHALL show an Error_Message that states the search failed and can be tried again.
3. IF the request fails before a response is received, THEN THE Search_Page SHALL show an Error_Message that states the backend could not be reached.
4. IF the response body of a successful status is not a valid Search_Response, THEN THE Search_Page SHALL show an Error_Message that states the answer was not understood.
5. WHEN an Error_Message is shown, THE Search_Page SHALL NOT show a Results_Table, an Empty_Message or a Provider_Warning.
6. THE Search_Page SHALL NOT display stack traces, raw response bodies or exception class names.
7. WHEN an Error_Message is shown, THE Search_Page SHALL keep the values of the Search_Form inputs so the user can correct them and search again.
8. THE Search_Page SHALL announce the Loading_Message, the Error_Message and the Empty_Message to assistive technologies through a live region.

### Requirement 7: Stale responses

**User Story:** As a traveller, I want the page to show the answer to my latest search only, so that a slow earlier search never overwrites newer results.

#### Acceptance Criteria

1. WHEN the user submits a new search while another search is in flight, THE Search_Page SHALL ignore the response of the earlier search.
2. WHEN the Search_Page is removed from the document while a search is in flight, THE Search_Page SHALL NOT update its state with the response.

### Requirement 8: Integration with the stack

**User Story:** As the author, I want the page to work in the running stack without extra setup, so that the milestone can be demonstrated with one command.

#### Acceptance Criteria

1. THE Search_Page SHALL call the Search_API with a relative URL that starts with `/api/itineraries`, so that the Frontend_Proxy handles it on one origin.
2. WHEN the Compose_Stack is running and the user searches a Known_Route, THE Search_Page SHALL show a Results_Table with offers from each of the three provider identifiers `ALPHA`, `BETA` and `GAMMA`.
3. WHEN the Compose_Stack is running, THE Search_Page SHALL keep showing the Health_Line.
4. THE Search_Page SHALL require no change to the backend, the mock providers, the nginx configuration or `docker-compose.yml`.
5. WHEN `docker compose up --build` runs from a clean checkout, THE frontend image SHALL build with the Search_Page included and pass its healthcheck.

### Requirement 9: Minimal scope and dependencies

**User Story:** As the author, I want the frontend kept small, so that no time is lost on something that is not the evaluation focus.

#### Acceptance Criteria

1. THE Search_Page SHALL be implemented with React and TypeScript using the existing project setup.
2. THE Search_Page SHALL NOT add a routing library, a state management library, a UI component library or a CSS framework.
3. THE Search_Page SHALL NOT add a runtime dependency to `package.json`.
4. THE Search_Page SHALL type the Search_Response, Offer, Segment, Provider_Status and Problem_Response fields it reads.
5. THE Search_Page SHALL NOT contain filters, sorting, pagination or routing.

### Requirement 10: Testing

**User Story:** As the author, I want each page state covered by tests, so that M1 is verifiable and later specs can extend the page safely.

#### Acceptance Criteria

1. THE component tests SHALL run with the existing Vitest and Testing Library setup, with a stubbed `fetch` and without a running backend.
2. THE component tests SHALL cover a successful search with offers, a connecting offer with several Segments, an empty result, a partial provider failure, a total provider failure with no offers, a 400 response with an `errors` array, a non-400 error status, a network failure and an invalid response body.
3. THE component tests SHALL cover the loading state, including the disabled search button.
4. THE component tests SHALL cover empty input fields, and assert that no request is sent.
5. THE component tests SHALL assert the query string sent to the Search_API, including the encoding of the values.
6. THE component tests SHALL cover that the response of an earlier search is ignored after a newer search is submitted.
7. WHEN the Compose_Stack is not running, THE end-to-end smoke test SHALL NOT be part of the default test run and SHALL be runnable on demand.
8. WHEN the Compose_Stack is running, THE end-to-end smoke test SHALL load the frontend, search a Known_Route and assert a Results_Table with offers from all three provider identifiers.
9. WHEN the default frontend test run completes, THE existing frontend tests SHALL continue to pass, and `npm run build` SHALL succeed.

### Requirement 11: Documentation

**User Story:** As the author, I want the page documented as the work is done, so that the deliverable and the AI usage log are never reconstructed at the end.

#### Acceptance Criteria

1. WHEN the spec is complete, THE `SOLUTION.md` SHALL replace the pending frontend section with a short description of the Search_Page, its states and its call to the Search_API.
2. WHEN the spec is complete, THE `README.md` SHALL contain demo steps for Milestone M1 that give the command to start the stack, the address of the page and a Known_Route to search.
3. WHEN the spec is complete, THE `docs/AI_WORKFLOW.md` SHALL contain an entry for this spec recording prompts, agents and steering used, AI mistakes and corrections, and verification.
4. WHEN the spec is complete, THE Assumptions_Section of `SOLUTION.md` SHALL list the assumptions and trade-offs of this spec, including offers shown per provider without deduplication, times shown in UTC, and the absence of client-side validation beyond empty fields.
5. WHEN the spec is complete, THE `ROADMAP.md` entry for this spec SHALL still match what was delivered, and any change SHALL be recorded in its change log.
