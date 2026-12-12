# Implementation Plan: 008_itinerary_validation

## Overview

Add `RuleName`, `ValidationRule`, `ValidationRules`, `LayoverPolicy` and `ItineraryValidator` to `com.ota.domain`, then validate each offer in `SearchFlights` before the cheapest-offer selection from spec 007. Add the `validation.min-layover` and `validation.max-layover` settings. Extend the mock with three new defect kinds, so that every rule has an invalid itinerary to catch. Finish with the documentation.

Languages: Java 25 and Maven with JUnit 5 and AssertJ, for both the backend and the mock. Property tests follow the project convention: seeded `@ParameterizedTest`s with at least 100 seeds and no new dependency. The API, the frontend and `docker-compose.yml` do not change.

## Tasks

- [x] 1. Validation model and rules in the domain
  - [x] 1.1 Create `RuleName`, `ValidationRule` and `LayoverPolicy` in `com.ota.domain`
    - `RuleName` declares `ARRIVAL_NOT_AFTER_DEPARTURE`, `SAME_ORIGIN_AND_DESTINATION`, `BROKEN_ROUTE`, `OVERLAPPING_SEGMENTS`, `LAYOVER_TOO_SHORT`, `LAYOVER_TOO_LONG`, in that order
    - `ValidationRule` has `RuleName name()` and `boolean isViolatedBy(ProviderOffer offer)`
    - `LayoverPolicy(Duration min, Duration max)` rejects null, a negative `min`, a zero or negative `max` and `max < min` with `IllegalArgumentException`, and has `defaults()` with 30 minutes and 12 hours
    - _Requirements: 3.6, 4.1, 4.2, 4.5, 4.6, 4.7, 9.1, 9.2_
  - [x] 1.2 Create `ValidationRules` with one factory method per rule
    - `arrivalNotAfterDeparture()`, `sameOriginAndDestination()`, `brokenRoute()`, `overlappingSegments()`, `layoverTooShort(Duration min)`, `layoverTooLong(Duration max)` and `standard(LayoverPolicy)`
    - Segment rules check every segment, connection rules check every consecutive pair, and a one-segment offer has no pair
    - The layover of a pair is `Duration.between(first.arrival(), second.departure())`. Overlap is below zero, too short is from zero to below `min`, too long is above `max`, and values equal to `min` or `max` are valid
    - _Requirements: 1.1, 1.2, 1.4, 1.6, 2.1, 2.3, 2.5, 2.6, 2.7, 2.8, 2.9, 2.10, 4.8, 9.1_
  - [x] 1.3 Create `ItineraryValidator`
    - `ItineraryValidator(List<ValidationRule>)`, `standard(LayoverPolicy)`, `List<RuleName> violations(ProviderOffer)` and `boolean isValid(ProviderOffer)`
    - Run every rule, return each violated name once in `RuleName` order, never change the offer, and reject a null or empty list, a null element and a duplicate `RuleName`
    - _Requirements: 3.1, 3.2, 3.3, 3.4, 3.7, 9.1, 9.3_

- [x] 2. Domain validation tests
  - [x] 2.1 Create a test-scope generator for validation offers
    - Seeded. Builds a valid offer of 1 to 4 segments for a drawn `LayoverPolicy` (including a `min` of zero), with legs of 1 to 10 hours, chained airports and layovers from `min` to `max` inclusive
    - Offers a "break one condition" step that changes one random segment or pair to violate one chosen rule, and returns the expected `RuleName`
    - Offers a mode that breaks several conditions at once
    - _Requirements: 10.3_
  - [x] 2.2 Write property test: valid offers have no violations
    - **Property 1: Valid offers have no violations**
    - **Validates: Requirements 1.3, 1.5, 2.2, 2.4, 2.10, 3.2**
  - [x] 2.3 Write property test: breaking one condition reports the matching rule
    - **Property 2: Breaking one condition reports the matching rule**
    - **Validates: Requirements 1.1, 1.4, 1.6, 2.1, 2.3, 2.5, 2.7, 2.9**
  - [x] 2.4 Write property test: the report equals a reference model
    - **Property 3: The report equals a reference model**
    - Write the reference model in the test, independent of `ValidationRules`
    - **Validates: Requirements 3.1, 3.2, 3.7**
  - [x] 2.5 Write property test: the verdict depends only on segments and thresholds
    - **Property 4: The verdict depends only on segments and thresholds**
    - **Validates: Requirements 3.3, 3.5**
  - [x] 2.6 Write unit and boundary tests for the rules, the policy and the validator
    - One violating and one non-violating case per rule, with its `RuleName`
    - Layover of `min - 1 minute`, `min`, `max`, `max + 1 minute`, a zero layover, a segment whose arrival equals its departure, and a `min` of zero
    - `LayoverPolicy` rejections and defaults, validator constructor rejections, and an offer that breaks two rules
    - _Requirements: 1.2, 2.6, 2.8, 3.6, 4.8, 10.1, 10.2_

