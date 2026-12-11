# Requirements Document

## Introduction

Spec 007 makes every itinerary appear once, at the cheapest provider price plus the OTA markup. Today the search returns one offer per provider, so an itinerary that Alpha, Beta and Gamma all sell is listed three times at three prices. This spec adds a deterministic itinerary identity, keeps only the cheapest offer for each identity, and applies a configurable markup (default 5%).

The assignment asks the core domain to "identify identical itineraries (same airline, flight numbers, connections, and departure times) offered by different providers", "select the cheapest option" and "apply a default 5% OTA operational markup". This spec covers those three rules. Filtering out dead legs and invalid connections is spec 008.

The search API keeps its flat list of offers and its field names. `price` becomes the final price including the markup, and each offer gains an `itineraryId`. The base price and the markup stay in the domain, so the OTA margin is not exposed. The search page keeps its table and shows the final price.

Existing assumptions this spec relies on: all times are UTC instants (A-08), a shared itinerary has identical segment data in every provider (A-09), carrier and airport codes are already trimmed and upper-cased by `FlightSegment`, and all prices are in euros, with no currency conversion or validation.

Out of scope: itinerary validation (spec 008), persistence (spec 012), currency conversion, dynamic or per-route markup, tolerant or fuzzy matching, and cabin, fare class and baggage, which the mock data does not provide.

## Glossary

- **OTA**: Online Travel Agency, the system being built.
- **Aggregation_Service**: The domain use case (`SearchFlights`) that queries all providers concurrently and returns the AggregatedResult.
- **ProviderOffer**: The domain record of one itinerary offered by one provider, with its ProviderId, offer id, ordered FlightSegments and price.
- **FlightSegment**: The domain record of one flight: carrier code, carrier name, flight number, origin, destination, departure and arrival.
- **Key_Fields**: The fields of each FlightSegment that form the Itinerary_Key: carrier code, flight number, origin, destination and departure instant. Carrier name, arrival instant, price, ProviderId and offer id are not Key_Fields.
- **Itinerary_Key**: The deterministic identity of an itinerary, built from the Key_Fields of its FlightSegments in travel order. Two ProviderOffers describe the same itinerary if and only if their Itinerary_Keys are equal.
- **Itinerary_Id**: The stable text form of an Itinerary_Key.
- **Provider_Order**: The configured order of the providers: ALPHA, BETA, GAMMA.
- **Base_Price**: The price of a ProviderOffer as the provider returned it.
- **Markup_Percent**: The configurable OTA markup as a percentage, set by `pricing.markup-percent`, with a default of 5.
- **Final_Price**: The Base_Price increased by Markup_Percent and rounded HALF_UP to two decimals, in the same currency.
- **Cheapest_Offer_Selector**: The domain function that reduces ProviderOffers to one ProviderOffer per Itinerary_Key.
- **Priced_Itinerary**: The domain record of one deduplicated itinerary: its Itinerary_Id, the winning ProviderOffer, the Base_Price, the Markup_Percent and the Final_Price.
- **AggregatedResult**: The value returned by the Aggregation_Service: the Priced_Itineraries and one ProviderOutcome per configured provider.
- **ProviderOutcome**: The result of one provider call for one search: SUCCESS, FAILED or TIMED_OUT.
- **Search_API**: The HTTP endpoint `GET /api/itineraries`.
- **Search_Page**: The React page that searches through the Search_API and shows the results.
- **Itinerary_ADR**: The architecture decision record in `docs/adr/` that records the Itinerary_Key, the cheapest-offer rule, the markup rounding and the alternatives considered.
- **Fake_Provider**: A test implementation of `FlightProvider` with controllable offers.

## Requirements

### Requirement 1: Itinerary identity

**User Story:** As a traveller, I want identical itineraries recognised as the same, so that I do not see one trip repeated for every provider.

#### Acceptance Criteria

1. THE Itinerary_Key SHALL be derived only from the Key_Fields of the FlightSegments of a ProviderOffer, in travel order.
2. WHEN two ProviderOffers have the same number of FlightSegments and equal Key_Fields in each position, THE Cheapest_Offer_Selector SHALL treat them as the same itinerary.
3. WHEN two ProviderOffers differ in any Key_Field of any FlightSegment, THE Cheapest_Offer_Selector SHALL treat them as different itineraries.
4. WHEN two ProviderOffers contain the same FlightSegments in a different order, THE Cheapest_Offer_Selector SHALL treat them as different itineraries.
5. WHEN two ProviderOffers differ only in price, ProviderId, offer id, carrier name or arrival instant, THE Cheapest_Offer_Selector SHALL treat them as the same itinerary.
6. WHEN two ProviderOffers have the same flight numbers but different departure instants, THE Cheapest_Offer_Selector SHALL treat them as different itineraries.
7. THE Itinerary_Key SHALL compare departure instants as points in time, so that the same instant gives the same Itinerary_Key however a provider formatted it.
8. WHEN two ProviderOffers differ only in the letter case or surrounding whitespace of a carrier code, flight number, origin or destination as received from the provider, THE Cheapest_Offer_Selector SHALL treat them as the same itinerary.
9. WHEN the same ProviderOffer is keyed twice, THE Itinerary_Key SHALL be equal both times.
10. THE Itinerary_Id SHALL be identical for equal Itinerary_Keys and different for different Itinerary_Keys.

