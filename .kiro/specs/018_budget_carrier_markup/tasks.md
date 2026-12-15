# Implementation Plan: 018_budget_carrier_markup

## Overview

Add `CarrierType`, the `CarrierDirectory` port and `MarkupPolicy` to `com.ota.domain`, and replace the single `Markup` of `SearchFlights` with the policy. In infrastructure, add the classpath carrier adapter (sharing a small CSV helper with the airport adapter of spec 017) and the `pricing.budget-markup-percent` setting. `PricedItinerary`, the store, the API and the frontend do not change. Then document the decision.

This spec depends on 017: it builds on `PricedItinerary.of(offer, markup, surcharge)` and on the pricing step of `SearchFlights` that 017 changed. Do not start it before 017 is done.

Languages: Java 25, Maven and JUnit 5. Property tests follow the project convention: seeded `@ParameterizedTest`s with at least 100 seeds and no new dependency. Store tests use Testcontainers with `postgres:17-alpine`, like the existing store tests.

Commit messages use the prefix `018`. Commit only when the user asks.

## Tasks

- [x] 1. Carrier reference data and the port
  - [x] 1.1 Define `CarrierType` and `CarrierDirectory` in `com.ota.domain`
    - `enum CarrierType { BUDGET, FULL_SERVICE }` and `interface CarrierDirectory { Optional<CarrierType> typeOf(String carrierCode); }`, each with a short Javadoc in domain terms
    - No framework, file or JSON types
    - _Requirements: 1.1, 1.7, 8.1, 8.2_
  - [x] 1.2 Add `reference/carriers.csv` to `backend/src/main/resources`
    - Header `code,name,type` and the 8 carriers: `IB,Iberia,FULL_SERVICE`, `VY,Vueling,BUDGET`, `BA,British Airways,FULL_SERVICE`, `LH,Lufthansa,FULL_SERVICE`, `AF,Air France,FULL_SERVICE`, `KL,KLM,FULL_SERVICE`, `FR,Ryanair,BUDGET`, `U2,easyJet,BUDGET`
    - Check the codes against `CARRIERS` in the mock `CatalogueGenerator` so that no mock carrier is missing
    - _Requirements: 1.3_
  - [x] 1.3 Extract the shared CSV reading and implement `ClasspathCarrierDirectory`
    - Extract a package-private `ReferenceCsv` in `com.ota.infrastructure.reference` from `ClasspathAirportDirectory` (spec 017): read the classpath resource, check the header, split rows and report file and line. Change `ClasspathAirportDirectory` to use it, and keep its tests green without changing them
    - `ClasspathCarrierDirectory` implements `CarrierDirectory`. Validate each row: exactly three fields, a code of two or three letters or digits, a non-blank name, a type of `BUDGET` or `FULL_SERVICE`, no duplicate code. Normalise the code by trimming and upper-casing, and `typeOf` normalises its argument
    - Fail with an `IllegalStateException` that names the file, the line number and the value
    - _Requirements: 1.2, 1.4, 1.5, 1.6, 1.7, 8.4_
  - [x] 1.4 Write property test: the carrier file is accepted or rejected as a whole
    - **Property 6: The carrier file is accepted or rejected as a whole**
    - Generate files from a seeded generator with valid and invalid rows, using temporary files or in-memory resources
    - **Validates: Requirements 1.2, 1.5, 1.6**
  - [x] 1.5 Write example tests for `ClasspathCarrierDirectory`
    - The shipped file: `FR`, `U2` and `VY` are budget, `IB`, `BA`, `LH`, `AF` and `KL` are full service, and an unknown code gives an empty result
    - A lower-case code with whitespace, a malformed row, a duplicate code, an invalid type, a blank name, a bad code and a missing file
    - _Requirements: 1.1, 1.3, 1.4, 1.5, 1.6, 9.4_

