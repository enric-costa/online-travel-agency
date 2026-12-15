# Requirements Document

## Introduction

Spec 017 adds the Dynamic Fuel-Surcharge Rule requested by the revenue management team. When the origin airport of an itinerary is in a country on a blocklist, a flat EUR 45 fee is added to the itinerary price. The blocklist is a configuration property, so revenue management can change which countries are affected without a code change.

Today the final price is the cheapest provider price plus the OTA markup (spec 007). This spec adds a second price component, the surcharge, added after the markup:

`Final_Price = round_HALF_UP(Base_Price × (1 + Markup_Percent / 100)) + Surcharge`

The surcharge is flat: it is not marked up, and it is charged once per itinerary, not once per segment or per blocked airport. Only the origin of the first segment triggers it. A blocked country on a connection or on the destination does not.

Airport-to-country data is static reference data kept in the backend as a classpath file. The mocks and the providers do not change, because the provider payloads carry no country information. The domain reads both the airport data and the blocklist through ports, so a later spec can replace the property with a database table or an endpoint without touching the rule.

The search API keeps showing only the final price (the surcharge is not a separate field), as the base price and the markup already are. The surcharge is stored with each offer so that the stored price can be explained and audited, as the base price and the markup are.

The roadmap non-goal of spec 007, "no dynamic markup rules", is superseded for the surcharge only. The markup rule itself changes in spec 018.

Existing assumptions this spec relies on: all prices are in euros (spec 007), airport and carrier codes are trimmed and upper-cased by `FlightSegment`, and stored result sets keep the prices they were built with until their TTL expires (spec 012).

Out of scope: the budget carrier markup (spec 018), an admin endpoint or database table for the blocklist, refreshing the blocklist without a restart, per-segment or per-airport surcharges, a surcharge for the destination or connection airports, invalidating cached result sets when the blocklist changes, a surcharge exposed in the API, and any change to the mocks or the provider adapters.

## Glossary

- **OTA**: Online Travel Agency, the system being built.
- **Aggregation_Service**: The domain use case (`SearchFlights`) that queries all providers concurrently and returns the AggregatedResult.
- **ProviderOffer**: The domain record of one itinerary offered by one provider, with its ProviderId, offer id, ordered FlightSegments and price.
- **FlightSegment**: The domain record of one flight: carrier code, carrier name, flight number, origin, destination, departure and arrival.
- **Origin_Airport**: The origin of the first FlightSegment of a ProviderOffer.
- **Country_Code**: An ISO 3166-1 alpha-2 country code, two upper-case letters, for example `PT`.
- **Airport_Directory**: The domain port that gives the Country_Code of an airport from its IATA code.
- **Airport_Reference_File**: The classpath CSV file `reference/airports.csv`, with the header `iata,country`, that backs the Airport_Directory.
- **Blocked_Countries**: The domain port that tells whether a Country_Code is on the blocklist.
- **Blocklist_Setting**: The property `pricing.fuel-surcharge.blocked-countries`, a list of Country_Codes, empty by default.
- **Surcharge_Amount_Setting**: The property `pricing.fuel-surcharge.amount`, the flat fee in euros, `45.00` by default.
- **Fuel_Surcharge_Policy**: The domain rule that decides the Surcharge of a ProviderOffer.
- **Surcharge**: The flat fee added to a Priced_Itinerary: the configured amount when the Origin_Airport is in a blocked country, otherwise `0.00`.
- **Base_Price**: The price of a ProviderOffer as the provider returned it.
- **Markup_Percent**: The OTA markup percentage applied to the Base_Price (spec 007).
- **Final_Price**: `round_HALF_UP(Base_Price × (1 + Markup_Percent / 100)) + Surcharge`, to two decimals, in the currency of the Base_Price.
- **Priced_Itinerary**: The domain record of one deduplicated itinerary: its Itinerary_Id, the winning ProviderOffer, the Base_Price, the Markup_Percent, the Surcharge and the Final_Price.
- **Result_Store**: The Postgres store of result sets (spec 012), with one `offer` row per Priced_Itinerary.
- **Search_API**: The HTTP endpoint `GET /api/itineraries`.
- **Surcharge_ADR**: The architecture decision record in `docs/adr/` that records the surcharge rule, the reference data and the blocklist source, and the alternatives considered.
- **Fake_Directory**: A test implementation of the Airport_Directory and Blocked_Countries ports with controllable data.

