# Design Document

## Overview

Spec 006 adds one minimal React + TypeScript search page to the existing frontend. The user enters an origin, a destination and a date, submits, and sees the offers returned by `GET /api/itineraries` (spec 004) in a table. The page reaches the backend through the existing same-origin proxy (nginx in the container, the Vite proxy in development), so no backend, mock, nginx or compose change is needed.

Key decisions:

- **Plain `fetch` and React state, no new dependencies.** The page has one request and a handful of states. A discriminated union modelled with `useState` is enough. No router, state library, UI kit or CSS framework (Requirements 9.2, 9.3).
- **The search logic lives in a small API module, the rendering in components.** `searchApi.ts` turns an HTTP outcome into a typed result and never throws. Components only render. This keeps the component tests simple (stub `fetch`, assert the DOM) and keeps the contract in one place.
- **A page state union, not several booleans.** `idle | loading | success | failure` makes impossible combinations (for example an error and a table at once) unrepresentable, which covers Requirement 6.5 by construction.
- **Stale responses are discarded with `AbortController`.** Starting a search aborts the previous request. Unmounting aborts the current one. The aborted request is ignored, so an older, slower answer never overwrites a newer one (Requirement 7).
- **Offers are rendered exactly as received.** No grouping, sorting or arithmetic. Spec 007 and 008 will change what the API returns, not how this table works (Requirement 3.12).
- **Provider problems are visible.** The API already reports a status per provider. An empty list with a failed provider shows a warning instead of "No results" (Requirements 4 and 5).
- **The Health_Line stays.** `HealthPage` from spec 000 is kept and shown below the title (Requirement 8.3).

Verified against the workspace: the frontend uses React 19, Vitest with jsdom and Testing Library, and `vite.config.ts` already proxies `/api` to `localhost:8080`. `nginx.conf` already proxies `/api/` to `backend:8080`. The backend response fields come from `SOLUTION.md` section 4.4 (`offers[].provider`, `offerId`, `price`, `segments[]`, `providers[]`). Not verified: the exact route and date that the compose mocks serve for a Known_Route. `docker-compose.yml` currently fixes `MOCK_DAYS=1` and one itinerary per day with seed 42, and `SOLUTION.md` names `LIS` to `FCO` on `2026-01-01`. The README demo step must be confirmed against a live run during the implementation tasks.

## Architecture

```mermaid
flowchart LR
  Browser -->|":3000"| Nginx[frontend: nginx]
  Nginx -->|"/api/ proxy"| Backend[backend :8080]
  Backend --> Mocks[mock-alpha / beta / gamma]

  subgraph SPA[React app]
    App --> SearchPage
    App --> HealthPage
    SearchPage --> SearchForm
    SearchPage --> ResultsView
    ResultsView --> ResultsTable
    SearchPage --> searchApi[searchApi.ts]
    ResultsTable --> format[format.ts]
  end
  searchApi -->|"fetch /api/itineraries"| Nginx
```

Page state machine:

```mermaid
stateDiagram-v2
  [*] --> idle
  idle --> loading: submit with all fields filled
  idle --> failure: submit with empty fields (no request)
  loading --> success: 2xx and valid body
  loading --> failure: 400 / other status / network / invalid body
  loading --> loading: new submit (previous request aborted)
  success --> loading: submit
  failure --> loading: submit
  success --> failure: submit with empty fields
  failure --> failure: submit with empty fields
```

Files (all under `frontend/src`):

| File | Responsibility |
|---|---|
| `api/searchTypes.ts` | TypeScript types of the Search_Response, Offer, Segment, Provider_Status and Problem_Response fields the page reads. |
| `api/searchApi.ts` | `searchItineraries(query, signal)`: builds the URL, calls `fetch`, maps every outcome to a `SearchResult`. |
| `format.ts` | Pure display helpers: airline names, flight numbers, UTC time, price. |
| `SearchPage.tsx` | Owns the form values and the page state. Runs the search. Renders the form, the live region and the results view. |
| `SearchForm.tsx` | Three labelled inputs and the button. Controlled by props. |
| `ResultsView.tsx` | Renders the success state: count, Provider_Warning, Empty_Message or table. |
| `ResultsTable.tsx` | The table of offers. |
| `App.tsx` | Title, `SearchPage` and `HealthPage`. |

