# 0007. Itinerary validation rules and layover thresholds

- Status: Accepted
- Date: 2026-12-12
- Spec: 008_itinerary_validation

## Context

The mock providers deliberately emit impossible itineraries: a second leg that departs before the first arrives, a layover that is too short, a connection through two different airports. Until spec 008 the search returned them. The assignment asks the core domain to filter out dead legs and invalid connections. The decisions that need recording are:

- Which rules define an impossible itinerary (Requirements 1 and 2).
- Which default layover thresholds to use and why (Requirement 4, assumptions A-L3 and A-L4).
- At which step of the search validation runs, relative to the cheapest selection of spec 007 (Requirement 5).
- What is rejected when a rule is violated: a segment, an offer or a whole provider payload (assumption A-L8).
- Whether the thresholds are global or depend on the airline or airport (assumption A-L5).

Constraints that shape the choice:

- Times are UTC instants (A-08), so a layover is a plain difference of instants with no time zone or daylight saving adjustment.
- The itinerary key of [ADR 0006](0006-itinerary-identity-and-pricing.md) ignores the arrival time. Two providers can send the same key with different arrivals, and one of them can be impossible.
- A provider payload that cannot be parsed is already a provider failure (spec 002). This spec deals with offers that parse but cannot be flown.
- The domain stays free of frameworks ([ADR 0001](0001-backend-framework.md)). The thresholds are read and validated in infrastructure and passed to the domain at the composition root, like the markup.
- The mocks produce valid connections of 45 minutes to 6 hours and invalid short layovers of 5 to 29 minutes. The defaults must separate them.
- A rejection must be diagnosable from the logs, without changing the API.

## Options

### Rules and thresholds

#### Option A: six named rules, global layover thresholds of 30 minutes and 12 hours

- Description: Six separate rules, each with a stable `RuleName`, applied to every segment or every consecutive pair of an offer:
  - `ARRIVAL_NOT_AFTER_DEPARTURE`: a segment whose arrival is equal to or before its departure.
  - `SAME_ORIGIN_AND_DESTINATION`: a segment whose origin equals its destination.
  - `BROKEN_ROUTE`: a pair where the destination of the first segment differs from the origin of the second (same IATA code required).
  - `OVERLAPPING_SEGMENTS`: a pair with a negative layover.
  - `LAYOVER_TOO_SHORT`: a pair with a layover from zero up to, but not including, `validation.min-layover`.
  - `LAYOVER_TOO_LONG`: a pair with a layover above `validation.max-layover`.

  The layover is the departure of the second segment minus the arrival of the first. A layover equal to the minimum or the maximum is valid. Defaults are 30 minutes and 12 hours, both configurable and global to every airport and airline.
- Benefits: Each rule is testable on its own and gives the log a stable name. A negative layover (overlap) is told apart from a short one, so the cause is visible. The thresholds sit between the mock values (29 minutes invalid, 45 minutes valid, 6 hours valid) with margin on both sides. Configuration allows a change without code.
- Costs: A single global value is a business judgement, not a published minimum connection time. It accepts some connections that a real airline would refuse and refuses some it would sell.

#### Option B: one combined check with a single boolean result

- Description: One method that returns valid or invalid.
- Benefits: Less code.
- Costs: It hides which rule fired, so diagnosis and tests cannot name the cause.

### Why 30 minutes and 12 hours

- 30 minutes is the shortest layover the OTA accepts. It is below the 45 minutes the mocks use for valid connections and above the 29 minutes of their short-layover defect, so the mock data separates cleanly. It is small enough not to reject realistic same-terminal connections. It is a default to adjust, not a regulation.
- 12 hours is the longest layover the OTA sells as one itinerary. A longer wait is effectively an overnight stop, which this OTA does not offer as a single journey. It is above the 6 hours of the mocks' valid connections and well below the 13 to 24 hours of the new long-layover defect.
- Both values are configurable (`validation.min-layover`, `validation.max-layover`). A `min` of zero turns off the short-layover rule. Invalid settings stop the backend at startup, with a message naming the setting and the value.

### Where validation runs

#### Option C: validate each offer before the cheapest selection

- Description: `SearchFlights` passes each offer through the validator and gives only the valid ones to `CheapestOffers.select`, then prices the result with the markup.
- Benefits: An invalid offer can never win and can never hide a valid one. If provider A sends an impossible version of an itinerary at a lower price and provider B sends a valid version with the same key, the valid one still wins. The selection and pricing code of spec 007 stays unchanged.
- Costs: The validator runs for every offer received, including those that would lose the price comparison. The cost is a few comparisons per offer.

#### Option D: validate after the cheapest selection

- Description: Select the cheapest offer per key, then drop the ones that are invalid.
- Benefits: The validator runs once per itinerary, not once per offer.
- Costs: The key ignores arrival time, so an impossible offer can win on price and then be dropped, which removes the whole itinerary even though another provider offers a valid version. The result depends on which provider is cheaper. This loses correct itineraries, which is the wrong kind of error.

