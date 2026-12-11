# Implementation Plan: 001_mock_provider_service

## Overview

Build the `mock/` module bottom-up: skeleton and architecture test, the domain (catalogue, generator, search), the three Format Writers, the HTTP and configuration layer, then containerisation and documentation. Work directly on `main`. Commits, if requested, use the prefix `001`. Property tests are JUnit `@ParameterizedTest` methods over at least 100 seeded cases, each tagged `Feature: 001_mock_provider_service, Property N: <title>`.

## Tasks

- [x] 1. Create the `mock/` module skeleton
  - [x] 1.1 Create `mock/pom.xml` (Spring Boot 4.2.0 parent, Java 25, web and test starters, ArchUnit in test scope, pinned versions, no dependency on `backend/`), `MockApplication`, and `application.yml` binding `MOCK_PROVIDER_ID`, `MOCK_FORMAT`, `MOCK_SEED` and the server port
    - _Requirements: 1.1, 1.2, 1.3, 9.5_
  - [x] 1.2 Create the `com.ota.mock.domain` and `com.ota.mock.infrastructure` packages and write `ArchitectureTest` forbidding domain dependencies on infrastructure, Spring, Jackson (`tools.jackson..`, `com.fasterxml..`) and `javax.xml..` / `jakarta.xml..`, plus the package-exists assertion
    - _Requirements: 9.1, 9.2, 9.3, 9.4, 3.9_

- [x] 2. Implement the domain model and the catalogue generator
  - [x] 2.1 Create the domain types: `ProviderId`, `Money`, `Segment`, `ProviderOffer`, `SearchCriteria` (upper-cases codes), `ScheduledSegment`, `Defect`, `CatalogueItinerary` and `FlightCatalogue`
    - _Requirements: 4.4, 4.5, 2.6_
  - [x] 2.2 Implement `CatalogueGenerator.generate(long seed)` with `SplittableRandom`: airports, carriers, direct flights, valid connections, provider assignment with a forced prefix covering every kind, provider price factors, and the three invalid itinerary defects
    - _Requirements: 3.1, 3.2, 3.3, 3.4, 3.5, 3.6, 3.7, 3.8, 3.10_
  - [x] 2.3 Write property test for catalogue determinism
    - **Property 1: Catalogue generation is deterministic**
    - **Validates: Requirements 3.2, 3.10**
  - [x] 2.4 Write property test for catalogue size bounds
    - **Property 2: Catalogue size bounds**
    - **Validates: Requirements 3.1**
  - [x] 2.5 Write property test for catalogue coverage invariants
    - **Property 3: Catalogue coverage invariants**
    - **Validates: Requirements 3.3, 3.4, 3.5, 3.6, 3.7, 3.8**

- [x] 3. Implement the search rule
  - [x] 3.1 Implement `FlightSearch.search(provider, criteria)`: filter by provider membership, first origin, last destination and date, resolve the daily schedule to UTC `Segment`s, and sort by first departure then offer id (`<PROVIDER>-<itineraryId>`)
    - _Requirements: 2.2, 2.5, 4.1, 4.3_
  - [x] 3.2 Write property test comparing search with a brute-force reference filter
    - **Property 4: Search equals the reference filter**
    - **Validates: Requirements 2.2, 4.1**
  - [x] 3.3 Write property test for case-insensitive airport codes
    - **Property 5: Airport codes are case-insensitive**
    - **Validates: Requirements 2.6**
  - [x] 3.4 Write property test for shared itinerary consistency across providers
    - **Property 6: Shared itineraries differ only by price across providers**
    - **Validates: Requirements 4.2**
  - [x] 3.5 Write property test for repeatable search
    - **Property 7: Search is repeatable**
    - **Validates: Requirements 4.3**

- [x] 4. Checkpoint: domain tests pass
  - Run `mvn test` in `mock/`. Ensure all tests pass. Ask the user if questions arise.

