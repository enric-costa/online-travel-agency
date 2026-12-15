# Requirements Document

## Introduction

Spec 018 adds the Budget Carrier markup rule requested by the revenue management team. Today every itinerary gets the same OTA markup, 5% by default (spec 007). With this spec, an itinerary that has at least one segment flown by a Budget Carrier gets a markup of 12% instead. All other itineraries keep the default markup.

The rule decides the markup percent of one itinerary from the carriers of its segments. A carrier is a Budget Carrier when the carrier reference data says so. The carrier reference data is static: a classpath file in the backend, with `FR` (Ryanair), `U2` (easyJet) and `VY` (Vueling) as budget carriers and `IB`, `BA`, `LH`, `AF` and `KL` as full service. The mocks and the providers do not change, because the provider payloads carry no carrier type.

One budget segment anywhere in the itinerary is enough: an itinerary that mixes a budget and a full-service carrier gets the budget markup.

Both percentages are configuration: `pricing.markup-percent` (default 5, unchanged from spec 007) and the new `pricing.budget-markup-percent` (default 12). The rule combines with the fuel surcharge of spec 017, which is added after the markup:

`Final_Price = round_HALF_UP(Base_Price × (1 + Applied_Markup_Percent / 100)) + Surcharge`

The search API keeps showing only the final price. The applied markup percent already travels in the domain `PricedItinerary` and is already stored in `offer.markup_percent`, so the stored data needs no schema change. Stored result sets keep the prices they were built with until their TTL expires (spec 012).

This spec depends on 017: it builds on the `PricedItinerary` that carries a surcharge and on the pricing step of `SearchFlights` that 017 changed.

Out of scope: the fuel surcharge (spec 017), per-route, per-provider or per-date markups, a markup that is a blend of the segments' carriers, an admin endpoint or database table for carrier types, refreshing the carrier data without a restart, invalidating cached result sets, exposing the markup in the API, and any change to the mocks, the provider adapters or the frontend.

## Glossary

- **OTA**: Online Travel Agency, the system being built.
- **Aggregation_Service**: The domain use case (`SearchFlights`) that queries all providers concurrently and returns the AggregatedResult.
- **ProviderOffer**: The domain record of one itinerary offered by one provider, with its ProviderId, offer id, ordered FlightSegments and price.
- **FlightSegment**: The domain record of one flight: carrier code, carrier name, flight number, origin, destination, departure and arrival.
- **Carrier_Code**: The IATA airline code of a FlightSegment, already trimmed and upper-cased, for example `FR`.
- **Carrier_Type**: The classification of a carrier: `BUDGET` or `FULL_SERVICE`.
- **Budget_Carrier**: A carrier whose Carrier_Type is `BUDGET`.
- **Carrier_Directory**: The domain port that gives the Carrier_Type of a carrier from its Carrier_Code.
- **Carrier_Reference_File**: The classpath CSV file `reference/carriers.csv`, with the header `code,name,type`, that backs the Carrier_Directory.
- **Standard_Markup_Setting**: The property `pricing.markup-percent`, 5 by default (spec 007).
- **Budget_Markup_Setting**: The property `pricing.budget-markup-percent`, 12 by default.
- **Markup_Policy**: The domain rule that chooses the Markup of a ProviderOffer: the budget markup when any segment is flown by a Budget_Carrier, otherwise the standard markup.
- **Applied_Markup_Percent**: The percent of the Markup that the Markup_Policy chose for an itinerary.
- **Surcharge**: The flat fee of spec 017, added after the markup.
- **Base_Price**: The price of a ProviderOffer as the provider returned it.
- **Final_Price**: `round_HALF_UP(Base_Price × (1 + Applied_Markup_Percent / 100)) + Surcharge`, to two decimals, in the currency of the Base_Price.
- **Priced_Itinerary**: The domain record of one deduplicated itinerary: its Itinerary_Id, the winning ProviderOffer, the Base_Price, the Applied_Markup_Percent, the Surcharge and the Final_Price.
- **Result_Store**: The Postgres store of result sets (spec 012). Its `offer.markup_percent` column already holds the Applied_Markup_Percent of each offer.
- **Search_API**: The HTTP endpoint `GET /api/itineraries`.
- **Markup_ADR**: The architecture decision record in `docs/adr/` that records the budget carrier rule, the carrier reference data and the alternatives considered.
- **Fake_Directory**: A test implementation of the Carrier_Directory with controllable data.