### Unit of rejection

#### Option E: reject the offer

- Description: One violated rule drops that offer. Segments are not repaired, shortened or reordered. The provider's other offers and its outcome are untouched.
- Benefits: Simple and predictable. A provider with one bad itinerary still contributes its valid ones, and its status stays `SUCCESS`.
- Costs: A repairable offer, such as one with a wrong arrival time, is lost.

#### Option F: reject the whole provider payload when any offer is invalid

- Description: Treat a payload with an invalid offer as a provider failure.
- Benefits: Strong signal that the provider data is unreliable.
- Costs: One impossible itinerary hides every valid offer of that provider. The mocks emit invalid itineraries in the same payload as valid ones by design, so a provider would often fail. It also mixes two concerns: a payload that cannot be parsed (spec 002, a provider failure) and an offer that parses but cannot be flown (a domain rule).

### Connection times

#### Option G: airline-specific or airport-specific minimum connection times

- Description: Use a table of minimum connection times per airport, terminal, airline, or domestic and international connection.
- Benefits: Close to how real systems work, which publish minimum connection times.
- Costs: It needs reference data that the assignment and the providers do not give. It adds configuration to maintain and test, and the mocks do not model airports or terminals, so nothing would exercise it. The assignment asks only for invalid connections to be filtered.

## Decision

Rules: **Option A**. The domain has six named rules. They all run on every offer, and the validator reports every violated rule once, in a fixed order, so the log and the tests see the full diagnosis. A zero layover counts as too short, and a negative layover as an overlap. A layover exactly equal to the minimum or the maximum is valid. Each consecutive pair is checked on its own, with no limit on the number of segments.

Thresholds: **30 minutes and 12 hours**, global and configurable, for the reasons above. The setting is read in infrastructure and the domain receives a `LayoverPolicy` that rejects a negative minimum, a non-positive maximum and a maximum shorter than the minimum.

Order: **Option C**. Validation runs on each offer before the cheapest selection. An invalid offer must never be a candidate, because the key does not include arrival time and a cheaper invalid offer could otherwise hide a valid one with the same key.

Unit of rejection: **Option E**. The offer is the unit. The provider payload is not rejected, and the provider outcome stays `SUCCESS`.

Connection times: **a global threshold** (rejecting Option G for now). The real minimum connection time is out of scope.

Diagnosis: a rejected offer is counted in one debug log entry per search, with the number of offers received, the number rejected and the number rejected per rule. The log has no prices. The API does not change.

## Consequences

- Positive: Impossible itineraries never reach the user, and an invalid offer cannot win on price or hide a valid itinerary.
- Positive: Each rule has a name, so tests, logs and later specs can refer to it. Adding a rule means adding one object and one `RuleName`.
- Positive: A provider with one bad offer keeps the rest of its offers and its `SUCCESS` status.
- Positive: The API, the search page and the spec 007 selection and pricing code do not change.
- Negative: The thresholds are a business judgement. Some connections real airlines accept (a 25 minute connection in one terminal) are refused, and some they refuse (a 40 minute international connection) are accepted.
- Negative: A change of airport inside one city is always `BROKEN_ROUTE`, however long the layover.
- Negative: The validator runs for each offer received, not once per itinerary.
- Negative: An offer that could be repaired (for example with a wrong arrival time) is dropped, not corrected.
- Risk: A setting outside the valid range prevents startup. This is intended, and the message names the setting and the value.
- Risk: The mock module restates the rules and thresholds in a test-side checker, because the modules are independent. A threshold changed in one place and not the other fails a test, which is the intended coupling.

### Revisit when

- The OTA sells real tickets and needs published minimum connection times by airport, terminal or airline. Then replace the global `LayoverPolicy` with a policy looked up by connection.
- Long stopovers or overnight stays become a product. Then raise the maximum or make it depend on the route.
- Rejected offers need to be seen by operators or in the API. Then persist the counts with the result set (spec 012) or expose a field in the contract.
- Providers send data that can be repaired safely, such as a known arrival time rounding. Then consider correcting instead of dropping.
- Providers report airports of one city as equivalent. Then relax `BROKEN_ROUTE` for a defined set of airports.

## Rejected alternatives

- Option B (one combined check): rejected. It hides which rule fired, so the log and the tests cannot name the cause.
- Option D (validate after the cheapest selection): rejected. A cheaper impossible offer can win and then be dropped, which removes an itinerary that another provider offers validly. The key ignores arrival time, so this can happen.
- Option F (reject the whole provider payload): rejected. One impossible offer would hide every valid offer of that provider, and it confuses a domain rule with a payload parsing failure that spec 002 already handles.
- Option G (airline-specific or airport-specific connection times): rejected for now. It needs reference data that nobody provides, adds configuration to maintain, and the mocks cannot exercise it. A global threshold meets the assignment.
