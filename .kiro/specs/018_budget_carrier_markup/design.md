# Design Document

## Overview

Spec 018 replaces the single global `Markup` of the search with a `MarkupPolicy` that chooses a markup for each itinerary. After `SearchFlights` has selected the cheapest offer of each itinerary, the policy looks at the carriers of its segments: if any of them is a budget carrier the budget markup (12% by default) is used, otherwise the standard markup (5% by default). The chosen `Markup` goes into `PricedItinerary.of(offer, markup, surcharge)`, which spec 017 already prepared, so the priced itinerary, the store and the API need no structural change.

The carrier types come from a classpath CSV read through a `CarrierDirectory` port. Both percentages are configuration properties bound at startup.

## Architecture

```mermaid
flowchart LR
  subgraph domain
    UC[SearchFlights]
    MP[MarkupPolicy]
    CD[[CarrierDirectory port]]
    CT[CarrierType]
    FSP[FuelSurchargePolicy 017]
    PI[PricedItinerary]
  end
  subgraph infrastructure
    CFG[SearchConfiguration]
    PP[PricingProperties]
    CSV[ClasspathCarrierDirectory]
    ST[PostgresResultStore]
    DTO[OfferDto]
  end
  FILE[(reference/carriers.csv)] --> CSV
  PP -->|markup-percent, budget-markup-percent| CFG
  CFG -->|constructs| MP
  CSV -.implements.-> CD
  MP --> CD
  CD --> CT
  UC -->|cheapest offer| MP
  UC -->|cheapest offer| FSP
  UC --> PI
  PI --> ST
  PI --> DTO
```

```mermaid
sequenceDiagram
  participant S as SearchFlights
  participant X as CheapestOffers
  participant M as MarkupPolicy
  participant D as CarrierDirectory
  participant F as FuelSurchargePolicy
  S->>X: select(valid offers)
  X-->>S: one offer per ItineraryKey
  loop each kept offer
    S->>M: markupFor(offer)
    M->>D: typeOf(carrier) for each segment
    D-->>M: Optional BUDGET / FULL_SERVICE
    M-->>S: Markup (12% if any budget, else 5%)
    S->>F: surchargeFor(offer)
    F-->>S: Money
    S->>S: PricedItinerary.of(offer, markup, surcharge)
  end
```

## Key decisions