Nothing outside `frontend/` changes, except documentation (`SOLUTION.md`, `README.md`, `docs/AI_WORKFLOW.md`) and, if needed, a roadmap change-log line.

## Components and Interfaces

### API types (`api/searchTypes.ts`)

```ts
export type ProviderId = string // 'ALPHA' | 'BETA' | 'GAMMA' today. Kept open so a new provider needs no change here.

export type Segment = {
  carrierCode: string
  carrierName: string
  flightNumber: string
  origin: string
  destination: string
  departure: string // ISO-8601 UTC instant
  arrival: string   // ISO-8601 UTC instant
}

export type Offer = {
  provider: ProviderId
  offerId: string
  price: { amount: number; currency: string }
  segments: Segment[]
}

export type ProviderStatusValue = 'SUCCESS' | 'FAILED' | 'TIMED_OUT'

export type ProviderStatus = {
  provider: ProviderId
  status: ProviderStatusValue
  elapsedMs: number
}

export type SearchResponse = {
  offers: Offer[]
  providers: ProviderStatus[]
}

export type ProblemResponse = {
  errors?: { parameter: string; code: string; message: string }[]
}
```

### API module (`api/searchApi.ts`)

```ts
export type SearchQuery = { origin: string; destination: string; date: string }

export type SearchResult =
  | { kind: 'success'; response: SearchResponse }
  | { kind: 'validation'; messages: string[] }   // HTTP 400 with an errors array
  | { kind: 'server' }                            // any other non-2xx status
  | { kind: 'network' }                           // fetch rejected (not an abort)
  | { kind: 'invalid' }                           // 2xx with a body that is not a SearchResponse
  | { kind: 'aborted' }                           // the request was cancelled by the page

export async function searchItineraries(query: SearchQuery, signal: AbortSignal): Promise<SearchResult>
```

Behaviour:

1. Build the URL with `URLSearchParams`, which encodes the values: `/api/itineraries?origin=...&destination=...&date=...` (Requirements 1.4, 1.5, 8.1). Values are sent as typed, with no case change (1.7).
2. Call `fetch(url, { signal })`. A rejection caused by an abort returns `aborted`. Any other rejection returns `network` (6.3).
3. If the status is 400, try to parse the body as `ProblemResponse`. When it has a non-empty `errors` array, return `validation` with each `message` (6.1). If the body cannot be parsed or has no `errors`, return `server` (6.2).
4. Any other non-2xx status returns `server` (6.2).
5. On 2xx, parse JSON and check the shape with a small hand-written type guard (`offers` and `providers` are arrays, each offer has a string provider, a numeric price amount, a string currency and a `segments` array whose entries have the string fields above). If parsing or the guard fails, return `invalid` (6.4). The guard checks only the fields the page reads.
6. The function never throws and never exposes the raw body or exception text (6.6).

A hand-written guard is chosen over a schema library because the page reads few fields and Requirement 9.3 forbids a new runtime dependency.

### Display helpers (`format.ts`)

All functions are pure.

```ts
export function airlineNames(segments: Segment[]): string  // carrier names in order, adjacent duplicates collapsed, joined by ' / '
export function flightNumbers(segments: Segment[]): string // flight numbers in order, joined by ', '
export function formatUtc(instant: string): string         // 'YYYY-MM-DD HH:mm' in UTC
export function formatPrice(price: { amount: number; currency: string }): string // amount.toFixed(2) + ' ' + currency
```

- `airlineNames` collapses only adjacent identical names, so a VY then IB then VY itinerary keeps all three (3.3).
- `formatUtc` builds the text from the UTC fields of `new Date(instant)` and does not use the browser time zone, so the result is the same on every machine and in the tests (3.6). An unparsable instant is shown unchanged rather than as `Invalid Date`.
- `formatPrice` uses `toFixed(2)`. The amount arrives as a JSON number with two decimals, so no rounding is introduced (3.7). The page does no arithmetic on prices (3.12).

### `SearchPage`

State:

```ts
type PageState =
  | { phase: 'idle' }
  | { phase: 'loading' }
  | { phase: 'success'; response: SearchResponse }
  | { phase: 'failure'; messages: string[] }
```

