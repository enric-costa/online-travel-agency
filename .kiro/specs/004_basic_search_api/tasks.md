# Implementation Plan: 004_basic_search_api

## Overview

Expose `SearchFlights` as `GET /api/itineraries?origin=&destination=&date=` through a thin controller in `com.ota.infrastructure.web`, with request validation, separate response DTOs, problem-detail errors, and a consolidated assumptions register in `SOLUTION.md`. Language: Java 25, Maven, Spring Boot, JUnit 5. Property tests follow the project convention of seeded `@ParameterizedTest` with at least 100 seeds (150 here), titled `Feature: 004_basic_search_api, Property N: ...`. The domain package is not changed.

## Tasks

- [x] 1. Add the response DTOs and the mapper
  - [x] 1.1 Create `SearchResponse`, `OfferDto`, `PriceDto`, `SegmentDto` and `ProviderStatusDto` in `com.ota.infrastructure.web`, with `SearchResponse.from(AggregatedResult)`
    - Copy provider and status as enum names, `elapsedMs` as `Duration.toMillis()`, and keep the domain order of offers, segments and providers
    - Copy the price currency unchanged, with no currency logic
    - _Requirements: 2.1, 2.2, 2.3, 2.4, 2.7, 2.8, 2.9, 2.11, 7.1, 7.3_
  - [x] 1.2 Write property test for the mapping
    - **Property 2: The response mirrors the aggregated result**
    - Generate random `AggregatedResult` values with 0 to 10 offers, 1 to 4 segments and mixed provider statuses
    - **Validates: Requirements 2.2, 2.3, 2.4, 2.7, 2.8, 2.9**
  - [x] 1.3 Write property test for JSON rendering of times and prices
    - **Property 3: Times and prices survive JSON rendering**
    - Serialise a generated `SearchResponse` with the Spring-configured JSON mapper; assert the ISO-8601 `Z` string round trip for instants and the two-decimal numeric text and `BigDecimal` round trip for amounts
    - **Validates: Requirements 2.5, 2.6**

- [x] 2. Add request parsing and validation
  - [x] 2.1 Create `ParameterError`, `InvalidSearchRequestException` and `SearchRequestParser` in `com.ota.infrastructure.web`
    - Apply the rules of the design table independently so every invalid parameter is reported
    - Check `date` against `\d{4}-\d{2}-\d{2}` and then `LocalDate.parse`; check `SAME_AS_ORIGIN` only when both airport codes are individually valid
    - Build `FlightSearch` on success and never read unknown parameters
    - _Requirements: 1.4, 5.1, 5.2, 5.3, 5.4, 5.5, 5.6, 5.8, 5.10_
  - [x] 2.2 Write unit tests for the parser
    - Cover missing, blank, two-letter, four-letter and non-letter codes; `2026-02-30`, `2026-13-01`, `+12345-01-01`, `2026-6-1`; equal codes in different case; several invalid parameters at once; lower-case input normalised
    - _Requirements: 1.4, 5.1, 5.2, 5.3, 5.4, 5.5, 5.6, 5.8_

- [x] 3. Add the controller and the error handling
  - [x] 3.1 Create `ItinerariesController` in `com.ota.infrastructure.web`
    - `@GetMapping("/api/itineraries")` with optional `origin`, `destination` and `date` string parameters, calling the parser and then `SearchFlights.search` once
    - Return the `SearchResponse`; inject the existing `SearchFlights` bean, with no new configuration
    - _Requirements: 1.1, 1.2, 1.3, 1.5, 2.1, 3.3, 4.1, 4.2, 7.4_
  - [x] 3.2 Create `ItinerariesExceptionHandler` (`@RestControllerAdvice(assignableTypes = ItinerariesController.class)`)
    - Map `InvalidSearchRequestException` to 400 `INVALID_REQUEST` with an `errors` list, `SearchInterruptedException` to 503 and any other `RuntimeException` to a generic 500
    - Log the 500 case with the query string (control characters stripped) and the cause, and log the 503 case as a warning
    - Never include exception messages, class names or stack traces in a body
    - _Requirements: 2.10, 5.7, 5.9, 6.1, 6.2, 6.3_
  - [x] 3.3 Write property test for request forwarding and normalisation
    - **Property 1: Valid requests are forwarded once and normalised**
    - Generate valid codes in random letter case (distinct after normalisation) and real dates; stub `SearchFlights` and verify one call with the upper-case `FlightSearch` and a 200 response
    - **Validates: Requirements 1.2, 1.3, 1.4**
  - [x] 3.4 Write property test for invalid requests
    - **Property 4: Invalid requests are rejected completely and never reach the use case**
    - Generate mixes of valid and invalid values per parameter, including equal origin and destination; assert 400, the exact set of invalid parameter names, non-empty codes and messages, and zero service calls
    - **Validates: Requirements 5.1, 5.2, 5.3, 5.5, 5.6, 5.7, 5.8**
  - [x] 3.5 Write property test for error safety
    - **Property 5: Error responses never leak internals**
    - Generate exceptions with random messages and causes thrown by the stubbed service, plus invalid requests; assert 500, 503 and 400 as designed and that no body contains the message, class name or a stack trace marker
    - **Validates: Requirements 2.10, 5.9, 6.1, 6.3**
  - [x] 3.6 Write controller example tests with a stubbed `SearchFlights`
    - Cover a full success body with exact field names, a partial failure (`FAILED` and `TIMED_OUT`) with 200, an empty result with the three provider entries, lower-case `origin`, an unknown parameter ignored, POST, PUT and DELETE giving 405, HEAD working, the 500 log entry with query and cause, and the 503 path
    - Assert the raw JSON text for the two-decimal amount and the ISO instant, and that the old `/api/flights/search` path is not served
    - _Requirements: 1.1, 1.3, 1.5, 2.1, 2.5, 2.6, 2.7, 3.3, 4.1, 4.2, 5.10, 6.2, 6.3, 8.1, 8.2, 8.3_
  - [x] 3.7 Add the architecture and wiring tests
    - Add an ArchUnit rule that public methods of classes in `infrastructure.web` do not return domain types, and keep the existing domain rules unchanged
    - Add a Spring context test that the controller bean exists and uses the `SearchFlights` bean
    - _Requirements: 7.1, 7.2, 7.3, 7.4, 7.5, 7.6_

