# Implementation Plan: 007_cheapest_itinerary_with_markup

## Overview

Add `ItineraryKey`, `CheapestOffers`, `Markup` and `PricedItinerary` to `com.ota.domain`, then wire selection and pricing into `SearchFlights`, the `pricing.markup-percent` setting and the API offer, which gains `itineraryId` and returns the final `price`. After that, update the frontend type and guard, and the documentation.

Languages: Java 25, Maven and JUnit 5 for the backend; TypeScript, Vitest and React Testing Library for the frontend. Property tests follow the project convention: seeded `@ParameterizedTest`s with at least 100 seeds and no new dependency.

`ItineraryKey` and some identity tests can be adapted from the discarded first attempt in `git stash` entry `stash@{0}`, using `git show 'stash@{0}^3:<path>'`. Do not apply or pop the stash.

## Tasks

- [x] 1. Itinerary identity
  - [x] 1.1 Create `ItineraryKey` in `com.ota.domain`
    - Adapt the stashed version. Use a private nested `SegmentKey(carrierCode, flightNumber, origin, destination, departure)` with trimmed, upper-cased text fields and `static ItineraryKey of(ProviderOffer)`
    - `asText()` joins fields with `|` and segments with `>`, and percent-encodes `%`, `|` and `>` inside each field
    - Reject null or empty input with `IllegalArgumentException`
    - _Requirements: 1.1, 1.7, 1.8, 1.10, 8.1_
  - [x] 1.2 Create a test-scope offer generator for the domain property tests
    - Seeded, with a collision-heavy mode that clones itineraries across providers and within a provider, with random and tied prices, random carrier names and arrivals, and flight numbers that can contain `|`, `>` and `%`
    - Reuse `OfferGenerator` where practical
    - _Requirements: 9.2, 9.3_
  - [x] 1.3 Write property test: the key ignores every non-key field
    - **Property 1: The key ignores every non-key field**
    - **Validates: Requirements 1.1, 1.2, 1.5, 1.9, 1.10**
  - [x] 1.4 Write property test: any Key_Field change changes the key and its text
    - **Property 2: Any Key_Field change changes the key and its text**
    - **Validates: Requirements 1.3, 1.6, 1.10**
  - [x] 1.5 Write property test: segment order is part of the identity
    - **Property 3: Segment order is part of the identity**
    - **Validates: Requirements 1.4**
  - [x] 1.6 Write property test: code case and padding do not affect the key
    - **Property 4: Code case and padding do not affect the key**
    - **Validates: Requirements 1.8**
  - [x] 1.7 Write example tests for the key
    - Write a same-instant test that parses a `Z` form and an offset form of one instant
    - Check the exact `asText()` of a two-segment itinerary (`IB|IB3201|LIS|MAD|2026-01-01T07:00:00Z>IB|IB3202|MAD|FCO|2026-01-01T11:30:00Z`)
    - Check the escaping of a flight number that contains `|`
    - Check null rejection
    - _Requirements: 1.7, 1.10_

- [x] 2. Cheapest offer selection
  - [x] 2.1 Implement `CheapestOffers.select(List<ProviderOffer>)` in `com.ota.domain`
    - Use `LinkedHashMap.merge` keyed by `ItineraryKey`. A challenger replaces the incumbent only when it has a strictly lower amount, or an equal amount and a smaller `ProviderId`
    - Return an unmodifiable list and reject a null list or null elements
    - _Requirements: 2.1, 2.2, 2.3, 2.4, 2.5, 2.6, 2.7, 2.9, 8.1_
  - [x] 2.2 Write property test: selection keeps exactly the cheapest offer per key
    - **Property 5: Selection keeps exactly the cheapest offer per key**
    - **Validates: Requirements 2.1, 2.2, 2.3, 2.4, 2.5, 2.6, 2.7**
  - [x] 2.3 Write property test: selection is deterministic and idempotent
    - **Property 6: Selection is deterministic and idempotent**
    - **Validates: Requirements 2.5, 2.8**
  - [x] 2.4 Write example tests for `CheapestOffers`
    - Cover these cases:
      - Alpha and Beta sell the same single-leg itinerary
      - same flight numbers on different departures
      - a two-leg connection sold by two providers
      - a tie across providers, where ALPHA wins
      - a tie within one provider, where the first seen wins
      - empty input
    - _Requirements: 2.2, 2.3, 2.9_