1. **One budget segment gives the budget markup, and it replaces the standard markup.** This is the revenue management rule. The budget percentage is a replacement (12% instead of 5%), not an addition (5% + 12%). The ADR records the rejected alternatives for mixed itineraries: all segments must be budget, a markup weighted by segment price, and the markup of the first segment. "Any" is the simplest rule to explain and to verify, and it needs no segment prices, which a provider offer does not have.
2. **The markup is chosen after the cheapest selection, and the choice does not depend on the provider.** Every offer with the same `ItineraryKey` has the same carrier codes, because the key contains each segment's carrier code. All offers of one itinerary therefore get the same markup, the cheapest offer is the same as before, and the policy runs once per kept itinerary.
3. **The carrier of a segment is its `carrierCode`.** The code is already trimmed and upper-cased by `FlightSegment`. The policy does not look at the carrier name, which is free text. The directory still accepts codes in any case, with whitespace, so it can be used by other callers.
4. **`CarrierDirectory` is a port in domain terms.** `Optional<CarrierType> typeOf(String carrierCode)`, with `enum CarrierType { BUDGET, FULL_SERVICE }`. It mentions no CSV, properties or Spring. It is a real boundary: the data comes from a file today, and could come from a table or a service later. The domain depends on the port, and the composition root wires the implementation (`.kiro/steering/architecture.md`).
5. **Reference data is a classpath CSV, validated at startup.** `reference/carriers.csv` has the header `code,name,type` and the 8 carriers of the mocks. `FR`, `U2` and `VY` are `BUDGET`. `IB`, `BA`, `LH`, `AF` and `KL` are `FULL_SERVICE`. The name column is documentation for the maintainer and is validated as non-blank, but the rule does not use it. `ClasspathCarrierDirectory` fails fast with the file, line and value. Spec 017 wrote the airport CSV loader. This is the second CSV, so the shared part (read the classpath resource, skip the header, split rows, report file and line) moves into a small package-private helper in `com.ota.infrastructure.reference`. Each directory keeps its own row validation. The duplication is real now, and so the helper is justified.
6. **Unknown carriers are not budget, and are logged once.** A carrier missing from the file is a data gap. Failing the search or charging 12% by default would be worse than the standard markup. The policy writes one `WARN` per unknown code using a concurrent set of codes already reported, the same approach as spec 017 for airports.
7. **Two settings, one validation path.** `pricing.markup-percent` (5) stays. `pricing.budget-markup-percent` (12) is added to `PricingProperties`. The existing validator `SearchConfiguration.markup(BigDecimal)` becomes `markup(String setting, BigDecimal)` so both settings share the 0 to 100 check and the message format that names the setting and the value. Both values are constructed into `Markup` and passed to `MarkupPolicy`. A budget markup lower than the standard one is allowed: it is a business decision, not a technical invariant.
8. **`PricedItinerary` and the store do not change.** `PricedItinerary` already records `markupPercent` per itinerary, and `offer.markup_percent` (numeric(7,3)) already stores it per offer, so an itinerary at 12 and another at 5 can live in one result set. `final_price` and the keyset index stay as they are. No migration is needed.
9. **The final price formula is unchanged in shape.** It is `round_HALF_UP(base × (1 + applied markup / 100)) + surcharge`. For an itinerary with a budget segment and a blocked origin, the surcharge is not marked up (spec 017), so 100.00 at 12% plus 45.00 is 157.00.
10. **The API and the page do not change.** `price` is the final price. The applied markup is not exposed, as the margin is commercial information (ADR 0006).
11. **Caching is untouched.** A stored set keeps the prices it was built with until its TTL, so a changed percentage or carrier file is visible in new searches within five minutes (thirty seconds for partial sets) of a restart. This is accepted for simplicity and recorded.

## Components and Interfaces

### Domain (`com.ota.domain`)

| Type | Shape | Notes |
|---|---|---|
| `CarrierType` | `enum CarrierType { BUDGET, FULL_SERVICE }` | |
| `CarrierDirectory` | `interface CarrierDirectory { Optional<CarrierType> typeOf(String carrierCode); }` | Port. |
| `MarkupPolicy` | `MarkupPolicy(Markup standard, Markup budget, CarrierDirectory carriers)`; `Markup markupFor(ProviderOffer offer)` | Pure rule. Rejects nulls. Warns once per unknown code through `System.Logger`. |
| `SearchFlights` | The `Markup` constructor argument becomes a `MarkupPolicy` | Rejects null. Prices each kept offer with `PricedItinerary.of(offer, markupPolicy.markupFor(offer), surchargePolicy.surchargeFor(offer))`. The concurrency, deadline, validation and surcharge code is untouched. |

```java
// MarkupPolicy, core
public Markup markupFor(ProviderOffer offer) {
    boolean anyBudget = offer.segments().stream()
            .map(FlightSegment::carrierCode)
            .anyMatch(this::isBudget);
    return anyBudget ? budget : standard;
}

private boolean isBudget(String carrierCode) {
    return carriers.typeOf(carrierCode)
            .map(type -> type == CarrierType.BUDGET)
            .orElseGet(() -> { warnOnce(carrierCode); return false; });
}
```

`anyMatch` short-circuits, so an unknown carrier after a budget one is not reported. That is acceptable: the warning exists to show gaps in the data that affect pricing, and the price here is already decided.

### Infrastructure

