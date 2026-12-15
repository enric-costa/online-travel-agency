# Implementation Plan: 017_dynamic_fuel_surcharge_blocklist

## Overview

Add the ports `AirportDirectory` and `BlockedCountries`, the rule `FuelSurchargePolicy` and `Money.plus` to `com.ota.domain`. Extend `PricedItinerary` with a `surcharge` component and wire the policy into `SearchFlights`. In infrastructure, add the classpath airport adapter, the properties blocklist adapter, the two settings, the `V2` migration and the store mapping. Then document the decision.

Languages: Java 25, Maven and JUnit 5. Property tests follow the project convention: seeded `@ParameterizedTest`s with at least 100 seeds and no new dependency. Store tests use Testcontainers with `postgres:17-alpine`, like the existing store tests. The frontend does not change.

Commit messages use the prefix `017`. Commit only when the user asks.

## Tasks

- [x] 1. Airport reference data and the ports
  - [x] 1.1 Define the ports in `com.ota.domain`
    - `AirportDirectory` with `Optional<String> countryOf(String iataCode)` and `BlockedCountries` with `boolean contains(String countryCode)`, each with a short Javadoc in domain terms
    - No framework, file or JSON types
    - _Requirements: 1.1, 1.7, 2.1, 8.1, 8.2_
  - [x] 1.2 Add `reference/airports.csv` to `backend/src/main/resources`
    - Header `iata,country` and the 12 airports: `MAD,ES`, `BCN,ES`, `LHR,GB`, `CDG,FR`, `AMS,NL`, `FRA,DE`, `FCO,IT`, `LIS,PT`, `DUB,IE`, `ZRH,CH`, `VIE,AT`, `CPH,DK`
    - Check the 12 codes against `AIRPORT_CODES` in the mock `CatalogueGenerator` so that no mock airport is missing
    - _Requirements: 1.3_
  - [x] 1.3 Implement `ClasspathAirportDirectory` in `com.ota.infrastructure.reference`
    - Implements `AirportDirectory`. Takes the resource path, reads the file once, validates it and keeps an immutable map
    - Validate each row: exactly two fields, a three-letter IATA code, a country in `Locale.getISOCountries()`, no duplicate code. Normalise by trimming and upper-casing
    - Fail with an `IllegalStateException` that names the file, the line number and the value. `countryOf` also normalises its argument
    - _Requirements: 1.1, 1.2, 1.4, 1.5, 1.6, 1.7, 8.4_
  - [x] 1.4 Write property test: the reference file is accepted or rejected as a whole
    - **Property 6: The reference file is accepted or rejected as a whole**
    - Generate files from a seeded generator with valid and invalid rows, using temporary files or in-memory resources
    - **Validates: Requirements 1.2, 1.5, 1.6**
  - [x] 1.5 Write example tests for `ClasspathAirportDirectory`
    - The shipped file: `LIS` gives `PT`, `FCO` gives `IT`, all 12 codes are present, and an unknown code gives an empty result
    - A lower-case code with whitespace, a malformed row, a duplicate code, an invalid country, a blank IATA code and a missing file
    - _Requirements: 1.1, 1.3, 1.4, 1.5, 1.6, 9.4_

- [x] 2. Fuel surcharge rule
  - [x] 2.1 Add `Money plus(Money other)` to `Money`
    - Adds two amounts of the same currency and rejects different currencies with `IllegalArgumentException`
    - _Requirements: 3.9, 4.7_
  - [x] 2.2 Implement `FuelSurchargePolicy` in `com.ota.domain`
    - `FuelSurchargePolicy(AirportDirectory, BlockedCountries, BigDecimal amount)`; reject nulls, a negative amount and an amount with more than two decimals with `IllegalArgumentException`
    - `Money surchargeFor(ProviderOffer)` reads the origin of the first segment, returns the amount when its country is blocked and 0.00 otherwise, in the currency of the offer price
    - Unknown airport: return 0.00 and write one `WARN` per code through `System.Logger`, using a concurrent set of reported codes
    - _Requirements: 3.1, 3.2, 3.3, 3.4, 3.5, 3.6, 3.7, 3.8, 3.9, 8.1, 8.3_
  - [x] 2.3 Write property test: the surcharge is charged if and only if the origin country is blocked
    - **Property 1: The surcharge is charged if and only if the origin country is blocked**
    - Use a seeded generator of offers, directories and blocklists, with blocked countries on connections and destinations
    - **Validates: Requirements 3.1, 3.2, 3.3, 3.4, 3.6, 3.7**
  - [x] 2.4 Write property test: the surcharge depends only on the origin
    - **Property 2: The surcharge depends only on the origin**
    - **Validates: Requirements 3.7, 5.3**
  - [x] 2.5 Write example tests for `FuelSurchargePolicy` and `Money.plus`
    - Blocked origin, blocked connection only, blocked destination only, blocked origin and destination (one fee), unknown origin with a single captured warning for repeated offers, empty blocklist, a zero amount and lower-case directory data
    - `Money.plus` with the same currency, and a rejected different currency
    - _Requirements: 3.1, 3.2, 3.3, 3.4, 3.5, 3.6, 2.9, 9.1_