- [x] 4. Checkpoint: unit, property and architecture tests
  - Run `mvn test` in `backend`, confirm the existing tests and `ArchitectureTest` still pass, and ask the user if questions arise
  - _Requirements: 7.2, 7.5, 8.6_

- [x] 5. End-to-end test against the compose stack
  - [x] 5.1 Write an end-to-end test that calls the running backend for a known route
    - Skip with an assumption when the backend or the mocks are not reachable, like `LiveSearchFlightsTest`
    - Assert offers labelled `ALPHA`, `BETA` and `GAMMA`, `SUCCESS` for all three providers, and a 200 empty list for an unknown route
    - _Requirements: 3.1, 3.2, 4.1, 4.2, 8.4, 8.5_

- [x] 6. Documentation and assumptions register
  - [x] 6.1 Write `docs/adr/0005-api-error-format.md` from the ADR template and add it to the ADR index
    - Compare RFC 9457 problem details, a custom error record and a plain error string; record the decision and the conditions to revisit
    - _Requirements: 9.4_
  - [x] 6.2 Add the API section to `SOLUTION.md`
    - Document the endpoint, parameters, response fields, error format, a request and response example taken from a live run, and why provider statuses are included before spec 010
    - Update the 4.3 text that says nothing calls `SearchFlights` yet
    - _Requirements: 9.1, 9.2_
  - [x] 6.3 Review specs 000 to 003 and create the "Assumptions and trade-offs" section in `SOLUTION.md`
    - Read each spec's requirements, design, ADRs and `SOLUTION.md` section, and list the real assumptions and trade-offs with reason, consequence and introducing spec
    - Add the spec 004 entries: Euro_Assumption, provider statuses in the response, equal origin and destination rejected, no pagination or filters, hand-written validation, unversioned path
    - _Requirements: 10.1, 10.2, 10.3, 10.4_
  - [x] 6.4 Update `ROADMAP.md`
    - Replace the `/api/flights/search` example with `/api/itineraries` in spec 004 and wherever else it appears, and add the delivery-convention line that every spec adds its assumptions and trade-offs to `SOLUTION.md`
    - Ask the user which commit prefix to use if the change is committed separately, as the roadmap edit belongs to no spec by itself
    - _Requirements: 10.5_
  - [x] 6.5 Add the spec 004 entry to `docs/AI_WORKFLOW.md`
    - Record prompts, agents and steering used, what the AI got wrong and how it was corrected, and how the output was verified
    - _Requirements: 9.3_

- [x] 7. Final checkpoint: full verification
  - Run `mvn test`, build and start `docker compose up --build`, call `GET /api/itineraries` for a known route and an invalid request, confirm the backend reports healthy, and ask the user if questions arise
  - _Requirements: 3.1, 3.2, 8.5, 8.6_

- [x] 8. Restore the BigDecimal price representation and verify
  - The integer-cents change was cancelled; the tracked files are already restored to the committed BigDecimal state
  - Restore `PriceDto(BigDecimal amount, String currency)` and the web tests (Property 2, Property 3, `ItinerariesControllerTest`) to the two-decimal `amount`, and remove any leftover `amountInCents`, `totalInCents` or `CentsWireFormat` reference
  - Run `mvn test` in `mock` and in `backend` and confirm both pass
  - _Requirements: 2.3, 2.6, 8.3, 8.6_

## Task Dependency Graph

```json
{
  "waves": [
    { "id": 0, "tasks": ["1.1", "2.1"] },
    { "id": 1, "tasks": ["1.2", "1.3", "2.2", "3.1", "3.2"] },
    { "id": 2, "tasks": ["3.3", "3.4", "3.5", "3.6", "3.7"] },
    { "id": 3, "tasks": ["4"] },
    { "id": 4, "tasks": ["5.1"] },
    { "id": 5, "tasks": ["6.1", "6.2", "6.3", "6.4"] },
    { "id": 6, "tasks": ["6.5"] },
    { "id": 7, "tasks": ["7"] },
    { "id": 8, "tasks": ["8"] }
  ]
}
```
