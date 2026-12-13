# Implementation Plan: Cached search results

## Overview

Write the ADR first, then add the domain types and the decorator, then the Postgres adapter with its migration, the wiring and Compose, and finally the documentation. Backend is Java 25 with Spring Boot 4.2.0 and Maven. Each step leaves the build green. With the store disabled the behaviour equals spec 011.

## Tasks

- [x] 1. Record the decision
  - [x] 1.1 Write the result store ADR
    - Add `docs/adr/0009-result-store.md` from the template and register it in `docs/adr/README.md`. Cover what is stored, the access patterns, the five options, why Postgres over Redis with the Query Engine, when Redis would be better, the unmeasured RAM estimate, the containment by the port, and that the stored set is the cache. No spike.
    - _Requirements: 1.1, 1.2, 1.3, 1.4, 1.5, 1.6, 1.7, 1.8_
  - [x] 1.2 Write the carrier modelling ADR
    - Add `docs/adr/0010-offer-carrier-modelling.md`: `offer_carrier` child table against an array column with GIN, with the reasons (index order for keyset filtering in spec 014).
    - _Requirements: 12.4_

- [x] 2. Add the domain model and the cache decorator
  - [x] 2.1 Add the search port and the key
    - Add `FlightSearcher`, make `SearchFlights` implement it, make `ItinerariesController` depend on `FlightSearcher`, and add `SearchKey`.
    - _Requirements: 2.1, 2.4, 8.3_
  - [x] 2.2 Write the property test for the search key
    - **Property 1: Search key equivalence**
    - **Validates: Requirements 2.1, 2.2, 2.3**
  - [x] 2.3 Add `ResultTtl`, `ResultSet`, `ReadySetRef` and `OfferOrder`
    - `ResultSet.isPartial` follows the outcome classification. `OfferOrder` orders by final price then itinerary id.
    - _Requirements: 4.1, 5.1, 6.2, 6.3_
  - [x] 2.4 Write the property tests for expiry, classification and bounded order
    - **Property 2: Expiry follows completeness**
    - **Validates: Requirements 4.1**
    - **Property 4: Classification of outcomes**
    - **Validates: Requirements 5.1, 5.4**
    - **Property 5: Bounded order**
    - **Validates: Requirements 6.1, 6.2, 6.3**
  - [x] 2.5 Add the `ResultStore` port and `CachedFlightSearch`
    - Implement the flow of the design: hit, miss, no save on total failure, fallback to the live search on a store read or save error, bound applied to both paths.
    - _Requirements: 3.1, 3.3, 3.4, 5.4, 6.1, 8.1, 8.3, 9.4, 9.5_
  - [x] 2.6 Write the decorator tests with a fake store and a controllable clock
    - Examples: a hit calls no provider, a miss calls the live search once, an expired set is a miss followed by a new save, a total failure is not saved, a failing read and a failing save still answer. Adapt `ItinerariesWiringTest` to the `FlightSearcher` field type.
    - _Requirements: 3.1, 3.3, 3.4, 4.3, 5.4, 9.4, 9.5, 11.4_

- [x] 3. Checkpoint: domain
  - Run the backend tests. Ensure all tests pass and ask the user if questions arise.

- [x] 4. Add the Postgres adapter
  - [x] 4.1 Add dependencies and the migration
    - Add the dependencies of the design to `pom.xml` and `V1__result_store.sql` (tables, primary keys, foreign keys with cascade, the keyset, lookup and expiry indexes, `COLLATE "C"` on the offer id).
    - _Requirements: 7.1, 7.2, 7.3, 7.4, 7.6, 7.8_
  - [x] 4.2 Write the migration and schema test
    - Start a Testcontainers Postgres, apply the migration to an empty database and assert the tables, the primary keys and the indexes through the catalog.
    - _Requirements: 7.1, 7.2, 7.3, 7.4, 7.6, 11.1, 11.2_
  - [x] 4.3 Implement `PostgresResultStore`
    - `findReady`, `firstPage`, `save` (building, chunked insert, ready, cleanup on failure) and `deleteExpired`. Store segments as `jsonb` and carriers in `offer_carrier`.
    - _Requirements: 3.4, 3.5, 4.2, 4.4, 5.2, 7.5, 7.7, 7.8_
  - [x] 4.4 Write the adapter tests against Postgres
    - **Property 3: Readability follows the clock**
    - **Validates: Requirements 3.5, 4.2**
    - **Property 6: Store round trip**
    - **Validates: Requirements 3.2, 5.2, 5.3, 7.5**
    - Add examples: a `building` set is not found, the newest ready set wins, `deleteExpired` removes sets and their rows, a failed save leaves no ready set.
    - _Requirements: 3.2, 3.5, 4.2, 4.4, 5.2, 5.3, 7.5, 7.7, 7.8, 11.1, 11.6_

