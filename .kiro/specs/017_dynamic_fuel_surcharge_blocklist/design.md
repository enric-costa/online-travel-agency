# Design Document

## Overview

Spec 017 adds one pricing rule to the search. After `SearchFlights` has selected the cheapest offer of each itinerary (spec 007) and validated it (spec 008), it asks a `FuelSurchargePolicy` for the itinerary's surcharge and prices the offer as `markup(base) + surcharge`. The policy is a pure domain rule: it looks up the country of the first segment's origin airport and compares it with a blocklist. Both the airport countries and the blocklist reach the domain through ports.

The airport countries come from a classpath CSV. The blocklist comes from a configuration property bound at startup. The surcharge is saved with each stored offer and is not exposed by the API, which keeps returning only the final price.

## Architecture

```mermaid
flowchart LR
  subgraph domain
    UC[SearchFlights]
    FSP[FuelSurchargePolicy]
    AD[[AirportDirectory port]]
    BC[[BlockedCountries port]]
    PI[PricedItinerary]
    M[Markup]
  end
  subgraph infrastructure
    CFG[SearchConfiguration]
    PP[PricingProperties]
    CSV[ClasspathAirportDirectory]
    PBC[PropertiesBlockedCountries]
    ST[PostgresResultStore / OfferRowMapper]
    DTO[OfferDto]
  end
  FILE[(reference/airports.csv)] --> CSV
  PP -->|blocked-countries, amount| CFG
  CFG --> PBC
  CFG -->|constructs| FSP
  CSV -.implements.-> AD
  PBC -.implements.-> BC
  FSP --> AD
  FSP --> BC
  UC -->|cheapest offer| FSP
  UC --> PI
  PI --> M
  PI --> ST
  PI --> DTO
```

```mermaid
sequenceDiagram
  participant S as SearchFlights
  participant X as CheapestOffers
  participant F as FuelSurchargePolicy
  participant A as AirportDirectory
  participant B as BlockedCountries
  S->>X: select(valid offers)
  X-->>S: one offer per ItineraryKey
  loop each kept offer
    S->>F: surchargeFor(offer)
    F->>A: countryOf(first segment origin)
    A-->>F: Optional country
    F->>B: contains(country)
    B-->>F: boolean
    F-->>S: Money (45.00 or 0.00)
    S->>S: PricedItinerary.of(offer, markup, surcharge)
  end
```

## Key decisions

1. **Flat, once per itinerary, origin only, added after the markup.** These are the revenue management decisions. A flat fee is not a margin on the provider price, so it is not marked up. The formula is `round_HALF_UP(base × (1 + markup / 100)) + surcharge`. With a surcharge of 0.00 the final price equals the spec 007 price, so existing prices are unchanged by default (the default blocklist is empty).
2. **The origin is the first segment's origin.** `ProviderOffer` guarantees at least one segment. A connection through a blocked country, and a blocked destination, do not trigger the fee.
3. **The surcharge is computed after the cheapest selection.** Every offer with the same `ItineraryKey` has the same first segment origin, so all of them have the same surcharge. The cheapest offer is the same with or without the surcharge, and the rule needs to run only once per kept itinerary.
4. **Two ports, both in domain terms.** `AirportDirectory.countryOf(String iata)` returns `Optional<String>` (a country code). `BlockedCountries.contains(String countryCode)` returns `boolean`. Neither mentions CSV, properties or Spring. The domain depends on the ports, and the composition root wires the implementations (`.kiro/steering/architecture.md`). The ports are real boundaries: each has a technology-specific implementation today and a probable different one later (database table, endpoint).
5. **Reference data is a classpath CSV, validated at startup.** The provider payloads carry no country, and changing three mock formats and three parsers for it is out of scope. `reference/airports.csv` has the header `iata,country` and the 12 mock airports. `ClasspathAirportDirectory` loads it once, validates it and fails fast with the file name, line number and value. Country codes are checked against `Locale.getISOCountries()`.
6. **The blocklist is a property bound at startup.** `pricing.fuel-surcharge.blocked-countries` is a list, empty by default. "Dynamic" here means that revenue management changes configuration (an environment variable in compose) rather than code. A change needs a restart. This is a conscious trade-off, recorded in the ADR: the stored result sets would hold the old prices until their TTL anyway (spec 012 bakes pricing into stored sets), so a hot reload would not change what users see sooner, and it would add polling or an endpoint that the roadmap excludes. The `BlockedCountries` port keeps the door open: a later spec can add an implementation backed by a table or an endpoint without touching the rule.
7. **Unknown airports are not surcharged, and are logged once.** An airport that is missing from the file is a data gap, not a reason to fail a search or to charge a fee. The policy writes one `WARN` per unknown code, using a concurrent set of codes already reported. The log is the signal for a maintainer to extend the file.
8. **The surcharge currency follows the offer.** The configured amount is in euros, and all prices are euros (existing assumption). The policy returns the configured amount when the origin is blocked, and `PricedItinerary` rejects a surcharge whose currency differs from the base price, so a non-euro offer fails loudly instead of mixing currencies. The ADR notes the trigger to revisit this: a provider that sends another currency.
9. **The surcharge is stored in its own column.** The `offer` table keeps `base_price`, `markup_percent` and `final_price`. Without a surcharge column, `final_price` would no longer be derivable from the other two. A new additive migration `V2__offer_surcharge.sql` adds `surcharge numeric(12, 2) not null default 0 check (surcharge >= 0)`. `V1` is not edited, as it is already applied in running environments. The default makes the migration safe for rows that exist when it runs (they all have no surcharge). The keyset order and indexes keep using `final_price`, so no index changes.
10. **The API does not change shape.** `price` is the final price and already includes the surcharge. Exposing the surcharge would be a new contract that nobody asked for, and removing a field later is breaking. The page needs no change.
11. **Caching is untouched.** A cached set keeps the prices it was built with until its TTL. A blocklist change is therefore visible in new searches within five minutes (thirty seconds for partial sets) of a restart. This is accepted for simplicity and recorded.