- [x] 2. Markup policy
  - [x] 2.1 Implement `MarkupPolicy` in `com.ota.domain`
    - `MarkupPolicy(Markup standard, Markup budget, CarrierDirectory carriers)`; reject nulls with `IllegalArgumentException`
    - `Markup markupFor(ProviderOffer)` returns the budget markup when any segment's carrier code is `BUDGET`, otherwise the standard markup. Unknown carriers count as not budget and write one `WARN` per code through `System.Logger`, using a concurrent set of reported codes
    - _Requirements: 3.1, 3.2, 3.3, 3.4, 3.5, 3.6, 3.7, 3.8, 8.1, 8.3_
  - [x] 2.2 Write property test: the budget markup is chosen if and only if a segment is budget
    - **Property 1: The budget markup is chosen if and only if a segment is budget**
    - Use a seeded generator of offers and directories, with unknown carriers and shuffled segment order
    - **Validates: Requirements 3.1, 3.2, 3.3, 3.4, 3.5, 3.8**
  - [x] 2.3 Write property test: the markup depends only on the carrier codes
    - **Property 2: The markup depends only on the carrier codes**
    - **Validates: Requirements 3.6, 5.3**
  - [x] 2.4 Write example tests for `MarkupPolicy`
    - No budget segment, one budget segment among three, all segments budget, an unknown carrier with a single captured warning for repeated offers, lower-case directory data, and equal standard and budget markups
    - _Requirements: 3.1, 3.2, 3.3, 3.4, 3.5, 9.1_
  - [x] 2.5 Write property test: the final price follows the markup and surcharge formula
    - **Property 3: The final price follows the markup and surcharge formula**
    - Price generated offers through `MarkupPolicy` and `PricedItinerary.of` with generated surcharges, and compare with an independent `BigDecimal` computation
    - **Validates: Requirements 4.1, 4.7, 4.8**
  - [x] 2.6 Write example tests for the pricing table
    - `IB` 100.00 gives 105.00, `FR` 100.00 gives 112.00, `IB` then `FR` gives 112.00, `FR` with a 45.00 surcharge gives 157.00, `VY` 224.67 gives 251.63
    - Check that `markupPercent` is 12 for the budget cases and 5 otherwise
    - _Requirements: 4.2, 4.3, 4.4, 4.5, 4.6, 4.7_

- [x] 3. Checkpoint: domain rules
  - Run the domain tests with `mvn test` in `backend`, confirm they pass, and ask the user if questions arise
  - _Requirements: 8.3_

- [x] 4. Wire the policy into the search and the configuration
  - [x] 4.1 Add the setting and the beans, and pass the policy to `SearchFlights`
    - `PricingProperties` gains `@DefaultValue("12") BigDecimal budgetMarkupPercent`
    - `SearchConfiguration`: change `markup(BigDecimal)` into `markup(String setting, BigDecimal percent)` and use it for `pricing.markup-percent` and `pricing.budget-markup-percent`. Add beans for the carrier directory and the `MarkupPolicy`. Update the callers and tests of the old method
    - `SearchFlights`: replace the `Markup` constructor argument with a `MarkupPolicy` (reject null) and price each kept offer with `PricedItinerary.of(offer, markupPolicy.markupFor(offer), surchargePolicy.surchargeFor(offer))`
    - `application.yml`: `pricing.budget-markup-percent: ${PRICING_BUDGET_MARKUP_PERCENT:12}`
    - `docker-compose.yml`: pass `PRICING_BUDGET_MARKUP_PERCENT` through to the backend with the default 12
    - Update the existing `SearchFlights*` tests, `SearchWiringTest` and the live tests for the new constructor. Tests that use only full-service carriers must keep their prices
    - _Requirements: 2.1, 2.2, 2.3, 2.4, 2.5, 2.6, 2.7, 4.1, 5.1, 5.2, 5.5, 8.4_
  - [x] 4.2 Write configuration tests for the two markup settings
    - The defaults (5 and 12), a configured 15, an unchanged startup failure for `pricing.markup-percent`, and startup failure for `-1`, `100.01` and `abc` on `pricing.budget-markup-percent`, each naming the setting and the value
    - _Requirements: 2.1, 2.2, 2.3, 2.4, 2.5, 9.5_
  - [x] 4.3 Check which carrier the compose demo catalogue uses
    - Read the mock generator and the compose settings (`MOCK_MIN_ITINERARIES_PER_DAY` and `MOCK_MAX_ITINERARIES_PER_DAY` of 1, `LIS` to `FCO` on 2026-01-01) to find the carrier of the single itinerary
    - Record the result in the notes of this task. If it is not a budget carrier, plan the live check and the README demo as described in the design (a larger catalogue, or a stub provider for the automated test)
    - _Requirements: 9.6_
    - Notes (checked): the task text is outdated. `docker-compose.yml` now sets `MOCK_START_DATE` 2026-12-14, `MOCK_DAYS` 3 (window 12-14..12-16), `MOCK_SEED` 42 and a catalogue of 100000 to 1000000 itineraries per day per provider, not 1. `CatalogueGenerator` uses all airports and 4 to 8 carriers chosen by the seed. With seed 42 the running ALPHA mock (localhost:8081) returns 6293 itineraries for LIS->FCO on 2026-12-14, and all 8 carriers appear (about 600 direct each of `FR`, `U2` and `VY`, which are budget, plus connections such as `IB`+`VY` and `KL`+`FR`). So budget carriers are present and no catalogue change or stub is needed for the live check or the README demo. Demo: search LIS->FCO on 2026-12-14 (or 12-15, 12-16), pick an `FR`, `U2` or `VY` itinerary (12%) and an `IB`, `AF`, `LH`, `BA` or `KL` one (5%). Compare `price` with the provider base price of the same itinerary id in the mock response (mind the surcharge for a blocked origin country, `ES` by default, and that the cheapest provider price wins when several providers offer it). The automated test (4.5) still uses Fake_Providers and a Fake_Directory.
  - [x] 4.4 Write property test: the use case prices every kept itinerary with the markup of its carriers
    - **Property 4: The use case prices every kept itinerary with the markup of its carriers**
    - **Validates: Requirements 5.1, 5.2, 5.3, 5.4**
  - [x] 4.5 Write example tests for the use case and the API
    - Use case with Fake_Providers and a Fake_Directory: budget-only itinerary, mixed itinerary, full-service itinerary, budget with a blocked origin (157.00), one itinerary from two providers priced once, and outcomes unchanged
    - API: an `FR` itinerary at 100.00 returns `price` 112.00 and the JSON has no markup or surcharge field. A `maxPrice` of 112.00 includes it, and 111.99 excludes it
    - _Requirements: 5.3, 5.5, 5.6, 7.1, 7.2, 7.3, 7.4, 9.6, 9.8_