- [x] 3. Markup and priced itinerary
  - [x] 3.1 Implement `Markup(BigDecimal percent)` in `com.ota.domain`
    - Accept only percents from 0 to 100. `applyTo(Money)` computes `base × (1 + percent / 100)` with HALF_UP to scale 2 in the base currency, using `BigDecimal` only
    - _Requirements: 3.1, 3.2, 3.9, 8.1_
  - [x] 3.2 Implement `PricedItinerary` in `com.ota.domain`
    - `record PricedItinerary(String itineraryId, ProviderOffer offer, Money basePrice, BigDecimal markupPercent, Money finalPrice)` with `static of(ProviderOffer, Markup)`
    - Reject nulls and a `basePrice` different from `offer.price()`
    - _Requirements: 4.1, 4.2, 4.3_
  - [x] 3.3 Write property test: the final price follows the markup formula
    - **Property 7: The final price follows the markup formula**
    - **Validates: Requirements 3.1, 3.2, 3.7**
  - [x] 3.4 Write example tests for `Markup` and `PricedItinerary`
    - Check these results:
      - 100.00 at 5% gives 105.00
      - 224.67 at 5% gives 235.90
      - 100.00 at 10% gives 110.00
      - 100.00 at 0% gives 100.00
    - Check rejection of null, -1 and 100.01
    - Check the `PricedItinerary` fields and its rejections
    - _Requirements: 3.4, 3.5, 3.6, 3.7, 4.1, 4.2, 4.3_

- [x] 4. Checkpoint: domain rules
  - Run the new domain tests with `mvn test` in `backend`, confirm they pass, and ask the user if questions arise
  - _Requirements: 8.3_

- [x] 5. Wire selection and pricing into the search and the API
  - [x] 5.1 Update the backend main code in one compiling change
    - `AggregatedResult`: rename `offers` to `itineraries` (`List<PricedItinerary>`)
    - `SearchFlights`:
      - add a `Markup` constructor argument and reject null
      - after the unchanged provider loop, run `CheapestOffers.select`, then `PricedItinerary.of`
      - write one `DEBUG` log line with the offers received and the duplicates dropped
    - Add `PricingProperties` (`pricing.markup-percent`, default 5)
    - `SearchConfiguration`: validate the setting into a `Markup`, failing with an `IllegalStateException` that names the setting and the value
    - `application.yml`: add `pricing.markup-percent: ${PRICING_MARKUP_PERCENT:5}`
    - `OfferDto`: add `itineraryId` and build it from `PricedItinerary` with `price = finalPrice`
    - `SearchResponse`: map `itineraries()`
    - _Requirements: 3.3, 3.8, 5.1, 5.2, 5.6, 6.1, 6.2, 6.3, 6.4, 6.5, 6.6, 8.4_
  - [x] 5.2 Update the existing backend tests for the new constructor and result shape
    - Update the `SearchFlights*` tests, `AggregationModelTest`, `SearchResponse*PropertyTest`, `ItinerariesControllerTest`, `ItinerariesWiringTest`, `SearchWiringTest`, `LiveSearchFlightsTest` and `LiveItinerariesApiTest`
    - Keep the spec 003 outcome and isolation assertions
    - The live tests now expect one offer per itinerary on the Known_Route
    - _Requirements: 5.2, 6.9_
  - [x] 5.3 Write property test: the use case prices the cheapest offers of the healthy providers
    - **Property 8: The use case prices the cheapest offers of the healthy providers**
    - **Validates: Requirements 4.3, 5.1, 5.3, 5.5**
  - [x] 5.4 Write example tests for the use case
    - Cover these cases:
      - one provider fails or times out: itineraries come from the others and the outcome is kept
      - all providers fail or are empty: no itineraries
      - Alpha at 100 and Beta at 120 for one itinerary: one Alpha result at 105.00
    - Check the captured debug log record and its counts
    - _Requirements: 3.4, 5.3, 5.4, 5.6_
  - [x] 5.5 Write configuration tests for `pricing.markup-percent`
    - Cover the default 5, a configured 10, and startup failure for `-1`, `100.01` and `abc`, each naming the setting and the value
    - _Requirements: 3.3, 3.6, 3.8_
  - [x] 5.6 Write property test: the API maps each priced itinerary to one offer without exposing the margin
    - **Property 9: The API maps each priced itinerary to one offer without exposing the margin**
    - **Validates: Requirements 6.2, 6.3, 6.4, 6.5, 6.6**
  - [x] 5.7 Write Search_API example tests
    - Alpha at 100.00 and Beta at 120.00 return one Alpha offer with `price.amount` 105.00 and an `itineraryId`
    - The JSON offer has no `basePrice` or `markupPercent`
    - No offers returns an empty `offers` list with the provider statuses
    - _Requirements: 6.1, 6.7, 6.8_