- [x] 3. Validation in the search use case
  - [x] 3.1 Add `ItineraryValidator` to `SearchFlights`
    - New constructor argument, rejected when null. After the provider loop, split the offers into valid and rejected, pass only the valid ones to `CheapestOffers.select`, then price them as before
    - Count rejected offers, and rejected offers per `RuleName`, and write one debug log with offers received, rejected, rejected per rule and duplicates dropped. Prices and the markup are not logged
    - Update every caller of the constructor in tests, and make `SearchConfiguration` pass `ItineraryValidator.standard(LayoverPolicy.defaults())` so the build compiles. Task 3.2 replaces that default with the settings
    - _Requirements: 5.1, 5.2, 5.3, 5.4, 5.5, 5.6, 5.8, 6.1, 6.2, 6.3, 6.4_
  - [x] 3.2 Add the validation settings
    - Create `ValidationProperties` (`validation.min-layover` default `PT30M`, `validation.max-layover` default `PT12H`) and add it to `@EnableConfigurationProperties`
    - In `SearchConfiguration`, build the `LayoverPolicy` and wrap its failure in an `IllegalStateException` that names the setting and the rejected value, or both settings for an inverted pair
    - Add the two settings with env vars `VALIDATION_MIN_LAYOVER` and `VALIDATION_MAX_LAYOVER` to `application.yml`. Do not change `docker-compose.yml`
    - _Requirements: 4.1, 4.2, 4.3, 4.4, 4.5, 4.6, 4.7, 4.9, 4.10_
  - [x] 3.3 Write property test: search keeps exactly the valid offers
    - **Property 5: Search keeps exactly the valid offers**
    - Use `FakeFlightProvider`s with overlapping keys and invalid offers that are the cheapest
    - **Validates: Requirements 5.1, 5.2, 5.3, 5.5**
  - [x] 3.4 Write property test: repeated search is deterministic
    - **Property 6: Repeated search is deterministic**
    - **Validates: Requirements 5.7**
  - [x] 3.5 Write integration and log tests for `SearchFlights`
    - A search with valid, rejected and mixed offers, the same key valid from one provider and invalid from another, and a search where every offer is rejected (empty itineraries, one outcome per provider, all `SUCCESS`)
    - Capture the debug log and check the counts, an offer that breaks two rules (counted once as rejected and once per rule), a count of zero, and no price in the message
    - _Requirements: 5.3, 5.4, 5.6, 6.1, 6.2, 6.3, 6.4, 10.5_

- [x] 4. Configuration tests
  - [x] 4.1 Write context tests for the validation settings
    - Defaults of 30 minutes and 12 hours, valid configured values, and startup failure for a negative `min`, a zero `max`, a negative `max`, a non-duration value and an inverted pair, with the setting name and value in the message
    - Follow the `SearchWiringTest` pattern
    - _Requirements: 4.1, 4.2, 4.3, 4.4, 4.5, 4.6, 4.7, 10.7_

- [x] 5. API check
  - [x] 5.1 Write an API wiring test for rejected offers
    - With fake providers, check that rejected offers are absent, that the response keeps its fields, error format and provider statuses, that no rule name or count appears, and that an all-rejected search returns an empty list with the provider statuses
    - Follow the `ItinerariesWiringTest` pattern
    - _Requirements: 7.1, 7.2, 7.3, 7.4, 10.6_

- [x] 6. Checkpoint: backend verification
  - Run `mvn test` in `backend`, and check the existing architecture test passes for the new classes
  - Ask the user if questions arise
  - _Requirements: 9.4_

