# Design Document

## Overview

Spec 008 adds domain validation to the search. `SearchFlights` still collects the offers of the providers that answered. It now passes each offer through an `ItineraryValidator`, keeps only the valid ones, and then runs the spec 007 steps unchanged: `CheapestOffers.select`, then pricing with the `Markup`. The HTTP response, its fields and the search page do not change. The only visible effect is that impossible itineraries are missing.

The validator applies six named rules. Two find dead legs (a segment that arrives at or before it departs, a segment whose origin equals its destination). Four find invalid connections (broken route, overlapping segments, layover too short, layover too long). The two layover thresholds come from configuration (`validation.min-layover`, default 30 minutes, and `validation.max-layover`, default 12 hours). The business rules behind them are the assumptions A-L1 to A-L9 in the requirements.

The mock service gets three new defect kinds so that every rule has an invalid itinerary to catch: long layover, arrival before departure, and same origin and destination.

## Key decisions

1. **Validate each offer before choosing the cheapest.** An invalid offer must never win and never hide a valid one. The itinerary key ignores the arrival time, so two providers can send the same key with a different arrival, one of them impossible. Validating first lets the valid one win even when the invalid one is cheaper. The alternative, validating after the selection, would drop the whole itinerary in that case. The ADR records both.
2. **The offer is the unit of rejection (A-L8).** One violated rule drops that offer. Segments are not repaired and the provider payload is not rejected. Spec 002 already fails a payload that cannot be parsed. This spec deals with offers that parse but cannot be flown.
3. **Rules are separate, named objects.** `ValidationRule` is a small interface with a `RuleName name()` and a `boolean isViolatedBy(ProviderOffer)`. `ValidationRules` holds one factory method per rule. This keeps each rule testable on its own and gives the log and the tests a stable name. The alternative, one method with all checks, would hide which rule fired.
4. **All rules run, and all violations are reported.** The validator does not stop at the first violation. This costs a few comparisons per offer and makes the diagnosis log and the tests complete (requirements 3.1, 3.7, 6.2).
5. **A zero layover is a short layover, a negative layover is an overlap (A-L2, A-L3).** The two causes have different meaning in the log. `OVERLAPPING_SEGMENTS` fires only below zero. `LAYOVER_TOO_SHORT` fires from zero up to, but not including, `min`. With `min` set to zero, nothing is too short.
6. **Thresholds live in a domain value, the setting lives in infrastructure.** `LayoverPolicy(Duration min, Duration max)` rejects a negative `min`, a non-positive `max` and `max < min`. `ValidationProperties` binds the two settings and `SearchConfiguration` builds the `LayoverPolicy`, failing with an `IllegalStateException` that names the settings and the values. This follows the `pricing.markup-percent` and `search.provider-timeout` pattern.
7. **Diagnosis is a debug log line, not an API field.** Counts are not user data and the roadmap allows "logged or exposed". The log is enough to tell a missing itinerary from a provider problem. A later spec can persist the counts with the result set.
8. **Defect kinds are appended to the mock.** `Defect` keeps its three values in the same order and gains three at the end. Invalid itineraries are built after the valid ones, so the draws of the existing defects do not move. The daily counts change, because six invalid itineraries are reserved instead of three, so the generated catalogue differs from spec 007 for days of 10 or more itineraries. Days below 10 are unchanged. The compose stack uses one itinerary a day, so it has no invalid itinerary, and the live demo needs a larger volume to show validation (documented as an override).
9. **The mock and the backend stay independent modules.** The mock does not import the backend validator. Its tests use a small test-side checker that restates the rules and the default thresholds from the requirements. A change to a threshold in one place and not the other fails a test, which is the intended coupling.

## Architecture