| Type | Change |
|---|---|
| `reference/carriers.csv` (new, `src/main/resources`) | Header `code,name,type`. `IB,Iberia,FULL_SERVICE`, `VY,Vueling,BUDGET`, `BA,British Airways,FULL_SERVICE`, `LH,Lufthansa,FULL_SERVICE`, `AF,Air France,FULL_SERVICE`, `KL,KLM,FULL_SERVICE`, `FR,Ryanair,BUDGET`, `U2,easyJet,BUDGET`. |
| `ReferenceCsv` (new, package-private, `com.ota.infrastructure.reference`) | Reads a classpath CSV, checks the header, splits rows and reports file and line. Used by both directories. Spec 017's `ClasspathAirportDirectory` is changed to use it. |
| `ClasspathCarrierDirectory` (new, same package) | Implements `CarrierDirectory`. Validates each row: exactly three fields, a code of two or three letters or digits, a non-blank name, a type of `BUDGET` or `FULL_SERVICE`, and no duplicate code. Keeps an immutable map. |
| `PricingProperties` | Gains `@DefaultValue("12") BigDecimal budgetMarkupPercent`. |
| `SearchConfiguration` | `markup(String setting, BigDecimal percent)` shared by both settings. Beans for the carrier directory and the policy. `searchFlights` receives the `MarkupPolicy`. |
| `application.yml` | `pricing.budget-markup-percent: ${PRICING_BUDGET_MARKUP_PERCENT:12}` |
| `docker-compose.yml` | The backend service passes `PRICING_BUDGET_MARKUP_PERCENT` through with the default 12. |
| `PostgresResultStore`, `OfferRowMapper`, `OfferDto`, `SearchResponse`, frontend | Unchanged. |

## Data Models

```mermaid
classDiagram
  class MarkupPolicy {
    +markupFor(ProviderOffer) Markup
  }
  class CarrierDirectory {
    <<interface>>
    +typeOf(String) Optional~CarrierType~
  }
  class CarrierType {
    <<enumeration>>
    BUDGET
    FULL_SERVICE
  }
  class Markup {
    +BigDecimal percent
    +applyTo(Money) Money
  }
  MarkupPolicy --> CarrierDirectory
  MarkupPolicy --> Markup : standard, budget
  CarrierDirectory ..> CarrierType
```

Pricing examples with the default settings:

| Itinerary | Base | Markup | Surcharge | Final |
|---|---|---|---|---|
| `IB` only | 100.00 | 5% | 0.00 | 105.00 |
| `FR` only | 100.00 | 12% | 0.00 | 112.00 |
| `IB` then `FR` | 100.00 | 12% | 0.00 | 112.00 |
| `FR` only, blocked origin | 100.00 | 12% | 45.00 | 157.00 |
| `VY` only | 224.67 | 12% | 0.00 | 251.63 |

## Error Handling

- **Invalid settings.** A budget markup that is negative, over 100 or empty fails `SearchConfiguration` with an `IllegalStateException` that names `pricing.budget-markup-percent` and the value. A non-numeric value fails in Spring binding, whose message names the property and the value. The standard setting keeps its existing behaviour.
- **Bad reference file.** A missing file, a malformed or duplicated row, a blank name or an invalid type fails the directory bean at startup with the file, line and value.
- **Unknown carrier at runtime.** No failure: the segment is not budget and one `WARN` is logged per code.
- **Domain invariants.** `MarkupPolicy` rejects null arguments with `IllegalArgumentException`. `SearchFlights` passes validated objects, so it does not fail in normal operation.
- **No schema change,** so no migration failure mode.

## Testing Strategy

Property tests follow the project convention: seeded JUnit `@ParameterizedTest`s, at least 100 seeds, the existing `OfferGenerator`, and no new dependency. Each is tagged `Feature: 018_budget_carrier_markup, Property N: ...`.

