# Design Document

## Overview

Spec 007 adds three domain rules to the search: itinerary identity, cheapest-offer selection and the OTA markup. `SearchFlights` collects the healthy providers' offers exactly as in spec 003, reduces them to one offer per `ItineraryKey` with `CheapestOffers.select`, and prices each survivor with a `Markup`. The result is a list of `PricedItinerary` values instead of a list of `ProviderOffer`s.

The HTTP response keeps its flat `offers` list and its field names. Each offer is the winning provider offer, its `price` is the final price, and it gains an `itineraryId`. The base price and the markup stay in the domain. The page needs one new type field and a stricter guard, and nothing else.

## Architecture

```mermaid
flowchart LR
  subgraph domain
    UC[SearchFlights]
    K[ItineraryKey]
    C[CheapestOffers]
    M[Markup]
    PI[PricedItinerary]
    R[AggregatedResult]
  end
  subgraph infrastructure
    CFG[SearchConfiguration]
    PP[PricingProperties]
    DTO[SearchResponse / OfferDto]
  end
  PP -->|pricing.markup-percent| CFG
  CFG -->|constructs Markup, SearchFlights| UC
  UC -->|healthy offers| C
  C -->|uses| K
  UC -->|cheapest offers| PI
  PI -->|uses| M
  UC --> R
  R --> DTO
```

```mermaid
sequenceDiagram
  participant C as ItinerariesController
  participant S as SearchFlights
  participant P as Providers
  participant X as CheapestOffers
  participant M as Markup
  C->>S: search(flightSearch)
  S->>P: concurrent calls, shared deadline (unchanged)
  P-->>S: offers of healthy providers + outcomes
  S->>X: select(offers)
  X-->>S: one offer per ItineraryKey, first-appearance order
  S->>M: PricedItinerary.of(offer, markup) for each
  S->>S: debug log: received N, dropped N - kept
  S-->>C: AggregatedResult(pricedItineraries, outcomes)
  C-->>C: OfferDto per PricedItinerary (price = final, itineraryId)
```

## Key decisions