### Requirement 2: Cheapest offer per itinerary

**User Story:** As a traveller, I want each itinerary shown once at the lowest price any provider offers, so that I always see the best deal.

#### Acceptance Criteria

1. WHEN several ProviderOffers have equal Itinerary_Keys, THE Cheapest_Offer_Selector SHALL keep exactly one of them: the one with the lowest Base_Price.
2. WHEN several ProviderOffers with equal Itinerary_Keys share the lowest Base_Price, THE Cheapest_Offer_Selector SHALL keep the one whose provider comes first in Provider_Order.
3. WHEN several ProviderOffers from the same provider have equal Itinerary_Keys and share the lowest Base_Price, THE Cheapest_Offer_Selector SHALL keep the one that appeared first in the input.
4. WHEN a ProviderOffer has an Itinerary_Key that no other ProviderOffer has, THE Cheapest_Offer_Selector SHALL keep it.
5. THE Cheapest_Offer_Selector SHALL return exactly one ProviderOffer for each distinct Itinerary_Key in the input and SHALL NOT return any other ProviderOffer.
6. THE Cheapest_Offer_Selector SHALL return each kept ProviderOffer unchanged.
7. THE Cheapest_Offer_Selector SHALL order its result by the first appearance of each Itinerary_Key in the input.
8. WHEN the same input is reduced twice, THE Cheapest_Offer_Selector SHALL return equal results in the same order.
9. WHEN the input contains no ProviderOffers, THE Cheapest_Offer_Selector SHALL return no ProviderOffers.

### Requirement 3: OTA markup

**User Story:** As the OTA, I want a configurable markup applied to every price, so that each booking covers our operational cost.

#### Acceptance Criteria

1. THE Aggregation_Service SHALL compute the Final_Price of each kept ProviderOffer as its Base_Price multiplied by (1 + Markup_Percent / 100), rounded HALF_UP to two decimals.
2. THE Final_Price SHALL use the currency of the Base_Price.
3. WHERE `pricing.markup-percent` is not set, THE Aggregation_Service SHALL apply a Markup_Percent of 5.
4. WHEN an itinerary is offered at 100.00 and 120.00, THE Aggregation_Service SHALL return one Priced_Itinerary with a Base_Price of 100.00 and a Final_Price of 105.00.
5. WHEN the cheapest Base_Price is 224.67 and Markup_Percent is 5, THE Aggregation_Service SHALL return a Final_Price of 235.90.
6. WHERE `pricing.markup-percent` is set to 10, THE Aggregation_Service SHALL return a Final_Price of 110.00 for a Base_Price of 100.00.
7. WHERE `pricing.markup-percent` is set to 0, THE Aggregation_Service SHALL return a Final_Price equal to the Base_Price.
8. IF `pricing.markup-percent` is negative, greater than 100 or not a number, THEN THE backend SHALL fail at startup with a message that names `pricing.markup-percent` and the rejected value.
9. THE Aggregation_Service SHALL compute all prices with decimal arithmetic and SHALL NOT use floating-point types.

### Requirement 4: Provenance in the domain result

**User Story:** As a developer, I want the domain result to record how each final price was obtained, so that a later spec can persist and audit it.

#### Acceptance Criteria

1. THE Priced_Itinerary SHALL record the Itinerary_Id, the winning ProviderOffer (including its ProviderId, offer id and FlightSegments), the Base_Price, the Markup_Percent and the Final_Price.
2. THE Priced_Itinerary SHALL reject a missing Itinerary_Id, ProviderOffer, Base_Price, Markup_Percent or Final_Price.
3. THE Priced_Itinerary SHALL have a Base_Price equal to the price of its winning ProviderOffer.

### Requirement 5: Deduplication and pricing in the search use case

**User Story:** As a developer, I want the search use case to return deduplicated, priced itineraries, so that every caller gets the same rules without repeating them.

#### Acceptance Criteria

1. WHEN a search completes, THE Aggregation_Service SHALL return an AggregatedResult with one Priced_Itinerary for each distinct Itinerary_Key among the offers of the providers that answered.
2. THE Aggregation_Service SHALL include in the AggregatedResult one ProviderOutcome for each configured provider, as before this spec.
3. IF a provider fails or times out, THEN THE Aggregation_Service SHALL select the cheapest offers from the remaining providers only and SHALL keep the ProviderOutcome of the failed provider.
4. WHEN every provider fails or returns no offers, THE Aggregation_Service SHALL return an AggregatedResult with no Priced_Itineraries.
5. WHEN a search is repeated with the same Fake_Provider data, THE Aggregation_Service SHALL return the same Priced_Itineraries in the same order.
6. WHEN a search completes, THE Aggregation_Service SHALL write one debug log entry with the number of offers received and the number of offers dropped as duplicates.