```mermaid
flowchart LR
  subgraph domain
    UC[SearchFlights]
    V[ItineraryValidator]
    R[ValidationRule / ValidationRules]
    N[RuleName]
    LP[LayoverPolicy]
    C[CheapestOffers]
    M[Markup]
  end
  subgraph infrastructure
    VP[ValidationProperties]
    CFG[SearchConfiguration]
    YML[application.yml]
  end
  YML --> VP
  VP -->|validation.min-layover / max-layover| CFG
  CFG -->|builds LayoverPolicy, ItineraryValidator, SearchFlights| UC
  UC -->|each offer| V
  V --> R
  V --> LP
  R --> N
  UC -->|valid offers| C
  C -->|cheapest offers| M
```

```mermaid
sequenceDiagram
  participant C as ItinerariesController
  participant S as SearchFlights
  participant P as Providers
  participant V as ItineraryValidator
  participant X as CheapestOffers
  C->>S: search(flightSearch)
  S->>P: concurrent calls, shared deadline (unchanged)
  P-->>S: offers of healthy providers + outcomes
  S->>V: violations(offer) for each offer
  V-->>S: list of RuleName (empty means valid)
  S->>X: select(valid offers)
  X-->>S: one offer per ItineraryKey
  S->>S: price each offer with Markup
  S->>S: debug log: received, rejected, rejected per rule
  S-->>C: AggregatedResult(pricedItineraries, outcomes)
```

## Components and Interfaces

### Domain (`com.ota.domain`)

| Type | Shape | Notes |
|---|---|---|
| `RuleName` | `enum RuleName { ARRIVAL_NOT_AFTER_DEPARTURE, SAME_ORIGIN_AND_DESTINATION, BROKEN_ROUTE, OVERLAPPING_SEGMENTS, LAYOVER_TOO_SHORT, LAYOVER_TOO_LONG }` | The declaration order is the fixed report order (requirement 3.1). |
| `ValidationRule` | `interface ValidationRule { RuleName name(); boolean isViolatedBy(ProviderOffer offer); }` | One implementation per rule. No framework types. |
| `ValidationRules` | `static ValidationRule arrivalNotAfterDeparture()`, `sameOriginAndDestination()`, `brokenRoute()`, `overlappingSegments()`, `layoverTooShort(Duration min)`, `layoverTooLong(Duration max)`; `static List<ValidationRule> standard(LayoverPolicy policy)` | Final utility class. Each rule checks every segment or every consecutive pair with a stream over indexes. A one-segment offer has no pairs. |
| `LayoverPolicy` | `record LayoverPolicy(Duration min, Duration max)`; `static LayoverPolicy defaults()` | Rejects null, a negative `min`, a zero or negative `max`, and `max < min` with `IllegalArgumentException`. Defaults are 30 minutes and 12 hours. |
| `ItineraryValidator` | `ItineraryValidator(List<ValidationRule> rules)`; `static ItineraryValidator standard(LayoverPolicy policy)`; `List<RuleName> violations(ProviderOffer offer)`; `boolean isValid(ProviderOffer offer)` | `violations` runs every rule, returns the names in `RuleName` order without duplicates, and never changes the offer. `isValid` is `violations(offer).isEmpty()`. Rejects a null or empty rule list, a null element and a duplicate `RuleName`. |
| `SearchFlights` | `SearchFlights(List<FlightProvider>, ExecutorService, Duration, Markup, ItineraryValidator)` | Rejects a null validator. After the per-provider loop it partitions offers into valid and rejected, selects the cheapest among the valid ones, prices them, logs once and returns. The concurrency, deadline and outcome code is untouched. |

The layover of a pair is `Duration.between(first.arrival(), second.departure())`. The rules compare it with `compareTo`, so equal values sit on the valid side of `min` and `max` (A-L3, A-L4).

| Rule | Violated when, for any segment or consecutive pair |
|---|---|
| `ARRIVAL_NOT_AFTER_DEPARTURE` | `!arrival.isAfter(departure)` |
| `SAME_ORIGIN_AND_DESTINATION` | `origin.equals(destination)` |
| `BROKEN_ROUTE` | `first.destination() != second.origin()` |
| `OVERLAPPING_SEGMENTS` | layover is negative |
| `LAYOVER_TOO_SHORT` | layover is zero or positive and below `min` |
| `LAYOVER_TOO_LONG` | layover is above `max` |