- [x] 6. Checkpoint: full backend suite
  - Run `mvn test` in `backend`, including the unchanged `ArchitectureTest`, `SearchRequestParserTest`, `ErrorSafetyPropertyTest` and `ItinerariesInvalidRequestPropertyTest`
  - Confirm they pass and ask the user if questions arise
  - _Requirements: 6.9, 8.2, 8.3_

- [x] 7. Frontend
  - [x] 7.1 Add `itineraryId` to the frontend contract
    - `searchTypes.ts`: add `itineraryId: string` to `Offer`
    - `searchApi.ts`: `isOffer` requires a string `itineraryId`
    - `ResultsTable.tsx`: use `offer.itineraryId` as the row key, and leave the columns unchanged
    - _Requirements: 7.1, 7.2, 7.3_
  - [x] 7.2 Update the frontend tests
    - `searchApi.test.ts`: accepts a body with `itineraryId` and rejects one without it
    - `SearchPage.test.tsx`: fixtures include `itineraryId`, rows show the returned price, and the provider warning and "No results" rules still hold
    - _Requirements: 7.1, 7.2, 7.3, 7.4, 7.5_

- [x] 8. Checkpoint: frontend suite
  - Run `npm test` in `frontend`, confirm it passes, and ask the user if questions arise
  - _Requirements: 9.8_

- [x] 9. Documentation
  - [x] 9.1 Write `docs/adr/0006-itinerary-identity-and-pricing.md` from the template and add it to the ADR index
    - Record the Key_Fields and their alternatives: with arrival, with carrier name, or only origin, destination and date
    - Record the choice between grouping every offer and keeping the cheapest
    - Record the tie-break, HALF_UP rounding, the 0 to 100 range, and why the base price is not exposed
    - Record the single-currency assumption and the trigger to revisit it
    - _Requirements: 10.1, 10.2, 10.3_
  - [x] 9.2 Update `SOLUTION.md`
    - Domain model: identity, cheapest selection and markup rules
    - Configuration table: `pricing.markup-percent`
    - Search API contract: `price` is final, `itineraryId` is added
    - Replace the statements and assumptions saying an itinerary appears once per provider (A-21, A-33 and the "Not yet available" lists)
    - Update the demo description that shows three offers for one itinerary
    - Add the new assumptions and trade-offs
    - _Requirements: 10.4, 10.5_
  - [x] 9.3 Update `README.md` if its demo steps describe one offer per provider
    - _Requirements: 10.5_
  - [x] 9.4 Add the 007 entry to `docs/AI_WORKFLOW.md`
    - Prompts, agents and steering used
    - The discarded first attempt that grouped offers, and why it was dropped
    - The 007 and 008 merge and renumbering
    - AI mistakes and corrections, and verification
    - _Requirements: 10.6_

- [x] 10. Final checkpoint: full verification
  - Run `mvn test` in `backend` and `npm test` in `frontend`, then `docker compose up --build`
  - Confirm the backend is healthy, and that a search on the Known_Route returns one offer per itinerary at the cheapest price plus 5%
  - Ask the user if questions arise
  - _Requirements: 3.3, 5.1, 6.7, 9.5_

## Notes

- Commit messages use the prefix `007` (see `.kiro/steering/git.md`). Commit only when the user asks.
- Itinerary validation (dead legs, invalid connections) stays in spec 008. Persistence of the provenance is spec 012.
- Task 5.1 changes every caller of `AggregatedResult.offers()` and the `SearchFlights` constructor at once. Task 5.2 restores a green build before the new tests are added.

## Task Dependency Graph

```json
{
  "waves": [
    { "id": 0, "tasks": ["1.1", "1.2", "3.1", "7.1"] },
    { "id": 1, "tasks": ["1.3", "1.4", "1.5", "1.6", "1.7", "2.1", "3.2", "3.3", "7.2"] },
    { "id": 2, "tasks": ["2.2", "2.3", "2.4", "3.4"] },
    { "id": 3, "tasks": ["4", "8"] },
    { "id": 4, "tasks": ["5.1"] },
    { "id": 5, "tasks": ["5.2"] },
    { "id": 6, "tasks": ["5.3", "5.4", "5.5", "5.6", "5.7"] },
    { "id": 7, "tasks": ["6"] },
    { "id": 8, "tasks": ["9.1", "9.2", "9.3", "9.4"] },
    { "id": 9, "tasks": ["10"] }
  ]
}
```