- [x] 5. Checkpoint: adapter
  - Run the backend tests with Docker available. Ensure all tests pass and ask the user if questions arise.

- [x] 6. Wire the store, the cleanup and Compose
  - [x] 6.1 Add the properties and the configuration
    - Add `ResultStoreProperties`, `ResultStoreConfiguration` (conditional on `result-store.enabled`, setting validation with messages that name the setting, Hikari, Flyway, `Clock`, `ResultTtl`, `@Primary CachedFlightSearch`), `ExpiredResultSetCleanup` and the `application.yml` defaults. Add `src/test/resources/application.properties` with `result-store.enabled=false`.
    - _Requirements: 4.4, 4.5, 4.6, 4.7, 6.4, 6.5, 8.4, 9.1, 9.2, 9.3, 10.4_
  - [x] 6.2 Write the wiring and settings tests
    - **Property 7: Invalid settings fail with their name**
    - **Validates: Requirements 4.7, 6.5**
    - Add context tests: enabled wires `CachedFlightSearch` into the controller, disabled wires `SearchFlights` and has no `DataSource`, defaults are 5 minutes, 30 seconds and 25.
    - _Requirements: 4.5, 4.6, 4.7, 6.4, 6.5, 8.4, 9.1, 9.2, 9.3_
  - [x] 6.3 Add the ArchUnit rules
    - The domain must not depend on `org.postgresql..`, `org.flywaydb..`, `com.zaxxer..` or `org.springframework.jdbc..`.
    - _Requirements: 8.1, 8.2_
  - [x] 6.4 Add Postgres to `docker-compose.yml`
    - Add the `postgres` service with volume and healthcheck, make `backend` wait for it, and set the database environment variables.
    - _Requirements: 10.1, 10.2, 10.3, 10.4_
  - [x] 6.5 Write the end-to-end tests with the mocks
    - With real Postgres and the mock fleet, assert that a repeated search within the TTL makes no provider call, a search after expiry calls the providers again, a partial result is stored with the shorter TTL and returns its statuses, and a result above the bound returns only the first offers by price then id. Also read the stored rows of a search whose mocks return duplicates and invalid itineraries, and assert unique itinerary ids, no rejected offer, and `final_price` equal to the markup applied to `base_price`.
    - _Requirements: 3.1, 3.2, 3.6, 4.2, 4.3, 5.1, 5.3, 6.3, 11.5, 11.6, 11.7_

- [x] 7. Checkpoint: full backend
  - Run the backend tests. Ensure all tests pass and ask the user if questions arise.

- [x] 8. Document the change
  - [x] 8.1 Update `SOLUTION.md`
    - Fill sections 6 Persistence and 7 Caching: the decision, the data model with the ER diagram and provenance, the key, TTL, expiry and cleanup. Update the architecture and API sections for the bound.
    - _Requirements: 12.1_
  - [x] 8.2 Record the assumptions and trade-offs
    - Add the staleness of the cached final result and the partial-result TTL trade-off to section 10.
    - _Requirements: 12.2, 12.3_
  - [x] 8.3 Add the AI_WORKFLOW entry
    - Add the `docs/AI_WORKFLOW.md` entry with prompts, agents and steering used, what the AI got wrong and how it was corrected, and how the output was verified.
    - _Requirements: 12.5_

- [x] 9. Final checkpoint
  - Run the backend tests, run `docker compose up --build`, and confirm Postgres is healthy, the migration applied and the backend is healthy. Search twice and confirm the second answer makes no provider call. Ensure all tests pass and ask the user if questions arise.
  - _Requirements: 3.1, 10.3_

## Notes

- Commit messages use the `012` prefix.
- Property tests use the project's seeded generators with at least 100 cases and no new property-testing library.
- Tests that need Postgres use Testcontainers and require Docker.
- Nothing in this plan is optional.

## Task Dependency Graph

```json
{
  "waves": [
    { "id": 0, "tasks": ["1.1", "1.2", "2.1"] },
    { "id": 1, "tasks": ["2.2", "2.3"] },
    { "id": 2, "tasks": ["2.4", "2.5"] },
    { "id": 3, "tasks": ["2.6"] },
    { "id": 4, "tasks": ["3"] },
    { "id": 5, "tasks": ["4.1"] },
    { "id": 6, "tasks": ["4.2", "4.3"] },
    { "id": 7, "tasks": ["4.4"] },
    { "id": 8, "tasks": ["5"] },
    { "id": 9, "tasks": ["6.1", "6.4"] },
    { "id": 10, "tasks": ["6.2", "6.3", "6.5"] },
    { "id": 11, "tasks": ["7"] },
    { "id": 12, "tasks": ["8.1", "8.2", "8.3"] },
    { "id": 13, "tasks": ["9"] }
  ]
}
```