A pair whose airports differ is reported as `BROKEN_ROUTE` and its time rules are still evaluated (decision 4), because a layover is defined by times only.

### Search step in `SearchFlights`

```java
List<ProviderOffer> valid = new ArrayList<>();
Map<RuleName, Long> perRule = new EnumMap<>(RuleName.class);
long rejected = 0;
for (ProviderOffer offer : offers) {
    List<RuleName> violations = validator.violations(offer);
    if (violations.isEmpty()) {
        valid.add(offer);
    } else {
        rejected++;
        violations.forEach(rule -> perRule.merge(rule, 1L, Long::sum));
    }
}
List<PricedItinerary> itineraries = CheapestOffers.select(valid).stream()
        .map(offer -> PricedItinerary.of(offer, markup))
        .toList();
LOG.log(DEBUG, "Search %s: received %d offers, rejected %d invalid %s, dropped %d duplicates"
        .formatted(search, offers.size(), rejected, perRule, valid.size() - itineraries.size()));
```

The plain loop is kept on purpose: it builds two outputs in one pass. The final code may use `Collectors.partitioningBy` and `groupingBy` if that reads better. The log carries counts only (requirement 6.4). A rejected count of zero prints as `rejected 0 invalid {}`.

### Infrastructure (`com.ota.infrastructure.search`)

| Type | Shape | Notes |
|---|---|---|
| `ValidationProperties` | `@ConfigurationProperties("validation") record ValidationProperties(@DefaultValue("PT30M") Duration minLayover, @DefaultValue("PT12H") Duration maxLayover)` | A value that is not an ISO-8601 duration fails in Spring binding, whose message names the property and the value (requirement 4.5, 4.6). |
| `SearchConfiguration` | adds `ValidationProperties` to `@EnableConfigurationProperties`; `static LayoverPolicy layoverPolicy(Duration min, Duration max)`; passes `ItineraryValidator.standard(policy)` to `SearchFlights` | Wraps the `LayoverPolicy` constructor failure in an `IllegalStateException` that names `validation.min-layover` or `validation.max-layover` and the rejected values, and both settings for an inverted pair. |
| `application.yml` | `validation.min-layover: ${VALIDATION_MIN_LAYOVER:PT30M}`, `validation.max-layover: ${VALIDATION_MAX_LAYOVER:PT12H}` | Same pattern as `pricing.markup-percent`. `docker-compose.yml` is not changed (requirement 4.10). |

The web layer is not changed. `AggregatedResult` keeps its shape, so `OfferDto`, the controller and the frontend need no edit.

### Mock (`com.ota.mock.domain`)

| Type | Change |
|---|---|
| `Defect` | `NONE, SECOND_LEG_BEFORE_FIRST_ARRIVAL, SHORT_LAYOVER, AIRPORT_MISMATCH` plus `LONG_LAYOVER, ARRIVAL_BEFORE_DEPARTURE, SAME_ORIGIN_AND_DESTINATION`. |
| `CatalogueGenerator` | `DEFECTS` lists all six invalid kinds, so a day of 10 or more gets six invalid itineraries. `invalidItinerary` builds each from a random valid first flight (`Flight` first) and a hand-made second segment: |

| Defect | Second segment |
|---|---|
| `SECOND_LEG_BEFORE_FIRST_ARRIVAL` | as before: departs 10 to 50 minutes before the first arrives |
| `SHORT_LAYOVER` | as before: departs 5 to 29 minutes after the first arrives |
| `AIRPORT_MISMATCH` | as before: leaves from another airport after 60 to 180 minutes |
| `LONG_LAYOVER` | departs 13 to 24 hours after the first arrives, from the hub |
| `ARRIVAL_BEFORE_DEPARTURE` | leaves the hub after 60 to 180 minutes, with a negative duration of 10 to 59 minutes |
| `SAME_ORIGIN_AND_DESTINATION` | leaves the hub after 60 to 180 minutes and lands at the hub |