## Requirements

### Requirement 1: Carrier reference data

**User Story:** As the revenue management team, I want each carrier classified as budget or full service, so that the markup can depend on the carrier type.

#### Acceptance Criteria

1. THE Carrier_Directory SHALL return the Carrier_Type of a carrier given its Carrier_Code, or no value when the carrier is unknown.
2. THE backend SHALL load the Carrier_Reference_File from the classpath at startup and SHALL expose it through the Carrier_Directory.
3. THE Carrier_Reference_File SHALL classify `FR`, `U2` and `VY` as `BUDGET`, and `IB`, `BA`, `LH`, `AF` and `KL` as `FULL_SERVICE`.
4. WHEN the Carrier_Code given to the Carrier_Directory differs from a known code only by letter case or surrounding whitespace, THE Carrier_Directory SHALL return the Carrier_Type of the known carrier.
5. IF the Carrier_Reference_File is missing, has a row that is not exactly three comma-separated fields, has a blank code or name, has a code that is not two or three letters or digits, or has a type other than `BUDGET` or `FULL_SERVICE`, THEN THE backend SHALL fail at startup with a message that names the file, the line number and the rejected value.
6. IF the Carrier_Reference_File contains the same code twice, THEN THE backend SHALL fail at startup with a message that names the file, the line number and the duplicated code.
7. THE Carrier_Directory port and the Carrier_Type SHALL be defined in `com.ota.domain` in domain terms, and the classpath adapter SHALL be defined in `com.ota.infrastructure`.

### Requirement 2: Markup configuration

**User Story:** As the revenue management team, I want both markup percentages to be settings, so that I can change them without a code change.

#### Acceptance Criteria

1. WHERE the Budget_Markup_Setting is not set, THE Markup_Policy SHALL use a budget markup of 12.
2. WHERE the Standard_Markup_Setting is not set, THE Markup_Policy SHALL use a standard markup of 5, as before this spec.
3. WHERE the Budget_Markup_Setting is set to 15, THE Markup_Policy SHALL use a budget markup of 15.
4. IF the Budget_Markup_Setting is negative, greater than 100 or not a number, THEN THE backend SHALL fail at startup with a message that names `pricing.budget-markup-percent` and the rejected value.
5. IF the Standard_Markup_Setting is negative, greater than 100 or not a number, THEN THE backend SHALL fail at startup with a message that names `pricing.markup-percent` and the rejected value, as before this spec.
6. THE backend SHALL read both settings at startup and pass them to the domain at the composition root, and THE domain SHALL NOT read configuration.
7. THE Budget_Markup_Setting and the Standard_Markup_Setting SHALL take effect when the backend starts, and a change SHALL need a restart.

### Requirement 3: Budget carrier markup rule

**User Story:** As the revenue management team, I want a higher markup on itineraries flown by budget carriers, so that their lower fares carry a larger margin.

#### Acceptance Criteria

1. WHEN at least one FlightSegment of a ProviderOffer has a Carrier_Code whose Carrier_Type is `BUDGET`, THE Markup_Policy SHALL choose the budget markup.
2. WHEN no FlightSegment of a ProviderOffer has a Carrier_Type of `BUDGET`, THE Markup_Policy SHALL choose the standard markup.
3. WHEN a ProviderOffer has one budget segment among several full-service segments, THE Markup_Policy SHALL choose the budget markup.
4. WHEN every FlightSegment of a ProviderOffer is flown by a Budget_Carrier, THE Markup_Policy SHALL choose the budget markup.
5. WHEN a Carrier_Code is unknown to the Carrier_Directory, THE Markup_Policy SHALL treat that segment as not budget and SHALL write one warning log entry for that Carrier_Code, no matter how many offers use it.
6. THE Markup_Policy SHALL depend only on the Carrier_Codes of the FlightSegments, so that two ProviderOffers with the same Carrier_Codes get the same Markup.
7. THE Markup_Policy SHALL be implemented in `com.ota.domain`, with the Carrier_Directory and the two markups supplied to it, and SHALL NOT depend on framework, file, JSON or HTTP types.
8. THE Markup_Policy SHALL apply the budget markup in place of the standard markup and SHALL NOT add the two.