- **Unit:** `MarkupPolicyTest` (requirement 3 cases, equal markups, and the single warning with a captured log record) and `PricedItineraryTest` additions for the examples in the table above.
- **Reference data:** `ClasspathCarrierDirectoryTest` with fixture files for the shipped file (`FR`, `U2` and `VY` are budget, and the other five are full service), lower-case and padded codes, a malformed row, a duplicate, an invalid type, a blank name and a missing file. The airport directory tests from spec 017 keep passing on the shared helper.
- **Configuration:** a `SearchWiringTest` extension for the default 12, a configured 15, an unchanged default 5, and startup failure for `-1`, `100.01` and `abc` on the budget setting.
- **Use case:** `SearchFlightsBudgetMarkupTest` with Fake_Providers and a Fake_Directory: a budget-only itinerary, a mixed itinerary, a full-service itinerary, a budget itinerary with a blocked origin (157.00), the same itinerary offered by two providers priced once, and unchanged outcomes. The existing `SearchFlights*` tests are updated for the new constructor argument.
- **Store:** a Testcontainers test that saves a set with itineraries at 5% and 12% and reads them back with the right `markupPercent` each, through the page and filter queries.
- **API:** an `FR` itinerary at 100.00 returns `price` 112.00 and the JSON has no markup field. The existing property test of the JSON field set keeps passing.
- **Integration with the mocks:** the live search test checks a route whose itinerary is flown by a budget carrier. The compose catalogue has a single itinerary, whose carrier is not known without reading the generator. Task 4.3 checks which carrier it uses and, if that is not a budget carrier, the live test uses a seeded stub provider instead, and the README demo explains how to see 12% (for example with `MOCK_MIN_ITINERARIES_PER_DAY` and `MOCK_MAX_ITINERARIES_PER_DAY` set to 20 so that the catalogue contains budget carriers).
- **Architecture:** `ArchitectureTest` runs unchanged.

## Correctness Properties

### Property 1: The budget markup is chosen if and only if a segment is budget

For any generated `ProviderOffer` and any generated carrier directory, `MarkupPolicy.markupFor(offer)` equals the budget markup when at least one segment's carrier code is classified `BUDGET`, and equals the standard markup otherwise. Unknown carriers count as not budget, and the order of the segments does not change the result.

**Validates: Requirements 3.1, 3.2, 3.3, 3.4, 3.5, 3.8**

### Property 2: The markup depends only on the carrier codes

For any generated pair of `ProviderOffer`s with the same sequence of carrier codes and otherwise independent flight numbers, airports, times, prices and providers, the policy returns equal markups.

**Validates: Requirements 3.6, 5.3**

### Property 3: The final price follows the markup and surcharge formula

For any generated base amount from 0.00 to 99,999.99, any standard and budget markup percents from 0 to 100 with up to two decimals, any surcharge from 0.00 to 1,000.00 and any carrier directory, the `finalPrice` of the itinerary priced through the policy equals `round_HALF_UP(base × (1 + applied percent / 100)) + surcharge`, computed independently with `BigDecimal`, and its `markupPercent` equals the applied percent, not the standard one. Itineraries with no budget segment have the same `finalPrice` as in spec 017.

**Validates: Requirements 4.1, 4.7, 4.8**

### Property 4: The use case prices every kept itinerary with the markup of its carriers

For any generated set of Fake_Providers with overlapping offers, and any Fake_Directory, `SearchFlights.search` returns `itineraries` equal to `select(valid offers)` priced with `PricedItinerary.of(offer, policy.markupFor(offer), surcharge)`, in the same order. Running the same case twice gives equal results.

**Validates: Requirements 5.1, 5.2, 5.3, 5.4**

### Property 5: The store keeps the applied markup of each offer

For any generated `PricedItinerary` values with mixed markup percents, saving them in one result set and reading them back returns itineraries with equal `markupPercent` and `finalPrice` each.

**Validates: Requirements 6.1, 6.2, 6.4**

### Property 6: The carrier file is accepted or rejected as a whole

For any generated carrier file, the loaded directory contains exactly the rows of the file when every row is valid and the codes are unique, and loading fails with a message naming the file and the line number of the first offending row otherwise.

**Validates: Requirements 1.2, 1.5, 1.6**