The count of reserved itineraries is `DEFECTS.size()` (six). With the minimum coverage count of 10, the day keeps two connecting and two direct itineraries (`10 - 6 - 2`), so the existing coverage guarantees still hold. Each new defect breaks only its own rule when its time and airport values are as listed, which keeps the diagnosis in the tests exact. The mock's `Segment` record and the three writers do not validate times or airports, so the new shapes need no change there. The itinerary date (`departureDate`) comes from the first segment, so a second segment that lands on the next day does not move the itinerary out of its catalogue day. The implementation task confirms this against the generator and search code before relying on it.

### Frontend

No change (requirement 7.5).

## Data Models

No new persistent data and no API change. The new domain values are `RuleName`, `ValidationRule`, `LayoverPolicy` and the validator's `List<RuleName>` result. `AggregatedResult`, `PricedItinerary` and `ProviderOffer` keep their shape.

| Setting | Env var | Default | Rule |
|---|---|---|---|
| `validation.min-layover` | `VALIDATION_MIN_LAYOVER` | `PT30M` | zero or more, ISO-8601 duration |
| `validation.max-layover` | `VALIDATION_MAX_LAYOVER` | `PT12H` | more than zero and not shorter than the minimum |

## Error Handling

- **Invalid setting:** the backend fails at startup. A non-duration value fails in Spring binding. A negative `min`, a non-positive `max` and an inverted pair fail in `SearchConfiguration` with a message that names the setting and the rejected value.
- **Invalid offer:** never an error. It is dropped, counted and logged, and its provider stays `SUCCESS` (requirement 5.6).
- **Provider failure or timeout:** unchanged. Offers of a failed provider never exist, so the validator never sees them (requirement 5.8).
- **Null offers or rules:** `ItineraryValidator` and `LayoverPolicy` reject nulls with `IllegalArgumentException`, like the other domain types.
- **Offer with segment times that cannot be compared:** not possible. `FlightSegment` already requires non-null instants and airport codes.

## Testing Strategy

Property tests follow the existing pattern in the repository: JUnit 5 `@ParameterizedTest` over a range of seeds with a seeded `SplittableRandom` generator (at least 100 cases, 150 in the existing tests), a `@DisplayName` of the form `Feature: 008_itinerary_validation, Property N: ...` and a `**Validates: Requirements X.Y**` comment. No new library is added. Example tests cover the boundaries, the setting failures, the log and the API. Integration tests use `FakeFlightProvider`.

| Area | Test type |
|---|---|
| Each rule, with violating and non-violating cases | Unit |
| Boundaries: layover `min - 1 min`, `min`, `max`, `max + 1 min`, zero layover, arrival equal to departure, `min` of zero | Unit (edge cases) |
| Validator and search properties | Property (P1 to P6 below) |
| Valid, rejected and mixed offers through `SearchFlights`, including a same-key valid and invalid pair and an all-rejected search | Integration with fake providers |
| Debug log counts, multi-rule offer, zero rejected, no prices | Unit with a log handler |
| `validation.*` defaults, valid values, invalid values, inverted pair | Spring context tests (`SearchWiringTest` pattern) |
| Rejected offers absent and response shape unchanged | API wiring test (`ItinerariesWiringTest` pattern) with fake providers |
| Mock defect kinds, coverage, determinism, layover ranges | Property (P7, P8) and unit in the mock module |
| Domain has no framework dependency | Existing ArchUnit test |
| Compose with a larger volume | Manual check documented in `SOLUTION.md`: set `MOCK_MIN_ITINERARIES_PER_DAY` and `MOCK_MAX_ITINERARIES_PER_DAY` to 10 or more and observe fewer itineraries than the mock holds |

The generator for backend properties builds a valid offer of 1 to 4 segments: each leg lasts 1 to 10 hours, each layover lies between `min` and `max` of a randomly drawn policy (including `min` of zero), and the airports chain. A "break exactly one condition" step then changes one randomly chosen segment or pair to violate one randomly chosen rule. The expected rule name for a break is known from the step, which is the oracle.