Form values (`origin`, `destination`, `date`) are separate `useState` strings. They are never reset by a failure, so the user can correct them (6.7).

Submit handler:

1. `preventDefault()`.
2. If any field is empty after `trim()`, set `failure` with a message that names the empty fields, send no request, and return (1.8). The Search_Page does not abort an in-flight request in this case.
3. Abort the previous controller, create a new `AbortController`, keep it in a `useRef`, set `loading` (2.1, 2.3).
4. Await `searchItineraries`. If the result is `aborted`, or the controller is no longer the current one, return without setting state (7.1).
5. Map the result to the next state: `success` for `success`, otherwise `failure` with the message list for that kind (6.1 to 6.4).

An effect cleanup aborts the current controller on unmount (7.2).

Error texts (plain, fixed, no backend text except the 400 `message` values, which the API defines as safe):

| Kind | Text |
|---|---|
| `validation` | The list of `message` values from the API. |
| `server` | `The search failed. Please try again.` |
| `network` | `The backend could not be reached. Please try again.` |
| `invalid` | `The answer from the backend was not understood.` |
| empty fields | `Please fill in: origin, destination.` (names only the empty fields) |

Rendering:

- `SearchForm` with `disabled` button while `loading` (2.2). Inputs stay enabled so the user can edit during a search.
- One element with `role="status"` and `aria-live="polite"` that holds the Loading_Message while loading. A separate element with `role="alert"` holds the Error_Message, so errors are announced assertively (6.8). The Empty_Message is rendered inside a `role="status"` element in `ResultsView` (6.8).
- On `success`, `ResultsView` renders the count, the Provider_Warning if any, then either the Empty_Message or the table.

### `SearchForm`

A `<form>` with three labelled inputs and a submit button:

| Field | Element | Notes |
|---|---|---|
| Origin | `<input type="text">`, label `Origin` | `maxLength` is not set, so the backend remains the validator. `autoComplete="off"`. |
| Destination | `<input type="text">`, label `Destination` | same |
| Date | `<input type="date">`, label `Date` | Produces `yyyy-MM-dd` (1.3). |

Labels use `<label htmlFor>` (1.2). Enter submits because the inputs are in a form with a submit button (1.6). The form has `noValidate` so the page's own empty check, not browser popups, produces the message (1.8) and the behaviour is testable in jsdom.

### `ResultsView` and `ResultsTable`

```tsx
<ResultsView response={response} />
```

Rules in order:

1. `problems = response.providers.filter(p => p.status !== 'SUCCESS')`.
2. If `problems` is not empty, render the Provider_Warning: `Some providers did not answer: ALPHA (timed out), BETA (failed).` Naming each provider and its status (5.1, 5.4).
3. If `offers.length === 0` and `problems` is empty, render `No results` in a `role="status"` element and no table (4.1, 4.2).
4. If `offers.length === 0` and `problems` is not empty, render only the warning (4.3, 5.4).
5. If `offers.length > 0`, render `N offers` above the table (3.10) and the table, together with the warning if any (5.2). When no problems exist the warning is absent (5.3).

Table columns and headers (`<th scope="col">`, 3.11):

| Header | Content |
|---|---|
| Airline | `airlineNames(segments)` |
| Flight numbers | `flightNumbers(segments)` |
| Departure (UTC) | `formatUtc(first segment departure)` |
| Arrival (UTC) | `formatUtc(last segment arrival)` |
| Price | `formatPrice(price)` |
| Provider | `offer.provider` |

Rows are keyed by `offerId` and rendered in array order (3.9). Offers with an empty `segments` array are rejected by the type guard as `invalid`, so the first and last segment always exist.

### Wiring

`App.tsx` renders the heading, `SearchPage` and `HealthPage`. `main.tsx` does not change. A small stylesheet is not added. The default browser table styling is acceptable, and a `border` attribute is not used. If basic readability needs it, a few inline-free rules go into one `index.css` imported by `main.tsx`, without a framework (9.2).

## Data Models

The page owns no persistent data. The models are the types in `api/searchTypes.ts` (the API contract), `SearchQuery`, `SearchResult` and `PageState` above. They are in-memory only and live as long as the page.