- [x] 3. Surcharge in the priced itinerary
  - [x] 3.1 Extend `PricedItinerary` with `surcharge`
    - `record PricedItinerary(String itineraryId, ProviderOffer offer, Money basePrice, BigDecimal markupPercent, Money surcharge, Money finalPrice)` and `static of(ProviderOffer, Markup, Money surcharge)` computing `markup.applyTo(base).plus(surcharge)`
    - Reject a null surcharge, a surcharge in another currency than the base price, and a `finalPrice` different from the formula
    - Update every constructor call in main and test code in one compiling change, including `OfferRowMapper` (with a temporary `Money` zero until task 5) and the test fixtures and generators
    - _Requirements: 4.1, 4.2, 4.6, 4.7, 4.8_
  - [x] 3.2 Write property test: the final price follows the surcharge formula
    - **Property 3: The final price follows the surcharge formula**
    - **Validates: Requirements 4.1, 4.2, 4.8, 4.9**
  - [x] 3.3 Write example tests for `PricedItinerary`
    - 100.00 at 5% with 45.00 gives 150.00, 224.67 at 5% with 0.00 gives 235.90, 224.67 at 5% with 45.00 gives 280.90
    - Rejection of a null surcharge, a different currency and an inconsistent final price
    - _Requirements: 4.3, 4.4, 4.5, 4.6, 4.7, 4.8_

- [x] 4. Checkpoint: domain rules
  - Run the domain tests with `mvn test` in `backend`, confirm they pass, and ask the user if questions arise
  - _Requirements: 8.3_

- [x] 5. Persist the surcharge
  - [x] 5.1 Add `db/migration/V2__offer_surcharge.sql`
    - `alter table offer add column surcharge numeric(12, 2) not null default 0 check (surcharge >= 0);` with a comment that explains the column and that old rows have no surcharge
    - Do not edit `V1__result_store.sql`
    - _Requirements: 6.3, 6.4, 6.5_
  - [x] 5.2 Update `PostgresResultStore` and `OfferRowMapper`
    - The `offer` insert writes `surcharge`; `SELECT_COLUMNS` and `fromRow` read it and build the `PricedItinerary` with it
    - Check every other SQL that lists `offer` columns, including the page, filter and carrier queries, and leave `final_price` as the sort and filter column
    - _Requirements: 6.1, 6.2, 6.6_
  - [x] 5.3 Update `ResultStoreMigrationTest` for the new column
    - Check the column exists with the right type, default and check constraint, and that a row inserted without it gets 0.00
    - _Requirements: 6.4, 6.5, 9.6_
  - [x] 5.4 Write property test: the store round trip keeps the price components
    - **Property 5: The store round trip keeps the price components**
    - Against Testcontainers Postgres, in the style of `OfferCarrierPricePropertyTest`
    - **Validates: Requirements 6.1, 6.2, 6.6**

- [x] 6. Wire the rule into the search, the configuration and the API
  - [x] 6.1 Add the settings and the adapters
    - `PricingProperties` gains the nested `FuelSurcharge(List<String> blockedCountries, @DefaultValue("45.00") BigDecimal amount)`
    - `PropertiesBlockedCountries` in `com.ota.infrastructure.reference`: normalise (trim, upper-case), deduplicate, validate against `Locale.getISOCountries()`
    - `SearchConfiguration`: static validators `blockedCountries(List<String>)` and `surchargeAmount(BigDecimal)` that throw `IllegalStateException` naming `pricing.fuel-surcharge.blocked-countries` or `pricing.fuel-surcharge.amount` and the rejected value. Beans for the directory, the blocklist and the policy
    - `application.yml`: `pricing.fuel-surcharge.blocked-countries: ${PRICING_FUEL_SURCHARGE_BLOCKED_COUNTRIES:}` and `pricing.fuel-surcharge.amount: ${PRICING_FUEL_SURCHARGE_AMOUNT:45.00}`
    - `docker-compose.yml`: pass `PRICING_FUEL_SURCHARGE_BLOCKED_COUNTRIES` through to the backend with an empty default
    - _Requirements: 2.2, 2.3, 2.4, 2.5, 2.6, 2.7, 2.8, 2.10, 2.11, 8.4_
  - [x] 6.2 Pass the policy to `SearchFlights`
    - Add the `FuelSurchargePolicy` constructor argument and reject null. After `CheapestOffers.select`, price each offer with `PricedItinerary.of(offer, markup, policy.surchargeFor(offer))`
    - Update the existing `SearchFlights*` tests, `SearchWiringTest` and the live tests for the new constructor. With an empty blocklist their prices must be unchanged
    - _Requirements: 4.1, 5.1, 5.2, 5.5_
  - [x] 6.3 Write configuration tests for the two settings
    - The defaults (empty list and 45.00), valid values, lower-case and padded codes, duplicates, a zero amount, and startup failure for `ZZZ`, `P`, `-1`, `45.001` and `abc`, each naming the setting and the value
    - _Requirements: 2.3, 2.4, 2.5, 2.6, 2.7, 2.8, 2.9, 9.5_
  - [x] 6.4 Write property test: the use case prices every kept itinerary with its origin's surcharge
    - **Property 4: The use case prices every kept itinerary with its origin's surcharge**
    - **Validates: Requirements 5.1, 5.2, 5.3, 5.4**
  - [x] 6.5 Write example tests for the use case and the API
    - Use case with Fake_Providers and a Fake_Directory: blocked origin, blocked connection only, one itinerary from two providers priced once, outcomes unchanged
    - API: the same itinerary with an empty and a blocked list differs by exactly 45.00 with the same `itineraryId`, and the JSON has no `surcharge` field. A `maxPrice` equal to the price with the surcharge includes the itinerary, and one cent less excludes it
    - _Requirements: 5.3, 5.5, 5.6, 7.1, 7.2, 7.3, 7.4, 9.7_