## Correctness Properties

*A property is a characteristic that should hold for every valid execution of the system. Properties connect the requirements to automated checks that run over many generated inputs.*

### Property 1: Valid offers have no violations

*For any* `LayoverPolicy` and any `ProviderOffer` built so that every segment arrives after it departs, has different origin and destination, and every consecutive pair chains the airports with a layover from `min` to `max` inclusive (including offers of one segment), `violations` SHALL be empty and `isValid` SHALL be true.

**Validates: Requirements 1.3, 1.5, 2.2, 2.4, 2.10, 3.2**

### Property 2: Breaking one condition reports the matching rule

*For any* valid offer, `LayoverPolicy` and any one chosen break (a segment arriving at or before its departure, a segment landing where it starts, a pair with different airports, a pair with a negative layover, a pair with a layover from zero to below `min`, or a pair with a layover above `max`) applied to any one segment or pair, `violations` SHALL contain the rule name that corresponds to the break.

**Validates: Requirements 1.1, 1.4, 1.6, 2.1, 2.3, 2.5, 2.7, 2.9**

### Property 3: The report equals a reference model

*For any* offer, valid or broken in several ways, and any `LayoverPolicy`, `violations` SHALL equal the list produced by an independent reference model that applies the six rules to every segment and pair, with each violated rule name exactly once in `RuleName` declaration order, and `isValid` SHALL be true if and only if that list is empty.

**Validates: Requirements 3.1, 3.2, 3.7**

### Property 4: The verdict depends only on segments and thresholds

*For any* offer and policy, validating the offer twice SHALL give equal results, and replacing the price, the provider, the offer id or the carrier names of the offer SHALL NOT change the result.

**Validates: Requirements 3.3, 3.5**

### Property 5: Search keeps exactly the valid offers

*For any* set of Fake_Providers that return a mix of valid and invalid offers (with overlapping itinerary keys, and with prices in which the invalid offer is the cheapest), the `AggregatedResult` itineraries of `SearchFlights.search` SHALL equal the result of the same search over only the valid offers, so that no itinerary comes from a rejected offer, a valid offer wins over a cheaper invalid offer with the same key, and a set of only valid offers gives the result of spec 007.

**Validates: Requirements 5.1, 5.2, 5.3, 5.5**

### Property 6: Repeated search is deterministic

*For any* set of Fake_Providers with the same data, running `SearchFlights.search` twice SHALL give equal itineraries in the same order.

**Validates: Requirements 5.7**

### Property 7: The mock covers each defect kind from ten itineraries a day

*For any* seed and any daily count of 10 or more, every day of the generated catalogue SHALL contain at least one itinerary of each of the six invalid `Defect` kinds, and *for any* seed and any daily count below 10, the day SHALL contain no invalid itinerary.

**Validates: Requirements 8.3, 8.4**

### Property 8: Mock itineraries match their defect kind

*For any* seed and any daily count of 10 or more, a test-side checker that applies the six rules with the default 30 minute and 12 hour thresholds SHALL report the rule that corresponds to the `Defect` kind for every invalid itinerary, SHALL report no rule for every itinerary with `Defect.NONE`, SHALL find a layover from 45 minutes to 6 hours in every valid connecting itinerary, and every invalid itinerary SHALL be offered by at least one provider.

**Validates: Requirements 8.5, 8.6, 8.7, 8.9**

The determinism of the catalogue across containers (requirement 8.8) is covered by the existing determinism properties, which keep running over the extended defect list.

## Requirement coverage

Every requirement is covered by a property (above) or by the example, integration and review checks in the testing strategy: requirements 4 and 7 by wiring and API tests, requirement 6 by the log tests, requirement 9 by the architecture test, requirements 10 and 11 by the test suite and documents this spec delivers, and requirement 8.1, 8.2 by the mock tests.