## Requirements

### Requirement 1: Airport reference data

**User Story:** As the revenue management team, I want each airport mapped to its country, so that the surcharge can depend on the country of the origin airport.

#### Acceptance Criteria

1. THE Airport_Directory SHALL return the Country_Code of an airport given its IATA code, or no value when the airport is unknown.
2. THE backend SHALL load the Airport_Reference_File from the classpath at startup and SHALL expose it through the Airport_Directory.
3. THE Airport_Reference_File SHALL contain the airports `MAD`, `BCN`, `LHR`, `CDG`, `AMS`, `FRA`, `FCO`, `LIS`, `DUB`, `ZRH`, `VIE` and `CPH`, each with the Country_Code of the country where it is located.
4. WHEN the IATA code given to the Airport_Directory differs from a known code only by letter case or surrounding whitespace, THE Airport_Directory SHALL return the Country_Code of the known airport.
5. IF the Airport_Reference_File is missing, has a row that is not exactly two comma-separated fields, has a blank IATA code, has an IATA code that is not three letters, or has a Country_Code that is not a valid ISO 3166-1 alpha-2 code, THEN THE backend SHALL fail at startup with a message that names the file, the line number and the rejected value.
6. IF the Airport_Reference_File contains the same IATA code twice, THEN THE backend SHALL fail at startup with a message that names the file, the line number and the duplicated code.
7. THE Airport_Directory port SHALL be defined in `com.ota.domain` in domain terms, and the classpath adapter SHALL be defined in `com.ota.infrastructure`.

### Requirement 2: Blocklist configuration

**User Story:** As the revenue management team, I want the blocked countries and the fee to be settings, so that I can change them without a code change.

#### Acceptance Criteria

1. THE Blocked_Countries port SHALL tell whether a Country_Code is on the blocklist.
2. THE backend SHALL read the Blocklist_Setting at startup and SHALL expose it through the Blocked_Countries port.
3. WHERE the Blocklist_Setting is not set or is empty, THE Blocked_Countries SHALL contain no country.
4. WHEN the Blocklist_Setting contains a Country_Code with surrounding whitespace or lower-case letters, THE Blocked_Countries SHALL treat it as the trimmed upper-case code.
5. WHEN the Blocklist_Setting contains the same Country_Code more than once, THE Blocked_Countries SHALL contain it once.
6. IF the Blocklist_Setting contains a value that is not a valid ISO 3166-1 alpha-2 code, THEN THE backend SHALL fail at startup with a message that names `pricing.fuel-surcharge.blocked-countries` and the rejected value.
7. WHERE the Surcharge_Amount_Setting is not set, THE Fuel_Surcharge_Policy SHALL use an amount of 45.00 euros.
8. IF the Surcharge_Amount_Setting is negative, has more than two decimals or is not a number, THEN THE backend SHALL fail at startup with a message that names `pricing.fuel-surcharge.amount` and the rejected value.
9. WHERE the Surcharge_Amount_Setting is 0, THE Fuel_Surcharge_Policy SHALL always return a Surcharge of 0.00.
10. THE backend SHALL pass the settings to the domain at the composition root, and THE domain SHALL NOT read configuration.
11. THE Blocklist_Setting and the Surcharge_Amount_Setting SHALL take effect when the backend starts, and a change SHALL need a restart.

### Requirement 3: Fuel surcharge rule

**User Story:** As the revenue management team, I want a flat fee added to itineraries that start in a blocked country, so that the extra fuel cost is covered.

#### Acceptance Criteria