## Components and Interfaces

### Domain (`com.ota.domain`)

| Type | Shape | Notes |
|---|---|---|
| `AirportDirectory` | `interface AirportDirectory { Optional<String> countryOf(String iataCode); }` | Port. Returns an upper-case ISO alpha-2 code. Implementations accept codes in any case, with surrounding whitespace. |
| `BlockedCountries` | `interface BlockedCountries { boolean contains(String countryCode); }` | Port. |
| `FuelSurchargePolicy` | `FuelSurchargePolicy(AirportDirectory, BlockedCountries, BigDecimal amount)`; `Money surchargeFor(ProviderOffer offer)` | Pure rule. `amount` is validated as non-negative with at most two decimals. Warns once per unknown code through `System.Logger`, like `SearchFlights`. |
| `Money` | New `Money plus(Money other)` | Adds two amounts of the same currency, and rejects different currencies with `IllegalArgumentException`. |
| `PricedItinerary` | `record PricedItinerary(String itineraryId, ProviderOffer offer, Money basePrice, BigDecimal markupPercent, Money surcharge, Money finalPrice)`; `static of(ProviderOffer, Markup, Money surcharge)` | Rejects a null surcharge, a surcharge in another currency than the base price, and a `finalPrice` different from `markup.applyTo(base) + surcharge`. |
| `SearchFlights` | Constructor gains a `FuelSurchargePolicy` | Rejects null. After `CheapestOffers.select`, prices each offer with `policy.surchargeFor(offer)`. The concurrency, deadline and validation code is untouched. |

```java
// FuelSurchargePolicy, core
public Money surchargeFor(ProviderOffer offer) {
    String origin = offer.segments().getFirst().origin();
    boolean blocked = airports.countryOf(origin)
            .map(blockedCountries::contains)
            .orElseGet(() -> { warnOnce(origin); return false; });
    return new Money(blocked ? amount : BigDecimal.ZERO, offer.price().currency());
}
```

```java
// PricedItinerary.of, core
Money afterMarkup = markup.applyTo(offer.price());
return new PricedItinerary(ItineraryKey.of(offer).asText(), offer, offer.price(),
        markup.percent(), surcharge, afterMarkup.plus(surcharge));
```

### Infrastructure