- [x] 5. Implement the Format Writers
  - [x] 5.1 Create the `FlightFormatWriter` interface and `JsonFlightWriter` (array of itinerary objects, ISO-8601 instants, price as number, `[]` when empty)
    - _Requirements: 5.1, 5.2, 5.3, 5.4, 4.4, 4.5_
  - [x] 5.2 Write property test for the JSON round trip, with hostile airline names and empty lists
    - **Property 8: JSON writer round trip**
    - **Validates: Requirements 4.4, 4.5, 5.1, 5.3**
  - [x] 5.3 Create `XmlFlightWriter` using StAX with the nested `FlightSearchResponse/Results/Result/Journey/Slice/Flight` structure, compact date-time and minor-unit prices
    - _Requirements: 6.1, 6.2, 6.3, 6.4, 6.5, 6.6, 4.4, 4.5_
  - [x] 5.4 Write property test for the XML round trip, with `<`, `>`, `&`, quotes and non-ASCII airline names
    - **Property 9: XML writer round trip**
    - **Validates: Requirements 4.4, 4.5, 6.1, 6.4, 6.5**
  - [x] 5.5 Write property test for XML nesting depth
    - **Property 10: XML segments are deeply nested**
    - **Validates: Requirements 6.3**
  - [x] 5.6 Create `CsvFlightWriter` with a header line, one record per itinerary, `|` and `:` segment encoding with percent-encoded reserved characters, epoch-second times, two-decimal price strings and RFC 4180 quoting
    - _Requirements: 7.1, 7.2, 7.3, 7.4, 7.5, 7.6, 4.4, 4.5_
  - [x] 5.7 Write property test for the CSV round trip, with commas, quotes, line breaks, `|`, `:` and `%` in airline names
    - **Property 11: CSV writer round trip**
    - **Validates: Requirements 4.4, 4.5, 7.1, 7.4, 7.5**
  - [x] 5.8 Write property test for CSV one record per itinerary
    - **Property 12: CSV has one line per itinerary**
    - **Validates: Requirements 7.3**
  - [x] 5.9 Write example tests for the three Empty Payloads and for the differing field names, date-time and price notations across Alpha, Beta and Gamma
    - _Requirements: 5.3, 5.4, 6.4, 6.6, 7.4, 7.6_