1. WHEN the Country_Code of the Origin_Airport of a ProviderOffer is in the Blocked_Countries, THE Fuel_Surcharge_Policy SHALL return a Surcharge equal to the configured amount, in the currency of the Base_Price.
2. WHEN the Country_Code of the Origin_Airport is not in the Blocked_Countries, THE Fuel_Surcharge_Policy SHALL return a Surcharge of 0.00, in the currency of the Base_Price.
3. WHEN only the destination or a connection airport of a ProviderOffer is in a blocked country, THE Fuel_Surcharge_Policy SHALL return a Surcharge of 0.00.
4. WHEN several airports of a ProviderOffer, including the Origin_Airport, are in blocked countries, THE Fuel_Surcharge_Policy SHALL return one Surcharge, equal to the configured amount.
5. WHEN the Origin_Airport is unknown to the Airport_Directory, THE Fuel_Surcharge_Policy SHALL return a Surcharge of 0.00 and SHALL write one warning log entry for that airport code, no matter how many offers use it.
6. WHEN the Blocked_Countries is empty, THE Fuel_Surcharge_Policy SHALL return a Surcharge of 0.00 for every ProviderOffer.
7. THE Fuel_Surcharge_Policy SHALL depend only on the Origin_Airport of the ProviderOffer, so that two ProviderOffers with the same first-segment origin get the same Surcharge.
8. THE Fuel_Surcharge_Policy SHALL be implemented in `com.ota.domain`, with the Airport_Directory, the Blocked_Countries and the amount supplied to it, and SHALL NOT depend on framework, file, JSON or HTTP types.
9. THE Fuel_Surcharge_Policy SHALL compute amounts with decimal arithmetic and SHALL NOT use floating-point types.

### Requirement 4: Final price and provenance

**User Story:** As the OTA, I want the surcharge added after the markup and recorded with the price, so that a final price can be explained.

#### Acceptance Criteria

1. THE Aggregation_Service SHALL compute the Final_Price of each kept ProviderOffer as the Base_Price with the markup applied and rounded HALF_UP to two decimals, plus the Surcharge.
2. THE Aggregation_Service SHALL NOT apply the markup to the Surcharge.
3. WHEN the Base_Price is 100.00, the Markup_Percent is 5 and the Surcharge is 45.00, THE Aggregation_Service SHALL return a Final_Price of 150.00.
4. WHEN the Base_Price is 224.67, the Markup_Percent is 5 and the Surcharge is 0.00, THE Aggregation_Service SHALL return a Final_Price of 235.90.
5. WHEN the Base_Price is 224.67, the Markup_Percent is 5 and the Surcharge is 45.00, THE Aggregation_Service SHALL return a Final_Price of 280.90.
6. THE Priced_Itinerary SHALL record the Itinerary_Id, the winning ProviderOffer, the Base_Price, the Markup_Percent, the Surcharge and the Final_Price.
7. THE Priced_Itinerary SHALL reject a missing Surcharge, and a Surcharge in a currency different from the Base_Price.
8. THE Priced_Itinerary SHALL have a Final_Price equal to the markup applied to the Base_Price plus the Surcharge.
9. WHEN the Surcharge is 0.00, THE Final_Price SHALL equal the Final_Price that spec 007 returns.

### Requirement 5: Surcharge in the search use case

**User Story:** As a developer, I want the search use case to apply the surcharge once, in one place, so that every caller gets the same price.

#### Acceptance Criteria

1. WHEN a search completes, THE Aggregation_Service SHALL price each kept ProviderOffer with its Surcharge from the Fuel_Surcharge_Policy.
2. THE Aggregation_Service SHALL compute the Surcharge after the cheapest offer of each itinerary is selected, and THE selection of the cheapest offer SHALL still compare Base_Prices.
3. WHEN several providers offer the same itinerary, THE Aggregation_Service SHALL return one Priced_Itinerary with one Surcharge.
4. WHEN a search is repeated with the same Fake_Providers and the same Fake_Directory, THE Aggregation_Service SHALL return the same Priced_Itineraries in the same order.
5. THE Aggregation_Service SHALL keep the ProviderOutcome of each configured provider, and the handling of failed or timed-out providers, as before this spec.
6. THE Search_API, filters, ordering and pagination SHALL use the Final_Price, so that `maxPrice` is inclusive and applied to the price that includes the Surcharge.

### Requirement 6: Persistence of the surcharge

**User Story:** As a developer, I want the stored result sets to keep the surcharge, so that a stored price is consistent and explainable.

#### Acceptance Criteria

1. THE Result_Store SHALL save the Surcharge of each Priced_Itinerary with its `offer` row.
2. WHEN a result set is read back, THE Result_Store SHALL return Priced_Itineraries with the same Base_Price, Markup_Percent, Surcharge and Final_Price that were saved.
3. THE Result_Store SHALL change its schema with a new, additive Flyway migration, and SHALL NOT edit an applied migration.
4. WHERE an `offer` row exists from before the migration, THE migration SHALL give it a Surcharge of 0.00.
5. THE Result_Store SHALL reject a negative Surcharge.
6. THE keyset order, the keyset index and the carrier filter of the Result_Store SHALL still use the Final_Price.