Mapping from API to display:

| API field | Display |
|---|---|
| `offers[].segments[].carrierName` | Airline column (adjacent duplicates collapsed) |
| `offers[].segments[].flightNumber` | Flight numbers column |
| `offers[].segments[0].departure` | Departure (UTC) column |
| `offers[].segments[last].arrival` | Arrival (UTC) column |
| `offers[].price` | Price column, two decimals plus currency |
| `offers[].provider` | Provider column |
| `providers[].provider`, `status` | Provider_Warning text when `status` is not `SUCCESS` |
| `elapsedMs`, `offerId`, segment airports | Not displayed |

## Error Handling

| Condition | Result | Requirement |
|---|---|---|
| Empty field on submit | No request. Error_Message names the empty fields. | 1.8 |
| HTTP 400 with `errors` | Error_Message with each `message`. | 6.1 |
| HTTP 400 without usable `errors`, 404, 405, 5xx | `The search failed. Please try again.` | 6.2 |
| `fetch` rejects (backend down, proxy 502 is a status, not a rejection) | `The backend could not be reached. Please try again.` | 6.3 |
| 2xx with invalid JSON or wrong shape | `The answer from the backend was not understood.` | 6.4 |
| Aborted by a newer search or by unmount | Ignored, no state change. | 7.1, 7.2 |
| Provider failed or timed out | Provider_Warning, table still shown if offers exist. | 5.1, 5.2 |

The page never shows response bodies, stack traces or class names (6.6). An unexpected exception inside rendering is not caught by a custom error boundary, because the page has no state that justifies one. React's default behaviour applies.

## Correctness Properties

Not applicable. The feature is UI rendering and a single HTTP boundary, so no universal property is defined and no property-based tests are planned. The Testing Strategy uses example-based tests.

## Testing Strategy

Property-based testing is not used. The behaviour is UI rendering and one HTTP boundary with a handful of discrete states, so example-based component tests with a stubbed `fetch` give clearer evidence than generated inputs. The display helpers are small and pure, and are covered by example tests with boundary values.

### Component tests (Vitest, Testing Library, user-event, `fetch` stubbed)

`SearchPage.test.tsx` covers Requirements 1 to 7 and 10.2 to 10.6:

| Case | Asserts | Requirements |
|---|---|---|
| Form fields | Three labelled inputs and a button exist. | 1.1, 1.2 |
| Successful search | Table with rows in API order, all six columns, count text, no warning. | 3.1, 3.2, 3.9, 3.10 |
| Connecting offer | Several carriers and flight numbers joined, first departure, last arrival. | 3.3 to 3.5 |
| Repeated carrier | `VY / IB / VY` keeps all three, `VY, VY` collapses to one. | 3.3 |
| Price and time format | `86.94 EUR`, `2026-01-01 05:05` in UTC. | 3.6, 3.7 |
| Query string | The stubbed `fetch` receives `/api/itineraries?origin=...&destination=...&date=...`, values encoded (for example a space in the origin), case unchanged. | 1.4, 1.5, 1.7, 8.1 |
| Enter key | Pressing Enter in an input submits once. | 1.6 |
| Empty fields | No `fetch` call. Message names only the empty fields. | 1.8, 10.4 |
| Loading | While `fetch` is pending: loading text, disabled button. After it resolves: gone, enabled. | 2.1, 2.2, 2.4 |
| Previous results cleared | A new search removes the old table and messages immediately. | 2.3 |
| Empty result | `No results`, no table. | 4.1, 4.2 |
| Partial failure | Warning names the provider and its status, table shown. | 5.1, 5.2 |
| Total failure, no offers | Warning shown, `No results` absent. | 4.3, 5.4 |
| All success | No warning. | 5.3 |
| 400 with `errors` | Each message listed, no table, form values kept. | 6.1, 6.5, 6.7 |
| 400 without `errors`, 500 | Generic failure text. | 6.2 |
| `fetch` rejects | Backend-unreachable text. | 6.3 |
| Invalid body | Not-understood text. | 6.4 |
| No leaking | The DOM does not contain the raw body text of a failing response. | 6.6 |
| Live regions | Loading and empty messages sit in `role="status"`, the error in `role="alert"`. | 6.8 |
| Stale response | Two deferred requests. The second resolves first, then the first resolves. The page shows the second. | 7.1, 10.6 |
| Unmount | Unmount while pending, then resolve. No state update warning and no error. | 7.2 |