- [x] 6. Implement configuration and the HTTP layer
  - [x] 6.1 Create `MockProperties` and `MockConfiguration` (composition root): validate settings with the startup messages naming `MOCK_PROVIDER_ID` and `MOCK_FORMAT`, default the seed to `42`, generate the catalogue once, and build `FlightSearch` and the selected writer
    - _Requirements: 1.1, 1.2, 1.3, 1.4, 1.5, 1.6_
  - [x] 6.2 Write example tests for configuration: missing provider id, missing format, invalid format (message lists accepted values), default seed, and each accepted format
    - _Requirements: 1.2, 1.4, 1.5, 1.6_
  - [x] 6.3 Create `SearchController` (`GET /itineraries`, parameter validation, 400 `text/plain` naming the invalid parameter, 200 with the writer's content type) and `HealthController` (`GET /health`)
    - _Requirements: 2.1, 2.3, 2.4, 2.5, 8.5, 9.3_
  - [x] 6.4 Write `@SpringBootTest` + MockMvc integration tests for each Output Format: status, content type and content of a known route, an unknown route returning the Empty Payload with 200, invalid and missing parameters returning 400, and `/health` returning 200
    - _Requirements: 2.2, 2.3, 2.4, 2.5, 5.2, 6.2, 7.2, 8.5, 10.3, 10.4, 10.5_

- [x] 7. Checkpoint: the module passes locally
  - Run `mvn test` in `mock/`. Ensure all tests pass. Ask the user if questions arise.

- [x] 8. Containerise and add to the compose stack
  - [x] 8.1 Create `mock/Dockerfile` (multi-stage, Maven on Temurin 25 to build, Temurin 25 JRE with `curl` and a non-root user to run, port 8080) and `mock/.dockerignore`
    - _Requirements: 8.1_
  - [x] 8.2 Add `mock-alpha` (8081), `mock-beta` (8082) and `mock-gamma` (8083) to `docker-compose.yml` with the same build context, distinct `MOCK_PROVIDER_ID` and `MOCK_FORMAT`, shared `MOCK_SEED=42`, a `/health` Healthcheck each, and no latency or failure variables
    - _Requirements: 8.2, 8.3, 8.4, 8.6, 8.8_
  - [x] 8.3 Run `docker compose up --build`, confirm all five containers are healthy, and `curl` `/itineraries` on ports 8081, 8082 and 8083 for a known route (status, content type, payload) and an unknown route (Empty Payload). Run the same request twice and compare the bytes
    - _Requirements: 8.7, 10.6, 2.5, 4.3_

- [x] 9. Write the documentation
  - [x] 9.1 Write ADR `docs/adr/0002-mock-provider-runtime.md` comparing Spring Boot, a Node runtime and plain JDK `HttpServer`, add it to `docs/adr/README.md`
    - _Requirements: 11.3_
  - [x] 9.2 Fill `SOLUTION.md` section 4.1 (mock providers): the three formats with example responses, the endpoint, the environment variables and defaults, and a note that latency and failure variables arrive in spec 009
    - _Requirements: 11.1, 11.2_
  - [x] 9.3 Update `README.md` with the `curl` commands and ports for the three mocks
    - _Requirements: 11.5_
  - [x] 9.4 Write the `docs/AI_WORKFLOW.md` entry for spec 001 with prompts used, agents and steering involved, corrections and verification
    - _Requirements: 11.4_

- [x] 10. Final checkpoint
  - Re-run `mvn test` in `mock/` and `backend/`, and the compose smoke check. Report what was checked. Ask the user if questions arise.

### Amendment: optional filters and a dated catalogue

Tasks 11 to 16 replace the daily schedule with a dated Catalogue Window (200 to 999 flights per day) and make every Search Filter optional. The 100k to 1M flights per day volume stays in spec 019.

- [x] 11. Replace the daily schedule with a dated catalogue
  - [x] 11.1 Add `CatalogueWindow(startDate, days)` with `contains` and `dates`. Change `CatalogueItinerary` to hold dated `Segment`s and expose `departureDate()`. Add the window to `FlightCatalogue`, replace `flightCount()` with `flightCountOn(date)`, and remove `ScheduledSegment`
    - _Requirements: 3.11, 4.4_
  - [x] 11.2 Rework `CatalogueGenerator.generate(seed, window)`: shared airports and carriers from the catalogue stream, then one stream per Catalogue Day derived from the seed and the epoch day, 200 to 999 flights per day, connections that may cross midnight, day-prefixed itinerary ids, and the forced coverage prefix and three defects in every day
    - _Requirements: 3.1, 3.2, 3.3, 3.4, 3.5, 3.6, 3.7, 3.8, 3.10, 3.11, 3.12_
  - [x] 11.3 Update the property tests for determinism, size bounds and coverage to the new signature, using windows of 1 to 3 days, with per-day size bounds and per-day coverage
    - **Property 1: Catalogue generation is deterministic**
    - **Property 2: Catalogue size bounds**
    - **Property 3: Catalogue coverage invariants**
    - **Validates: Requirements 3.1, 3.2, 3.3, 3.4, 3.5, 3.6, 3.7, 3.8, 3.10**
  - [x] 11.4 Write property test for a dated catalogue that is not a repeated schedule
    - **Property 13: The catalogue is dated, not a repeated schedule**
    - **Validates: Requirements 3.11, 3.12**
  - [x] 11.5 Write property test for day independence from the rest of the window
    - **Property 14: A day does not depend on the rest of the window**
    - **Validates: Requirements 3.2, 3.12**

- [x] 12. Make every Search Filter optional
  - [x] 12.1 Change `SearchCriteria` to `Optional` origin, destination and date with `SearchCriteria.any()`. Change `FlightSearch` to index itineraries by departure date, apply only the present filters, and return an empty list for a date outside the window
    - _Requirements: 2.2, 2.6, 2.7, 2.8, 2.9, 4.1_
  - [x] 12.2 Update the reference-filter property test to draw each filter as present or absent, and dates inside and outside the window
    - **Property 4: Search equals the reference filter**
    - **Validates: Requirements 2.2, 2.7, 2.8, 2.9, 4.1**
  - [x] 12.3 Update the property tests for case-insensitive codes, shared itineraries and repeatable search to the new criteria and window
    - **Property 5: Airport codes are case-insensitive**
    - **Property 6: Shared itineraries differ only by price across providers**
    - **Property 7: Search is repeatable**
    - **Validates: Requirements 2.6, 4.2, 4.3**

- [x] 13. Update configuration and the HTTP layer
  - [x] 13.1 Add `startDate` and `days` to `MockProperties` and `application.yml` (`MOCK_START_DATE`, `MOCK_DAYS`). In `MockConfiguration`, default them to `2026-01-01` and `7`, fail startup with messages naming the variable for an invalid date or days outside 1 to 31, and build the `CatalogueWindow`
    - _Requirements: 1.7, 1.8, 1.9_
  - [x] 13.2 Write example tests for the start-date and days defaults, an invalid start date, days of 0, 32 and a non-integer, and the boundary values 1 and 31
    - _Requirements: 1.7, 1.8, 1.9_
  - [x] 13.3 Change `SearchController` so all three parameters are optional, treat absent or blank values as no constraint, and keep 400 `text/plain` only for malformed present values
    - _Requirements: 2.1, 2.4, 2.7_
  - [x] 13.4 Update the MockMvc integration tests for each Output Format: replace the missing-parameter 400 cases with 200 cases. Add tests that each single filter alone works, that blank values act as omitted, that no filters returns every offered itinerary, and that a date outside the window returns the Empty Payload. Keep the malformed-value 400 cases
    - _Requirements: 2.3, 2.4, 2.5, 2.7, 2.8, 2.9, 10.3, 10.4, 10.5, 10.7_

- [x] 14. Checkpoint: the amended module passes locally
  - Run `mvn test` in `mock/`. Ensure all tests pass. Ask the user if questions arise.

- [x] 15. Update the compose stack and the documentation
  - [x] 15.1 Add the shared `MOCK_START_DATE=2026-01-01` and `MOCK_DAYS=7` to `mock-alpha`, `mock-beta` and `mock-gamma` in `docker-compose.yml`
    - _Requirements: 8.3, 8.4, 8.8_
  - [x] 15.2 Run `docker compose up --build`, confirm all five containers are healthy, and `curl` each mock for a known route and date inside the window, a date outside the window (Empty Payload), a single-filter request and a request with no filters. Run the same request twice and compare the bytes
    - _Requirements: 8.7, 10.6, 2.5, 2.8, 2.9, 4.3_
  - [x] 15.3 Update `SOLUTION.md` section 4.1 and `README.md`: optional filters, the Catalogue Window and its variables and defaults, 200 to 999 flights per day, and `curl` examples with a route and date verified inside the default window. Replace the README route and date that were never run
    - _Requirements: 11.1, 11.2, 11.5, 11.6_
  - [x] 15.4 Add an amendment note to the spec 001 entry in `docs/AI_WORKFLOW.md`: the change request, why the daily schedule was replaced, what changed, and how it was verified
    - _Requirements: 11.4_

- [x] 16. Final checkpoint for the amendment
  - Re-run `mvn test` in `mock/` and `backend/`, and the compose smoke check. Report what was checked. Ask the user if questions arise.

## Notes

- Property tests do not use jqwik, because Spring Boot 4 ships JUnit 6. Each failing case must print its seed.
- Verify the Jackson major version that Spring Boot 4.2.0 provides before writing `JsonFlightWriter` and the ArchUnit package names.
- The roadmap wording "flights" for this spec is kept. The endpoint is `GET /itineraries`.

## Task Dependency Graph

```json
{
  "waves": [
    { "id": 0, "tasks": ["1.1"] },
    { "id": 1, "tasks": ["1.2", "2.1"] },
    { "id": 2, "tasks": ["2.2"] },
    { "id": 3, "tasks": ["2.3", "2.4", "2.5", "3.1", "5.1", "5.3", "5.6"] },
    { "id": 4, "tasks": ["3.2", "3.3", "3.4", "3.5", "5.2", "5.4", "5.5", "5.7", "5.8", "5.9"] },
    { "id": 5, "tasks": ["4"] },
    { "id": 6, "tasks": ["6.1"] },
    { "id": 7, "tasks": ["6.2", "6.3"] },
    { "id": 8, "tasks": ["6.4"] },
    { "id": 9, "tasks": ["7"] },
    { "id": 10, "tasks": ["8.1"] },
    { "id": 11, "tasks": ["8.2"] },
    { "id": 12, "tasks": ["8.3", "9.1", "9.2", "9.3"] },
    { "id": 13, "tasks": ["9.4"] },
    { "id": 14, "tasks": ["10"] },
    { "id": 15, "tasks": ["11.1"] },
    { "id": 16, "tasks": ["11.2"] },
    { "id": 17, "tasks": ["12.1"] },
    { "id": 18, "tasks": ["13.1"] },
    { "id": 19, "tasks": ["11.3", "11.4", "11.5", "12.2", "12.3", "13.2", "13.3"] },
    { "id": 20, "tasks": ["13.4"] },
    { "id": 21, "tasks": ["14"] },
    { "id": 22, "tasks": ["15.1"] },
    { "id": 23, "tasks": ["15.2"] },
    { "id": 24, "tasks": ["15.3"] },
    { "id": 25, "tasks": ["15.4"] },
    { "id": 26, "tasks": ["16"] }
  ]
}
```