- [x] 7. Checkpoint: full backend suite
  - Run `mvn test` in `backend`, including `ArchitectureTest` and the Testcontainers store tests (Docker must be running). Confirm they pass and ask the user if questions arise
  - _Requirements: 7.5, 8.2, 9.8_

- [x] 8. Documentation
  - [x] 8.1 Write `docs/adr/0016-fuel-surcharge-and-country-blocklist.md` from the template and add it to the ADR index
    - Record the rule (flat, once per itinerary, origin only, after the markup) and its reasons
    - Record the airport country source and the alternatives: country fields in the provider payloads, an external reference service
    - Record the blocklist source and the alternatives: a database table, an admin endpoint, a polled external feed, a hot-reloaded file
    - Record the trade-offs: a change needs a restart, stored sets keep old prices until their TTL, an unknown airport is not surcharged, and the single-currency assumption. List the triggers to revisit each
    - _Requirements: 10.1, 10.2, 10.3, 10.4_
  - [x] 8.2 Update `SOLUTION.md`
    - Pricing rules: the surcharge, the final price formula, the two settings and the reference file, with the demo steps (`PRICING_FUEL_SURCHARGE_BLOCKED_COUNTRIES=PT` and the `LIS` to `FCO` route)
    - The `offer` table description (new `surcharge` column) and the staleness trade-off
    - Update the Markup row of the assumptions table to refer to the surcharge
    - _Requirements: 10.5_
  - [x] 8.3 Update `ROADMAP.md` and `README.md`
    - Add spec 017 to the iteration index and the detailed specifications, and a change log row that records that the spec 007 non-goal "no dynamic markup rules" is superseded for the surcharge
    - Add the settings to the README configuration notes if it lists them
    - _Requirements: 10.6_
  - [x] 8.4 Add the 017 entry to `docs/AI_WORKFLOW.md`
    - Prompts, agents and steering used, the questions asked and the answers that shaped the rule, AI mistakes and corrections, and verification
    - _Requirements: 10.7_

- [x] 9. Final checkpoint: full verification
  - Run `mvn test` in `backend`, then `docker compose up --build` with `PRICING_FUEL_SURCHARGE_BLOCKED_COUNTRIES=PT`
  - Confirm the backend is healthy, that a search `LIS` to `FCO` on 2026-01-01 returns a price exactly 45.00 higher than the same search without the setting, and that a search `FCO` to `LIS` does not change. Remember that stored sets expire after their TTL, so wait for the TTL or restart with a fresh database between the two runs
  - Ask the user if questions arise
  - _Requirements: 7.4, 10.5_

## Notes

- Task 3.1 changes every caller of the `PricedItinerary` constructor at once. Keep the build compiling at the end of the task.
- Stored sets built before the change have no surcharge column data. `V2` gives them 0.00, and they expire by TTL.
- If Docker is not running, the Testcontainers tests cannot run. Report this instead of skipping the checkpoint.
- The budget carrier markup is spec 018. Do not change `Markup` or the markup percent in this spec.

## Task Dependency Graph

```json
{
  "waves": [
    { "id": 0, "tasks": ["1.1", "1.2", "2.1"] },
    { "id": 1, "tasks": ["1.3", "2.2", "3.1"] },
    { "id": 2, "tasks": ["1.4", "1.5", "2.3", "2.4", "2.5", "3.2", "3.3"] },
    { "id": 3, "tasks": ["4"] },
    { "id": 4, "tasks": ["5.1", "6.1"] },
    { "id": 5, "tasks": ["5.2", "6.2"] },
    { "id": 6, "tasks": ["5.3", "5.4", "6.3", "6.4", "6.5"] },
    { "id": 7, "tasks": ["7"] },
    { "id": 8, "tasks": ["8.1", "8.2", "8.3", "8.4"] },
    { "id": 9, "tasks": ["9"] }
  ]
}
```