| Type | Change |
|---|---|
| `reference/airports.csv` (new, `src/main/resources`) | Header `iata,country`. `MAD,ES`, `BCN,ES`, `LHR,GB`, `CDG,FR`, `AMS,NL`, `FRA,DE`, `FCO,IT`, `LIS,PT`, `DUB,IE`, `ZRH,CH`, `VIE,AT`, `CPH,DK`. |
| `ClasspathAirportDirectory` (new, `com.ota.infrastructure.reference`) | Implements `AirportDirectory`. Parses and validates the file in its constructor. Keeps an immutable map. Accepts a resource path so tests can use fixture files. |
| `PropertiesBlockedCountries` (new, same package) | Implements `BlockedCountries` over an immutable set of normalised codes. |
| `PricingProperties` | `record PricingProperties(@DefaultValue("5") BigDecimal markupPercent, @DefaultValue FuelSurcharge fuelSurcharge)` with the nested `record FuelSurcharge(List<String> blockedCountries, @DefaultValue("45.00") BigDecimal amount)`. |
| `SearchConfiguration` | New static validators `blockedCountries(List<String>)` and `surchargeAmount(BigDecimal)` that translate a bad value into `IllegalStateException` naming the setting and the value, following `markup(...)`. Declares beans for the directory, the blocklist and the policy, and passes the policy to `SearchFlights`. |
| `application.yml` | `pricing.fuel-surcharge.blocked-countries: ${PRICING_FUEL_SURCHARGE_BLOCKED_COUNTRIES:}` and `pricing.fuel-surcharge.amount: ${PRICING_FUEL_SURCHARGE_AMOUNT:45.00}`. |
| `docker-compose.yml` | The backend service passes `PRICING_FUEL_SURCHARGE_BLOCKED_COUNTRIES` through with an empty default, so the demo can switch it on without editing files. |
| `db/migration/V2__offer_surcharge.sql` (new) | `alter table offer add column surcharge numeric(12, 2) not null default 0 check (surcharge >= 0);` |
| `PostgresResultStore` | The `offer` insert writes `surcharge`. |
| `OfferRowMapper` | `SELECT_COLUMNS` gains `surcharge`, and `fromRow` builds the `PricedItinerary` with it. |
| `OfferDto`, `SearchResponse` | Unchanged: `price` is already `finalPrice`. |

`OfferRowMapper` and every other constructor call of `PricedItinerary` (main and test code) must be updated for the new component. Task 4 does this in one compiling change, as spec 007 did for its result shape.

## Data Models

```mermaid
classDiagram
  class PricedItinerary {
    +String itineraryId
    +ProviderOffer offer
    +Money basePrice
    +BigDecimal markupPercent
    +Money surcharge
    +Money finalPrice
    +of(ProviderOffer, Markup, Money) PricedItinerary
  }
  class FuelSurchargePolicy {
    +surchargeFor(ProviderOffer) Money
  }
  class AirportDirectory {
    <<interface>>
    +countryOf(String) Optional~String~
  }
  class BlockedCountries {
    <<interface>>
    +contains(String) boolean
  }
  FuelSurchargePolicy --> AirportDirectory
  FuelSurchargePolicy --> BlockedCountries
  PricedItinerary ..> FuelSurchargePolicy : surcharge supplied by SearchFlights
```

Stored offer after V2:

| Column | Meaning |
|---|---|
| `base_price` | The winning provider price. |
| `markup_percent` | The markup applied. |
| `surcharge` | The flat fee, `0.00` when none. New. |
| `final_price` | `round(base_price × (1 + markup_percent / 100)) + surcharge`. |

## Error Handling

- **Invalid settings.** A bad blocklist entry or amount fails `SearchConfiguration` with an `IllegalStateException` that names the setting and the value, so the context does not start. A non-numeric amount fails in Spring binding, whose message already names the property and the value. This matches `pricing.markup-percent`.
- **Bad reference file.** A missing file, a malformed or duplicated row or an invalid country fails the directory bean at startup with the file, line and value.
- **Unknown airport at runtime.** No failure: no surcharge and one `WARN` per code.
- **Domain invariants.** `PricedItinerary`, `Money.plus` and `FuelSurchargePolicy` reject inconsistent input with `IllegalArgumentException`, the convention of the domain. `SearchFlights` passes validated objects, so they do not fail in normal operation.
- **Migration.** `V2` only adds a column with a default, so it runs on a populated table without rewriting data semantics. A failed migration stops the backend at startup (Flyway).