### Requirement 4: Final price and provenance

**User Story:** As the OTA, I want the applied markup recorded with the price, so that a final price can be explained.

#### Acceptance Criteria

1. THE Aggregation_Service SHALL compute the Final_Price of each kept ProviderOffer as its Base_Price multiplied by (1 + Applied_Markup_Percent / 100), rounded HALF_UP to two decimals, plus the Surcharge.
2. WHEN the Base_Price is 100.00 and the itinerary is flown only by `IB`, THE Aggregation_Service SHALL return a Final_Price of 105.00 and an Applied_Markup_Percent of 5, with no Surcharge.
3. WHEN the Base_Price is 100.00 and the itinerary is flown only by `FR`, THE Aggregation_Service SHALL return a Final_Price of 112.00 and an Applied_Markup_Percent of 12, with no Surcharge.
4. WHEN the Base_Price is 100.00, the itinerary has an `IB` segment and an `FR` segment, and no Surcharge applies, THE Aggregation_Service SHALL return a Final_Price of 112.00.
5. WHEN the Base_Price is 100.00, the itinerary is flown by `FR` and a Surcharge of 45.00 applies, THE Aggregation_Service SHALL return a Final_Price of 157.00.
6. WHEN the Base_Price is 224.67 and the itinerary is flown by `VY`, THE Aggregation_Service SHALL return a Final_Price of 251.63.
7. THE Priced_Itinerary SHALL record the Applied_Markup_Percent chosen for that itinerary, and not the Standard_Markup_Setting.
8. WHEN no segment of any itinerary is flown by a Budget_Carrier, THE Final_Price of every Priced_Itinerary SHALL equal the Final_Price that spec 017 returns.

### Requirement 5: Markup rule in the search use case

**User Story:** As a developer, I want the search use case to choose the markup in one place, so that every caller gets the same price.

#### Acceptance Criteria

1. WHEN a search completes, THE Aggregation_Service SHALL price each kept ProviderOffer with the Markup chosen by the Markup_Policy for that offer.
2. THE Aggregation_Service SHALL choose the markup after the cheapest offer of each itinerary is selected, and THE selection of the cheapest offer SHALL still compare Base_Prices.
3. WHEN several providers offer the same itinerary, THE Aggregation_Service SHALL return one Priced_Itinerary with one Applied_Markup_Percent.
4. WHEN a search is repeated with the same Fake_Providers and the same Fake_Directory, THE Aggregation_Service SHALL return the same Priced_Itineraries in the same order.
5. THE Aggregation_Service SHALL keep the ProviderOutcome of each configured provider, and the handling of failed or timed-out providers, as before this spec.
6. THE Search_API, filters, ordering and pagination SHALL use the Final_Price, so that `maxPrice` is inclusive and applied to the price that includes the markup and the Surcharge.

### Requirement 6: Persistence

**User Story:** As a developer, I want the stored result sets to keep the markup that was applied, so that a stored price can be explained.

#### Acceptance Criteria

1. THE Result_Store SHALL save the Applied_Markup_Percent of each Priced_Itinerary in the existing `offer.markup_percent` column.
2. WHEN a result set is read back, THE Result_Store SHALL return Priced_Itineraries with the Applied_Markup_Percent that was saved, which can differ between offers of the same set.
3. THE Result_Store SHALL NOT need a schema change for this spec, and the backend SHALL NOT add a Flyway migration for it.
4. THE keyset order, the keyset index and the carrier filter of the Result_Store SHALL still use the Final_Price.