### Requirement 6: Search API

**User Story:** As an API consumer, I want each itinerary returned once at its final price, without having to change how I read the response.

#### Acceptance Criteria

1. WHEN a search succeeds, THE Search_API SHALL respond with the list of offers and the list of provider statuses, with the same field names as before this spec.
2. THE Search_API SHALL return one offer for each Priced_Itinerary, in AggregatedResult order.
3. THE Search_API SHALL represent each offer with the provider, offer id and segments of the winning ProviderOffer.
4. THE Search_API SHALL set the `price` of each offer to the Final_Price.
5. THE Search_API SHALL add an `itineraryId` field to each offer, containing the Itinerary_Id.
6. THE Search_API SHALL NOT expose the Base_Price or the Markup_Percent.
7. WHEN Alpha offers an itinerary at 100.00 and Beta offers the same itinerary at 120.00, THE Search_API SHALL return one offer for that itinerary, from Alpha, with a `price` amount of 105.00.
8. WHEN no provider returns an offer, THE Search_API SHALL respond with an empty list of offers and the provider statuses.
9. THE Search_API SHALL keep the request parameters, the error format and the provider status representation unchanged.

### Requirement 7: Search page

**User Story:** As a traveller, I want the page to show each itinerary once at the price I would pay.

#### Acceptance Criteria

1. WHEN the Search_Page receives offers, THE Search_Page SHALL show one row for each offer, with the same columns as before this spec.
2. THE Search_Page SHALL show the `price` returned by the Search_API, which is the Final_Price.
3. THE Search_Page SHALL accept responses that contain the `itineraryId` field.
4. WHILE a provider status is not SUCCESS, THE Search_Page SHALL keep showing the provider warning together with any offers returned.
5. WHEN there are no offers and every provider status is SUCCESS, THE Search_Page SHALL show the "No results" text.

### Requirement 8: Domain independence

**User Story:** As a maintainer, I want the identity, cheapest-offer and markup rules to stay in the domain, so that they do not depend on frameworks and can be tested alone.

#### Acceptance Criteria

1. THE Cheapest_Offer_Selector, the Itinerary_Key and the markup calculation SHALL be implemented in the `com.ota.domain` package.
2. THE `com.ota.domain` package SHALL NOT depend on framework, JSON, XML or HTTP types.
3. THE Cheapest_Offer_Selector and the markup calculation SHALL be testable without HTTP, a framework context or a running provider.
4. THE reading and validation of `pricing.markup-percent` SHALL be implemented in infrastructure and passed to the domain at the composition root.

### Requirement 9: Test coverage

**User Story:** As a maintainer, I want the identity, selection and pricing rules verified, so that a later change cannot silently merge, split or misprice itineraries.

#### Acceptance Criteria

1. THE test suite SHALL include unit tests for the same-itinerary, different-departure, connecting-itinerary, tie and rounding cases.
2. THE test suite SHALL include property-style tests that, for generated ProviderOffers, verify that keys are stable, that equal Key_Fields give equal keys, and that a change in any Key_Field gives a different key.
3. THE test suite SHALL include property-style tests that, for generated inputs, verify that exactly one offer per distinct Itinerary_Key is returned, that it has the lowest Base_Price of its key, and that the result is deterministic.
4. THE test suite SHALL include property-style tests that, for generated Base_Prices and Markup_Percents, verify the Final_Price formula and its rounding.
5. THE test suite SHALL include an integration test through the Aggregation_Service with Fake_Providers that return overlapping and distinct offers.
6. THE test suite SHALL include Search_API tests for the final price, the `itineraryId` field and the absence of the Base_Price.
7. THE test suite SHALL include a startup test for a rejected `pricing.markup-percent`.
8. THE test suite SHALL include a Search_Page test with a response that contains `itineraryId`.

### Requirement 10: Documentation

**User Story:** As a reviewer, I want the identity, selection and pricing decisions documented, so that I can see why they were made.

#### Acceptance Criteria

1. THE Itinerary_ADR SHALL record the Key_Fields, the alternatives considered (including arrival time, carrier name, and only origin, destination and date), and the reasons for the decision.
2. THE Itinerary_ADR SHALL record the alternatives for duplicates (grouping every provider offer under one itinerary versus keeping only the cheapest) and why the cheapest is kept.
3. THE Itinerary_ADR SHALL record the tie-break, the rounding mode and why the Base_Price is not exposed by the Search_API.
4. THE `SOLUTION.md` SHALL describe the identity, cheapest-offer and markup rules, the `pricing.markup-percent` setting and the changed meaning of `price` in the Search_API.
5. THE `SOLUTION.md` SHALL update the statements and assumptions that say the same itinerary is listed once per provider, and the demo description that shows three offers for one itinerary.
6. THE AI workflow log SHALL include an entry for this spec, including the discarded first attempt that grouped every provider offer under one itinerary.