### Requirement 7: Search API

**User Story:** As an API consumer, I want the price to include the surcharge without changing how I read the response.

#### Acceptance Criteria

1. THE Search_API SHALL set the `price` of each offer to the Final_Price, which includes the Surcharge.
2. THE Search_API SHALL NOT expose the Base_Price, the Markup_Percent or the Surcharge.
3. THE Search_API SHALL keep the request parameters, the response field names, the error format and the provider status representation unchanged.
4. WHEN the Origin_Airport of an itinerary is in a blocked country, THE Search_API SHALL return a `price` that is exactly 45.00 higher than the `price` returned for the same itinerary with an empty blocklist, and the same `itineraryId`.
5. THE search page SHALL need no change.

### Requirement 8: Domain independence

**User Story:** As a maintainer, I want the surcharge rule in the domain, so that it can be tested alone and its data source can change.

#### Acceptance Criteria

1. THE Fuel_Surcharge_Policy, the Airport_Directory port and the Blocked_Countries port SHALL be implemented in the `com.ota.domain` package.
2. THE `com.ota.domain` package SHALL NOT depend on `com.ota.infrastructure`, framework, CSV, JSON or HTTP types.
3. THE Fuel_Surcharge_Policy SHALL be testable without HTTP, a framework context, a file or a database.
4. THE reading of the Airport_Reference_File, the binding of the settings and their validation SHALL be implemented in infrastructure and wired at the composition root.

### Requirement 9: Test coverage

**User Story:** As a maintainer, I want the surcharge rule verified, so that a later change cannot silently misprice itineraries.

#### Acceptance Criteria

1. THE test suite SHALL include unit tests of the Fuel_Surcharge_Policy for a blocked origin, a blocked connection only, a blocked destination only, an unknown origin, an empty blocklist, a zero amount and lower-case codes.
2. THE test suite SHALL include property-style tests that, for generated offers, directories and blocklists, verify that the Surcharge is the configured amount if and only if the Origin_Airport country is blocked.
3. THE test suite SHALL include property-style tests that, for generated base prices, markups and surcharges, verify the Final_Price formula and its rounding.
4. THE test suite SHALL include tests of the Airport_Reference_File parsing for the shipped file, a malformed row, a duplicate code, an invalid country and a missing file.
5. THE test suite SHALL include configuration tests for the Blocklist_Setting and the Surcharge_Amount_Setting: the defaults, valid values, normalisation and startup failure.
6. THE test suite SHALL include a Result_Store test that saves and reads back Priced_Itineraries with and without a Surcharge.
7. THE test suite SHALL include an integration test through the Aggregation_Service with Fake_Providers and a Fake_Directory, and Search_API tests of the 45.00 difference and of the absence of the Surcharge in the JSON.
8. THE existing `ArchitectureTest` SHALL pass unchanged.

### Requirement 10: Documentation

**User Story:** As a reviewer, I want the surcharge decisions documented, so that I can see why they were made.

#### Acceptance Criteria

1. THE Surcharge_ADR SHALL record the rule (flat, once per itinerary, origin only, added after the markup) and the reasons for it.
2. THE Surcharge_ADR SHALL record the source of the airport countries (a classpath file) and the alternatives considered: country fields in the provider payloads, and an external reference service.
3. THE Surcharge_ADR SHALL record the source of the blocklist (a property read at startup) and the alternatives considered: a database table, an admin endpoint, a polled external feed and a hot-reloaded file.
4. THE Surcharge_ADR SHALL record as a conscious trade-off that a blocklist change needs a restart and that stored result sets keep their old prices until their TTL expires, with the conditions that should trigger revisiting it.
5. THE `SOLUTION.md` SHALL describe the surcharge rule, the two settings, the reference file, the final price formula, the unknown-airport behaviour and the staleness trade-off.
6. THE `ROADMAP.md` SHALL list this spec and record in its change log that the spec 007 non-goal "no dynamic markup rules" is superseded for the surcharge.
7. THE AI workflow log SHALL include an entry for this spec.