`App.test.tsx` is extended: the heading, the search form and the Health_Line are all present (8.3). The existing health test continues to pass (10.9).

`searchApi.test.ts` covers the mapping of every `SearchResult` kind, including a response where a segment field is missing (`invalid`) and an `AbortError` rejection (`aborted`). `format.test.ts` covers the helpers, including an unparsable instant and a UTC date boundary (for example `2026-01-01T23:59:00Z`).

### Build and type check

`npm test` and `npm run build` (`tsc -b && vite build`) are run and reported (10.9). The strict TypeScript settings catch an unhandled `SearchResult` kind through an exhaustive `switch` with a `never` check (9.4).

### Stack checks (on demand)

- **Compose build check (8.5):** `docker compose up --build -d --wait` from a clean state, then confirm the frontend healthcheck passes.
- **End-to-end smoke test (10.7, 10.8):** a Playwright script is not added to the default run. The roadmap allows a manual or Playwright smoke test. This spec uses the already available `playwright-cli` skill to drive the running stack once: open `http://localhost:3000`, search the Known_Route, and check that the table has rows for `ALPHA`, `BETA` and `GAMMA`. The commands and the observed result are recorded in the AI_WORKFLOW entry and the README demo steps. No test dependency is added to `package.json`. If a repeatable test is wanted later, it can be added as a script outside the default `npm test`.
- **Known_Route confirmation:** before writing the README steps, run the stack and read the route and date from the mocks (`curl http://localhost:8081/itineraries`), then confirm that the page lists all three providers for it.

### Requirement coverage

| Requirement | Covered by |
|---|---|
| 1 Search form | `SearchForm`, `SearchPage` submit handler, `searchApi` URL building, component tests |
| 2 Loading state | `PageState`, disabled button, component tests |
| 3 Results table | `ResultsTable`, `format.ts`, component and format tests |
| 4 Empty results | `ResultsView` rules 3 and 4, component tests |
| 5 Provider problems | `ResultsView` rules 1, 2 and 5, component tests |
| 6 Errors | `searchApi` mapping, error texts, live regions, component and API tests |
| 7 Stale responses | `AbortController` in `SearchPage`, component tests |
| 8 Integration with the stack | Relative URL, existing proxy, `App` wiring, compose build, smoke test |
| 9 Minimal scope and dependencies | No new dependency, typed API module, no routing or state library |
| 10 Testing | Test tables above, build, on-demand smoke test |
| 11 Documentation | `SOLUTION.md` frontend section, README demo steps, `AI_WORKFLOW.md`, assumptions register, roadmap check |

## Documentation and Decisions

- **No ADR.** No material technology decision is taken. The page uses the existing React, Vite and Vitest setup, and hand-written parsing instead of a schema library is a small local choice, recorded in the assumptions register.
- **`SOLUTION.md` section 4.5** replaces `Pending: spec 005...` with a short description: the page, its states, the relative call to `/api/itineraries`, the provider warning and the fact that the nginx proxy keeps everything on one origin.
- **Assumptions and trade-offs to add:**
  - Offers are shown per provider without deduplication, so the same itinerary can appear up to three times until specs 007 and 008.
  - Times are shown in UTC because the API returns UTC instants and the OTA has no airport time zone data.
  - Client validation covers empty fields only. Format and date rules are enforced by the backend and its messages are shown.
  - The response shape is checked by a hand-written guard that reads only the fields the page uses.
  - The smoke test is run on demand with `playwright-cli` and is not part of `npm test`.
- **README demo steps (M1):** `docker compose up --build`, open `http://localhost:3000`, search the confirmed Known_Route, expect rows from `ALPHA`, `BETA` and `GAMMA`.
- **`docs/AI_WORKFLOW.md`** gets an entry written when the spec is done.
- **Stale reference:** `SOLUTION.md` still refers to this work as "spec 005" in places, a leftover from before the volume spec was inserted. The documentation task corrects the references it touches, and checks that `ROADMAP.md` still matches.