- [x] 5. Store check
  - [x] 5.1 Write property test: the store keeps the applied markup of each offer
    - **Property 5: The store keeps the applied markup of each offer**
    - Against Testcontainers Postgres, in the style of `OfferCarrierPricePropertyTest`. Save sets with mixed 5 and 12 percents and read them back through the page and filter queries
    - Confirm that no migration is added. If the property fails on `markup_percent` scale or range, fix the mapper and not the schema
    - **Validates: Requirements 6.1, 6.2, 6.3, 6.4**

- [x] 6. Checkpoint: full backend suite
  - Run `mvn test` in `backend`, including `ArchitectureTest` and the Testcontainers store tests (Docker must be running). Confirm they pass and ask the user if questions arise
  - _Requirements: 7.5, 8.2, 9.9_

- [x] 7. Documentation
  - [x] 7.1 Write `docs/adr/0017-budget-carrier-markup.md` from the template and add it to the ADR index
    - Record the rule (any budget segment gives the budget markup, which replaces the standard one) and its reasons
    - Record the alternatives for mixed itineraries: all segments budget, a markup weighted by segment, the markup of the first segment
    - Record the carrier type source and the alternatives: a field in the provider payloads, a rule based on the carrier name, an external reference service
    - Record the trade-offs: a change needs a restart, stored sets keep old prices until their TTL, an unknown carrier is not budget, and the shared CSV helper. List the triggers to revisit each
    - _Requirements: 10.1, 10.2, 10.3, 10.4_
  - [x] 7.2 Update `SOLUTION.md`
    - Pricing rules: the budget markup, the two settings and the carrier file, the final price formula with the surcharge, and the demo steps found in task 4.3
    - Update the Markup row of the assumptions table (today "One global 5%") and the staleness trade-off
    - _Requirements: 10.5_
  - [x] 7.3 Update `ROADMAP.md` and `README.md`
    - Add spec 018 to the iteration index and the detailed specifications, and a change log row
    - Add the new setting to the README configuration notes if it lists the pricing settings
    - _Requirements: 10.6_
  - [x] 7.4 Add the 018 entry to `docs/AI_WORKFLOW.md`
    - Prompts, agents and steering used, the questions asked and the answers that shaped the rule, AI mistakes and corrections, and verification
    - _Requirements: 10.7_

- [x] 8. Final checkpoint: full verification
  - Run `mvn test` in `backend`, then `docker compose up --build`
  - Confirm the backend is healthy and that a search on a route with a budget carrier returns the price with 12% (112.00 for a base price of 100.00) and one on a full-service itinerary returns 5%. Use the setup from task 4.3. Remember that stored sets expire after their TTL, so wait for the TTL or restart with a fresh database between runs
  - Ask the user if questions arise
  - _Requirements: 4.3, 7.4, 10.5_

## Notes

- `PricedItinerary`, the result store, `OfferDto` and the frontend are not changed by this spec. If a task seems to need a change there, stop and ask.
- Stored sets built before the change keep their prices until their TTL expires.
- If Docker is not running, the Testcontainers tests cannot run. Report this instead of skipping the checkpoint.
- The fuel surcharge is spec 017. Do not change its rule here.

## Task Dependency Graph

```json
{
  "waves": [
    { "id": 0, "tasks": ["1.1", "1.2"] },
    { "id": 1, "tasks": ["1.3", "2.1"] },
    { "id": 2, "tasks": ["1.4", "1.5", "2.2", "2.3", "2.4", "2.5", "2.6"] },
    { "id": 3, "tasks": ["3"] },
    { "id": 4, "tasks": ["4.1", "4.3"] },
    { "id": 5, "tasks": ["4.2", "4.4", "4.5", "5.1"] },
    { "id": 6, "tasks": ["6"] },
    { "id": 7, "tasks": ["7.1", "7.2", "7.3", "7.4"] },
    { "id": 8, "tasks": ["8"] }
  ]
}
```