- [x] 7. Mock catalogue with a defect for every rule
  - [x] 7.1 Extend `Defect` and `CatalogueGenerator`
    - Append `LONG_LAYOVER`, `ARRIVAL_BEFORE_DEPARTURE` and `SAME_ORIGIN_AND_DESTINATION` to `Defect`, after the existing values
    - Add them to `DEFECTS` and build each second segment as in the design: long layover 13 to 24 hours after the first arrival, a negative duration of 10 to 59 minutes after a 60 to 180 minute layover, and a second segment that lands at the hub
    - Confirm that a second segment on the next day keeps the itinerary on its catalogue day, and that all three writers serialise the new shapes
    - Keep days below 10 itineraries free of invalid itineraries, keep valid layovers from 45 minutes to 6 hours, and keep the generation deterministic and linear
    - _Requirements: 8.1, 8.2, 8.3, 8.4, 8.6, 8.7, 8.8, 8.9_
  - [x] 7.2 Update the existing mock tests and coverage rules
    - Adapt `CatalogueCoverageRules`, `CatalogueDailyCountPropertyTest` and any test that assumes three invalid itineraries, so each of the six kinds is covered from 10 itineraries a day
    - Check that the existing determinism and size properties still pass
    - _Requirements: 8.1, 8.2, 8.3, 8.4, 8.8, 10.8_
  - [x] 7.3 Create a test-side rule checker in the mock tests
    - Restate the six rules and the default 30 minute and 12 hour thresholds from the requirements, without importing the backend
    - Return the violated rule names of a `CatalogueItinerary`
    - _Requirements: 8.5, 10.9_
  - [x] 7.4 Write property test: the mock covers each defect kind from ten itineraries a day
    - **Property 7: The mock covers each defect kind from ten itineraries a day**
    - **Validates: Requirements 8.3, 8.4**
  - [x] 7.5 Write property test: mock itineraries match their defect kind
    - **Property 8: Mock itineraries match their defect kind**
    - **Validates: Requirements 8.5, 8.6, 8.7, 8.9**

- [x] 8. Documentation
  - [x] 8.1 Write the validation ADR in `docs/adr/`
    - Next free number, with the template and the index entry. Record each rule, the 30 minute and 12 hour defaults and their reason, and why validation runs before the cheapest selection
    - List the alternatives: validating after the selection, rejecting a whole provider payload, and airline-specific connection times
    - _Requirements: 11.1, 11.2, 11.3_
  - [x] 8.2 Update `SOLUTION.md`
    - Add the validation rules, the two settings and the log line, and the new mock defect kinds with the manual demo (set `MOCK_MIN_ITINERARIES_PER_DAY` and `MOCK_MAX_ITINERARIES_PER_DAY` to 10 or more)
    - Replace the statements that say invalid itineraries are returned until spec 008 (A-09 and the mock section) and update A-11
    - Add the assumptions A-L1 to A-L9 and the trade-offs of this spec to the Assumptions and trade-offs section
    - _Requirements: 11.4, 11.5, 11.6_
  - [x] 8.3 Add the entry for this spec to `docs/AI_WORKFLOW.md`
    - Prompts used, agents and steering involved, what the AI got wrong and how it was corrected, and how the output was verified
    - _Requirements: 11.7_

- [x] 9. Final checkpoint: full verification
  - Run `mvn test` in `backend` and in `mock`, then `docker compose up --build`
  - Confirm the stack is healthy and a search on the known route still returns its itinerary. Then start the mocks with 10 or more itineraries a day and confirm that searches return no itinerary that breaks a rule
  - Ask the user if questions arise
  - _Requirements: 7.1, 7.2, 8.8, 9.4_

## Notes

- Commit messages use the prefix `008` (see `.kiro/steering/git.md`). Commit only when the user asks.
- Task 3.1 changes every caller of the `SearchFlights` constructor at once. It includes the minimal `SearchConfiguration` change that keeps the build compiling, and task 3.2 replaces it with the settings.
- The mock tasks (7.x) do not depend on the backend tasks, and the two sides share only the rule definitions in the requirements.
- Mock days of 10 or more itineraries change from spec 007, because six invalid itineraries are reserved instead of three. The compose stack uses one itinerary a day and is not affected.
- Airline-specific connection times, persistence of rejected offers (spec 012) and exposing rejections through the API are out of scope.

## Task Dependency Graph

```json
{
  "waves": [
    { "id": 0, "tasks": ["1.1", "7.1", "7.3"] },
    { "id": 1, "tasks": ["1.2", "2.1", "7.2"] },
    { "id": 2, "tasks": ["1.3", "7.4", "7.5"] },
    { "id": 3, "tasks": ["2.2", "2.3", "2.4", "2.5", "2.6", "3.1"] },
    { "id": 4, "tasks": ["3.2", "3.3", "3.4", "3.5"] },
    { "id": 5, "tasks": ["4.1", "5.1"] },
    { "id": 6, "tasks": ["6"] },
    { "id": 7, "tasks": ["8.1", "8.2", "8.3"] },
    { "id": 8, "tasks": ["9"] }
  ]
}
```