1. **Keep only the cheapest offer; do not group.** The assignment defines dedup as reducing identical itineraries to the cheapest option. A grouped `offers` list per itinerary (the discarded first attempt) would change the API twice and expose data no requirement uses. The ADR records both options.
2. **The identity key is reused from the first attempt, with an injective text form.** `ItineraryKey` holds one `SegmentKey(carrierCode, flightNumber, origin, destination, departure)` per segment, in travel order. Record equality gives the identity. The text form (`Itinerary_Id`) joins fields with `|` and segments with `>`, for example `IB|IB3201|LIS|MAD|2026-01-01T07:00:00Z>IB|IB3202|MAD|FCO|2026-01-01T11:30:00Z`. Flight numbers come from provider payloads (Gamma's are percent-decoded), so they could in principle contain a delimiter. The text form percent-encodes `%`, `|` and `>` inside each field, so different keys can never produce the same text (requirement 1.10).
3. **Normalisation stays where it already is.** `FlightSegment` trims and upper-cases carrier code, origin and destination. `SegmentKey` also trims and upper-cases the flight number, because `FlightSegment` does not. Instants are already UTC points in time (A-08). No other normalisation is added.
4. **Selection is a pure static function over a `LinkedHashMap`.** `CheapestOffers.select(List<ProviderOffer>)` walks the input once and keeps, per key, the better of the current and the new offer. A `LinkedHashMap` keeps the first-appearance order of keys (requirement 2.7) whichever offer finally wins. "Better" is a single comparator: lower `price.amount`, then lower `ProviderId` ordinal, and on a full tie the incumbent stays (first seen wins). The order of the `ProviderId` enum is `ALPHA, BETA, GAMMA`, which is the Provider_Order. The tie-break therefore does not depend on the order of the provider list or on which call finished first.
5. **Prices are compared by amount only.** All prices are euros by project assumption, and spec 004 already states that the API does not validate currencies. The comparator does not look at the currency. The ADR and `SOLUTION.md` note the trigger to revisit this: a provider that sends another currency.
6. **`Markup` is a domain value object, and the setting lives in infrastructure.** `Markup(BigDecimal percent)` rejects null, negative and >100 values with `IllegalArgumentException`, and `Money applyTo(Money base)` computes `base × (1 + percent / 100)` with `RoundingMode.HALF_UP` to scale 2. `PricingProperties` binds `pricing.markup-percent` (default `5`). `SearchConfiguration` validates it and builds the `Markup`, failing with an `IllegalStateException` that names the setting and the value. This follows the existing `search.provider-timeout` pattern. A non-numeric value fails in Spring binding, whose message already names the property and the value.
7. **`PricedItinerary` is the domain result.** `record PricedItinerary(String itineraryId, ProviderOffer offer, Money basePrice, BigDecimal markupPercent, Money finalPrice)` with a factory `of(ProviderOffer, Markup)`. It keeps the provenance that spec 012 will persist (requirement 4). The constructor checks that `basePrice` equals `offer.price()`.
8. **`SearchFlights` gets a `Markup` constructor argument and one extra step.** The concurrency, deadline and outcome code from spec 003 is untouched. The step after the per-provider loop is `select`, then price, then log, then return.
9. **The API changes only additively, plus the meaning of `price`.** `OfferDto` gains `itineraryId` and is built from a `PricedItinerary`. `price` is the final price. No `basePrice` or `markupPercent` field exists, so the margin cannot leak.
10. **The frontend uses `itineraryId` as the row key and checks it in the guard.** The guard checks the fields the page reads (A-36). Now that the page reads `itineraryId` as the React key, the guard requires it to be a string. The columns, the empty-state rules and the warning are unchanged.

## Components and Interfaces

### Domain (`com.ota.domain`)

| Type | Shape | Notes |
|---|---|---|
| `ItineraryKey` | `record ItineraryKey(List<SegmentKey> segments)`; `static of(ProviderOffer)`; `String asText()` | Reused from the stash. Delimiters changed to `\|` and `>`, and per-field percent-encoding of `%`, `\|`, `>` added. `SegmentKey` is a private nested record. |
| `CheapestOffers` | `static List<ProviderOffer> select(List<ProviderOffer> offers)` | Final utility class. Rejects a null list or null elements. Returns an unmodifiable list. |
| `Markup` | `record Markup(BigDecimal percent)`; `Money applyTo(Money base)` | `0 ≤ percent ≤ 100`. HALF_UP, scale 2, currency of `base`. |
| `PricedItinerary` | `record PricedItinerary(String itineraryId, ProviderOffer offer, Money basePrice, BigDecimal markupPercent, Money finalPrice)`; `static of(ProviderOffer, Markup)` | Rejects nulls and a `basePrice` different from `offer.price()`. |
| `AggregatedResult` | `record AggregatedResult(List<PricedItinerary> itineraries, List<ProviderOutcome> outcomes)` | `offers` renamed to `itineraries`. Same null and copy checks. |
| `SearchFlights` | `SearchFlights(List<FlightProvider>, ExecutorService, Duration, Markup)` | Rejects a null `Markup`. After the loop: `select`, `PricedItinerary.of`, then one `DEBUG` log: `"Search %s: received %d offers, dropped %d duplicates"`. |

```java
// CheapestOffers.select, core
Map<ItineraryKey, ProviderOffer> kept = new LinkedHashMap<>();
offers.forEach(offer -> kept.merge(ItineraryKey.of(offer), offer,
        (incumbent, challenger) -> BETTER.compare(challenger, incumbent) < 0 ? challenger : incumbent));
return List.copyOf(kept.values());

private static final Comparator<ProviderOffer> BETTER =
        Comparator.comparing((ProviderOffer o) -> o.price().amount())
                  .thenComparing(ProviderOffer::provider);   // enum order = ALPHA, BETA, GAMMA
```

`LinkedHashMap.merge` keeps the insertion position of the key when the value is replaced, so the result order is the first appearance of each key. A challenger only replaces the incumbent when it is strictly better, so on a full tie the first one seen stays.

### Infrastructure

| Type | Change |
|---|---|
| `PricingProperties` (new, `com.ota.infrastructure.search`) | `@ConfigurationProperties("pricing") record PricingProperties(@DefaultValue("5") BigDecimal markupPercent)` |
| `SearchConfiguration` | Enables `PricingProperties`. A new `static Markup markup(BigDecimal)` translates a null, a negative value or a value over 100 into `IllegalStateException("pricing.markup-percent must be between 0 and 100 but was '...'")`. It passes the `Markup` to `SearchFlights`. |
| `application.yml` | `pricing.markup-percent: ${PRICING_MARKUP_PERCENT:5}` |
| `OfferDto` | `record OfferDto(String provider, String offerId, String itineraryId, PriceDto price, List<SegmentDto> segments)`; `static from(PricedItinerary)`, which uses `finalPrice` for `price`. |
| `SearchResponse` | `from(AggregatedResult)` maps `itineraries()` with `OfferDto::from`. The field name `offers` is unchanged. |
| `ItinerariesController`, `SearchRequestParser`, error handling | Unchanged. |

### Frontend (`frontend/src`)

| File | Change |
|---|---|
| `api/searchTypes.ts` | `Offer` gains `itineraryId: string`. |
| `api/searchApi.ts` | `isOffer` also requires `isString(value.itineraryId)`. |
| `ResultsTable.tsx` | Row `key` becomes `offer.itineraryId`. The columns are unchanged and the price is shown as received. |
| `ResultsView.tsx` | Unchanged. |

## Data Models

```mermaid
classDiagram
  class ItineraryKey {
    +List~SegmentKey~ segments
    +of(ProviderOffer) ItineraryKey
    +asText() String
  }
  class Markup {
    +BigDecimal percent
    +applyTo(Money) Money
  }
  class PricedItinerary {
    +String itineraryId
    +ProviderOffer offer
    +Money basePrice
    +BigDecimal markupPercent
    +Money finalPrice
    +of(ProviderOffer, Markup) PricedItinerary
  }
  class AggregatedResult {
    +List~PricedItinerary~ itineraries
    +List~ProviderOutcome~ outcomes
  }
  AggregatedResult "1" --> "0..*" PricedItinerary
  PricedItinerary "1" --> "1" ProviderOffer
  PricedItinerary ..> ItineraryKey : itineraryId = key.asText()
  PricedItinerary ..> Markup : finalPrice = markup.applyTo(basePrice)
```

API offer (one per itinerary):

```json
{
  "provider": "BETA",
  "offerId": "BETA-D20260101-I0007",
  "itineraryId": "IB|IB3201|LIS|MAD|2026-01-01T07:00:00Z>IB|IB3202|MAD|FCO|2026-01-01T11:30:00Z",
  "price": { "amount": 235.90, "currency": "EUR" },
  "segments": [ "... unchanged ..." ]
}
```

## Error Handling

- **Invalid markup setting.** A negative value, a value over 100 or an empty value fails `SearchConfiguration` with an `IllegalStateException` naming `pricing.markup-percent` and the value, so the context does not start. A non-numeric value fails in Spring binding, whose message names the property and the value. This matches how `search.provider-timeout` already fails (A-19).
- **Domain invariants.** `Markup`, `PricedItinerary`, `CheapestOffers` and `ItineraryKey` reject null or inconsistent input with `IllegalArgumentException`, the convention of `ProviderOffer` and `AggregatedResult`. `SearchFlights` only passes them validated domain objects, so they do not fail in normal operation.
- **No new runtime failure mode.** Selection and pricing are pure computations on validated values. Provider failures keep the spec 003 handling, and the API error format is unchanged.

## Testing Strategy

Property tests follow the project convention: seeded JUnit `@ParameterizedTest`s, at least 100 seeds, the existing `OfferGenerator` (in test scope, extended with a collision-heavy mode that clones itineraries across providers with random and tied prices), and no new dependency. Each test is tagged `Feature: 007_cheapest_itinerary_with_markup, Property N: ...`.

The other tests are:

- **Examples (unit):**
  - `ItineraryKeySameInstantTest`: requirement 1.7.
  - `CheapestOffersTest`: same itinerary from two providers, different departures, a connecting itinerary, a tie across providers, a tie within one provider, and empty input. Requirements 2.2, 2.3 and 2.9.
  - `MarkupTest`: 100 → 105.00, 224.67 → 235.90, 10% and 0%, and rejected percents. Requirements 3.4 to 3.7.
  - `PricedItineraryTest`: requirements 4.1 to 4.3.
- **Use case:** `SearchFlightsPricingTest` covers a failed provider, all providers failing, and the debug log record. Requirements 5.3, 5.4 and 5.6. The existing spec 003 property and example tests are updated for the new constructor and `itineraries()`. Their outcome assertions stay the same (requirement 5.2).
- **Configuration:** a `SearchWiringTest` extension covers the default 5, a configured 10, and startup failure for `-1`, `100.01` and `abc`. Requirements 3.3, 3.6 and 3.8.
- **API:** the `ItinerariesControllerTest` example of Alpha at 100 and Beta at 120 returns one Alpha offer at 105.00. It also checks the JSON field set and the empty result. Requirements 6.1, 6.7 and 6.8. The existing request, error and status tests run unchanged (requirement 6.9). The live tests (`LiveItinerariesApiTest`, `LiveSearchFlightsTest`) now expect one offer per itinerary for the Known_Route.
- **Frontend:** `searchApi.test.ts` accepts a body with `itineraryId` and rejects a body without it. `SearchPage.test.tsx` checks that rows show the returned price, the warning and "No results". Requirements 7.1 to 7.5.
- **Architecture:** `ArchitectureTest` runs unchanged (requirements 8.1 and 8.2).

## Correctness Properties

### Property 1: The key ignores every non-key field

For any generated `ProviderOffer`, and any second offer with the same Key_Fields in each segment position but independently random price, `ProviderId`, offer id, carrier name and arrival instant, `ItineraryKey.of` gives equal keys and equal `asText()`. Keying the same offer twice also gives equal keys.

**Validates: Requirements 1.1, 1.2, 1.5, 1.9, 1.10**

### Property 2: Any Key_Field change changes the key and its text

For any generated `ProviderOffer` and any single change of one segment's carrier code, flight number, origin, destination or departure instant to a different valid value, the key and `asText()` differ from the original. Flight numbers in this property include the characters `|`, `>` and `%`.

**Validates: Requirements 1.3, 1.6, 1.10**

### Property 3: Segment order is part of the identity

For any generated `ProviderOffer` with two or more segments and any non-identity permutation of those segments, the permuted offer's key differs from the original.

**Validates: Requirements 1.4**

### Property 4: Code case and padding do not affect the key

For any generated `ProviderOffer`, rebuilding its segments from carrier codes, flight numbers, origins and destinations with random letter case and leading or trailing whitespace gives a key equal to the original.

**Validates: Requirements 1.8**

### Property 5: Selection keeps exactly the cheapest offer per key

For any generated list of `ProviderOffer`s with frequent key collisions and price ties, `CheapestOffers.select` returns a list where:
- (a) the keys are exactly the distinct keys of the input, each once, in order of first appearance;
- (b) every element is an input element, the same instance;
- (c) for each key, the element has the minimum amount among that key's input offers;
- (d) among the offers at that minimum, it has the smallest `ProviderId`;
- (e) among those, it appears first in the input.

**Validates: Requirements 2.1, 2.2, 2.3, 2.4, 2.5, 2.6, 2.7**

### Property 6: Selection is deterministic and idempotent

For any generated list of `ProviderOffer`s, `select(x)` equals `select(x)` called again, and `select(select(x))` equals `select(x)`.

**Validates: Requirements 2.5, 2.8**

### Property 7: The final price follows the markup formula

For any generated base amount from 0.00 to 99,999.99 and any markup percent from 0 to 100 with up to two decimals, `Markup.applyTo` returns:
- an amount equal to `base × (1 + percent / 100)` rounded HALF_UP to scale 2, computed independently with `BigDecimal`;
- the same currency as the base;
- an amount of at least the base;
- exactly the base when the percent is 0.

**Validates: Requirements 3.1, 3.2, 3.7**

### Property 8: The use case prices the cheapest offers of the healthy providers

For any generated set of Fake_Providers (overlapping offers, random delays, some failing) and any markup, `SearchFlights.search` returns `itineraries` equal to `select(offers of the providers that answered, in configured order)`, each priced with `PricedItinerary.of(offer, markup)`. Every `basePrice` equals its offer's price. Running the same case twice gives equal results.

**Validates: Requirements 4.3, 5.1, 5.3, 5.5**

### Property 9: The API maps each priced itinerary to one offer without exposing the margin

For any generated `AggregatedResult`, the serialised `SearchResponse` has one element in `offers` per `PricedItinerary`, in order. Each element's `provider`, `offerId` and `segments` come from the winning offer, its `price` is the `finalPrice`, and its `itineraryId` is the `itineraryId`. Its field set is exactly `provider`, `offerId`, `itineraryId`, `price` and `segments`.

**Validates: Requirements 6.2, 6.3, 6.4, 6.5, 6.6**