### Requirement 7: Search API

**User Story:** As an API consumer, I want the price to include the budget markup without changing how I read the response.

#### Acceptance Criteria

1. THE Search_API SHALL set the `price` of each offer to the Final_Price.
2. THE Search_API SHALL NOT expose the Base_Price, the Applied_Markup_Percent or the Surcharge.
3. THE Search_API SHALL keep the request parameters, the response field names, the error format and the provider status representation unchanged.
4. WHEN an itinerary flown by `FR` has a Base_Price of 100.00, THE Search_API SHALL return a `price` of 112.00 with the default settings and no Surcharge.
5. THE search page SHALL need no change.

### Requirement 8: Domain independence

**User Story:** As a maintainer, I want the markup rule in the domain, so that it can be tested alone and its data source can change.

#### Acceptance Criteria

1. THE Markup_Policy, the Carrier_Directory port and the Carrier_Type SHALL be implemented in the `com.ota.domain` package.
2. THE `com.ota.domain` package SHALL NOT depend on `com.ota.infrastructure`, framework, CSV, JSON or HTTP types.
3. THE Markup_Policy SHALL be testable without HTTP, a framework context, a file or a database.
4. THE reading of the Carrier_Reference_File, the binding of the settings and their validation SHALL be implemented in infrastructure and wired at the composition root.

### Requirement 9: Test coverage

**User Story:** As a maintainer, I want the markup rule verified, so that a later change cannot silently misprice itineraries.

#### Acceptance Criteria

1. THE test suite SHALL include unit tests of the Markup_Policy for no budget segment, one budget segment among three, all segments budget, an unknown carrier, lower-case codes and equal standard and budget markups.
2. THE test suite SHALL include property-style tests that, for generated offers and directories, verify that the budget markup is chosen if and only if at least one segment is flown by a Budget_Carrier.
3. THE test suite SHALL include property-style tests that, for generated base prices, markups and surcharges, verify the Final_Price formula and its rounding with the chosen markup.
4. THE test suite SHALL include tests of the Carrier_Reference_File parsing for the shipped file, a malformed row, a duplicate code, an invalid type and a missing file.
5. THE test suite SHALL include configuration tests for both markup settings: the defaults, valid values and startup failure.
6. THE test suite SHALL include an integration test through the Aggregation_Service with Fake_Providers and a Fake_Directory, including an itinerary that combines a budget markup and a Surcharge.
7. THE test suite SHALL include a Result_Store test that saves and reads back a result set with different Applied_Markup_Percents.
8. THE test suite SHALL include Search_API tests of the 112.00 price and of the absence of the markup in the JSON.
9. THE existing `ArchitectureTest` SHALL pass unchanged.

### Requirement 10: Documentation

**User Story:** As a reviewer, I want the markup decisions documented, so that I can see why they were made.

#### Acceptance Criteria

1. THE Markup_ADR SHALL record the rule (any budget segment gives the budget markup, which replaces and is not added to the standard markup) and the reasons for it.
2. THE Markup_ADR SHALL record the alternatives for mixed itineraries: all segments must be budget, a markup weighted by segment, and the markup of the first segment.
3. THE Markup_ADR SHALL record the source of the carrier types (a classpath file) and the alternatives considered: a carrier type field in the provider payloads, a name-based rule, and an external reference service.
4. THE Markup_ADR SHALL record as a conscious trade-off that a carrier data or markup change needs a restart and that stored result sets keep their old prices until their TTL expires, and that an unknown carrier is treated as not budget, with the conditions that should trigger revisiting each.
5. THE `SOLUTION.md` SHALL describe the budget markup rule, the two settings, the carrier reference file, the final price formula with the surcharge, and the staleness trade-off, and SHALL update the Markup row of the assumptions table, which states a single global 5%.
6. THE `ROADMAP.md` SHALL list this spec and record it in its change log.
7. THE AI workflow log SHALL include an entry for this spec.