## Testing Strategy

Property tests follow the project convention: seeded JUnit `@ParameterizedTest`s, at least 100 seeds, the existing `OfferGenerator`, and no new dependency. Each is tagged `Feature: 017_dynamic_fuel_surcharge_blocklist, Property N: ...`.

- **Unit:** `FuelSurchargePolicyTest` (requirement 3 cases and the single warning, with a captured log record), `MoneyTest` for `plus`, `PricedItineraryTest` for the new invariants and the 100 / 5% / 45.00 = 150.00 and 224.67 / 5% / 45.00 = 280.90 examples.
- **Reference data:** `ClasspathAirportDirectoryTest` with fixture files for the shipped file (`LIS` is `PT`, `FCO` is `IT`, and all 12 codes present), a malformed row, a duplicate, an invalid country, a lower-case code with whitespace and a missing file.
- **Configuration:** a `SearchWiringTest` extension for the defaults (empty list, 45.00), valid values, normalisation and deduplication, and startup failure for `ZZZ`, `P`, `-1`, `45.001` and `abc`.
- **Use case:** `SearchFlightsSurchargeTest` with Fake_Providers and a Fake_Directory: blocked origin, blocked connection only, shared itinerary from two providers priced once, and the unchanged outcomes. The existing `SearchFlights*` tests are updated for the new constructor and component.
- **Store:** `PostgresResultStoreTest` extension (Testcontainers, as the existing store tests) that saves and reads back itineraries with and without a surcharge, and checks that a negative surcharge is rejected and that the V2 default applies to a row inserted without the column.
- **API:** `ItinerariesControllerTest` or the wiring test checks the 45.00 difference with an empty and a blocked list for the same itinerary, and that the JSON has no `surcharge` field. The existing property test of the JSON field set keeps passing.
- **Architecture:** `ArchitectureTest` runs unchanged.

## Correctness Properties

### Property 1: The surcharge is charged if and only if the origin country is blocked

For any generated `ProviderOffer`, any generated airport directory and any generated blocklist, `FuelSurchargePolicy.surchargeFor(offer)` equals the configured amount when the directory gives the first segment's origin a country that is in the blocklist, and equals 0.00 otherwise. Blocked countries on other segments' airports do not change the result, and the currency is the offer's currency.

**Validates: Requirements 3.1, 3.2, 3.3, 3.4, 3.6, 3.7**

### Property 2: The surcharge depends only on the origin

For any generated pair of `ProviderOffer`s with the same first-segment origin and otherwise independent segments, prices and providers, the policy returns equal surcharges.

**Validates: Requirements 3.7, 5.3**

### Property 3: The final price follows the surcharge formula

For any generated base amount from 0.00 to 99,999.99, any markup percent from 0 to 100 with up to two decimals and any surcharge from 0.00 to 1,000.00, `PricedItinerary.of(offer, markup, surcharge)` has a `finalPrice` equal to `round_HALF_UP(base × (1 + percent / 100)) + surcharge`, computed independently with `BigDecimal`, in the base currency. With a surcharge of 0.00 it equals the spec 007 final price, and it is never below the base price.

**Validates: Requirements 4.1, 4.2, 4.8, 4.9**

### Property 4: The use case prices every kept itinerary with its origin's surcharge

For any generated set of Fake_Providers with overlapping offers, and any Fake_Directory and blocklist, `SearchFlights.search` returns `itineraries` equal to `select(valid offers)` priced with `PricedItinerary.of(offer, markup, policy.surchargeFor(offer))`, in the same order. Running the same case twice gives equal results.

**Validates: Requirements 5.1, 5.2, 5.3, 5.4**

### Property 5: The store round trip keeps the price components

For any generated `PricedItinerary` values, with and without a surcharge, saving them in a result set and reading them back (by filter, by page and by keyset) returns itineraries with equal `basePrice`, `markupPercent`, `surcharge` and `finalPrice`.

**Validates: Requirements 6.1, 6.2, 6.6**

### Property 6: The reference file is accepted or rejected as a whole

For any generated airport file, the loaded directory contains exactly the rows of the file when every row is valid and the codes are unique, and loading fails with a message naming the file and the line number of the first offending row otherwise.

**Validates: Requirements 1.2, 1.5, 1.6**
