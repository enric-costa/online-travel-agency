# 0006. Itinerary identity, cheapest offer and markup

- Status: Accepted
- Date: 2026-12-12
- Spec: 007_cheapest_itinerary_with_markup

## Context

Spec 007 makes every itinerary appear once, at the cheapest provider price plus the OTA markup. Until now the search returned one offer per provider, so an itinerary sold by Alpha, Beta and Gamma was listed three times at three prices. The assignment asks the core domain to identify identical itineraries (same airline, flight numbers, connections and departure times), select the cheapest option and apply a default 5% operational markup. The decisions that need recording are:

- Which fields define "the same itinerary" (Requirement 1).
- What to do with the duplicates: keep every offer under one itinerary, or keep only the cheapest (Requirement 2).
- How to break ties, how to round the marked-up price and which markup values are valid (Requirements 2 and 3).
- Whether the API exposes the base price or the markup (Requirement 6.6).
- Which currency assumptions the comparison relies on.

Constraints that shape the choice:

- Identity must be deterministic and independent of provider formatting. Times are UTC instants (A-08), and a shared itinerary has identical segment data in every provider (A-09).
- `FlightSegment` already trims and upper-cases carrier code, origin and destination. It does not normalise the flight number.
- The domain stays free of frameworks ([ADR 0001](0001-backend-framework.md)). The markup setting is read and validated in infrastructure and passed to the domain at the composition root.
- All prices are euros by project assumption, and no currency conversion or validation exists (spec 004).
- Spec 013 will persist how each final price was obtained, so the domain result must keep the provenance.

## Options

### Itinerary identity (Key_Fields)

#### Option A: carrier code, flight number, origin, destination and departure of each segment, in travel order

- Description: The key is the ordered list of `(carrierCode, flightNumber, origin, destination, departure)` per segment. Carrier name, arrival, price, provider and offer id are not part of it. The text form (`itineraryId`) joins fields with `|` and segments with `>`, and percent-encodes `%`, `|` and `>` inside each field so different keys can never give the same text.
- Benefits: Matches the assignment wording (airline, flight numbers, connections, departure times). Departure is the instant that distinguishes two flights with the same number on different days. Fields that providers can legitimately format differently are excluded.
- Costs: It trusts that two providers selling the same flight agree on its origin, destination and departure (A-09). A provider that shifts a departure by a minute produces a different itinerary.

#### Option B: add the arrival time to the key

- Description: Same as A, plus the arrival instant of each segment.
- Benefits: A stricter match, which can only split itineraries, never merge different ones.
- Costs: Arrival is derived from the departure and the flight, so it adds no identity. It adds a way to miss real duplicates, for example when one provider rounds or recomputes arrival. The assignment lists departure times, not arrival times.

#### Option C: use the carrier name instead of the carrier code

- Description: Identify the airline by its display name.
- Benefits: Human readable.
- Costs: Names are free text and vary between providers ("Iberia" and "IBERIA Airlines"). The code is the identifier of the airline, and the flight number already includes it in practice. Using the name would split identical itineraries.

#### Option D: only origin, destination and date

- Description: Treat any two offers between the same airports on the same day as the same itinerary.
- Benefits: The simplest key. Maximum deduplication.
- Costs: It merges different flights, such as a morning and an evening departure, or a direct and a connecting trip. The traveller would lose real options and see the wrong price. It contradicts the assignment, which requires the same flight numbers, connections and departure times.

### Handling duplicates

#### Option E: group every provider offer under one itinerary

- Description: Return one itinerary with the list of all provider offers for it, and let the caller choose or compare.
- Benefits: Keeps all the information and shows the price difference between providers.
- Costs: Changes the API shape, since `offers` would become a list of groups. No requirement uses the extra data. It exposes the base prices of the other providers, and it moves the "cheapest" decision to the client. This was the discarded first attempt of this spec.

#### Option F: keep only the cheapest offer per itinerary

- Description: Reduce offers to one per key, the one with the lowest base price, and return it priced with the markup.
- Benefits: Matches the assignment ("select the cheapest option"). The flat `offers` list and its field names stay as they are, with `price` now the final price and one extra `itineraryId` field. The domain keeps the winning offer and the base price for later persistence.
- Costs: The other providers' offers are dropped and cannot be shown or used as a fallback. If the winning provider cannot confirm a price later, there is no second offer in the response.

### Tie-break

#### Option G: lowest provider order, then first seen

- Description: On equal base prices, keep the offer whose provider comes first in `ProviderId` order (ALPHA, BETA, GAMMA). On a tie within one provider, keep the first one in the input.
- Benefits: Does not depend on which provider call finished first or on the order of the provider list, so repeated searches give the same result.
- Costs: Favours Alpha on ties. This is arbitrary but stable, and has no price effect.

#### Option H: first seen in the input only

- Description: On equal prices, keep whichever offer came first.
- Benefits: No extra rule.
- Costs: The result depends on the order in which provider results are collected, which makes tests and results less reproducible.

### Rounding and range

#### Option I: HALF_UP to two decimals, markup between 0 and 100

- Description: `final = base × (1 + percent / 100)`, rounded HALF_UP to scale 2, in `BigDecimal`. `pricing.markup-percent` accepts 0 to 100 inclusive and defaults to 5. Other values stop the backend at startup, with a message naming the setting and the value.
- Benefits: HALF_UP is the rounding most people expect for money (0.005 goes up). It is explicit, so results are reproducible. The range rejects negative markups, which would hide a discount, and values above 100, which are almost certainly typing mistakes (for example 500 instead of 5). Failing at startup finds the mistake before any user is priced.
- Costs: A legitimate markup above 100% or a discount cannot be configured without changing the rule. HALF_UP differs slightly from banker's rounding in aggregates, which does not matter for a single displayed price.

#### Option J: HALF_EVEN, or no explicit rounding mode

- Description: Banker's rounding, or the default of whatever `BigDecimal` operation is used.
- Benefits: HALF_EVEN reduces bias across many roundings.
- Costs: Surprising for a displayed price, for example 0.125 becoming 0.12. A missing mode throws on non-terminating results or hides the choice.

### Exposing the price

#### Option K: expose only the final price

- Description: `price` in the API is the final price. The base price and the markup percent stay in the domain (`PricedItinerary`) and are not serialised.
- Benefits: The OTA margin is not visible to API consumers. The response shape stays the same, so clients need no change beyond the new `itineraryId`.
- Costs: A client cannot see the markup or reconcile it against a provider price. Debugging a price needs the logs or, later, the persisted record of spec 013.

#### Option L: also expose `basePrice` and `markupPercent`

- Description: Return both values next to the final price.
- Benefits: Transparent, and easier to debug.
- Costs: Reveals the OTA margin to every caller, which is commercial information. No requirement needs it. Removing a field later is a breaking change, while adding one is not.

## Decision

Identity: **Option A**. The key is carrier code, flight number, origin, destination and departure of each segment in travel order. Departure distinguishes flights with the same number on different days. Carrier name, arrival, price, provider and offer id are excluded because they are either free text, derived from the flight, or what we are comparing. Segment order is part of the key, so the same flights in a different order are a different itinerary. The text form `itineraryId` percent-encodes its delimiters so equal text implies an equal key.

Duplicates: **Option F**. We keep only the cheapest offer for each key. This is what the assignment asks for, it keeps the API flat, and it avoids publishing the other providers' prices. The domain keeps the winning offer and its base price in `PricedItinerary`, so a later spec can persist provenance without changing the rule.

Tie-break: **Option G**. Among offers with the same key and the same lowest base price, the provider that comes first in `ProviderId` order wins (ALPHA, BETA, GAMMA). Among offers of the same provider, the first one in the input wins. The result is ordered by first appearance of each key. Prices are compared by amount only, because all prices are euros (see Consequences).

Pricing: **Option I**. The final price is the base price multiplied by `1 + markupPercent / 100`, rounded HALF_UP to two decimals, in decimal arithmetic. `pricing.markup-percent` defaults to 5 and must be between 0 and 100 inclusive. A value outside the range or not a number stops the backend at startup. The setting is read and validated in infrastructure, and the domain receives a `Markup` value.

Exposure: **Option K**. The API returns the final price as `price` and adds `itineraryId`. It does not return the base price or the markup percent. The margin is a commercial detail, and adding a field later is non-breaking while removing one is not.

## Consequences

- Positive: Each itinerary is listed once at the best price, and the API keeps its shape apart from `itineraryId` and the new meaning of `price`.
- Positive: The same input always gives the same output in the same order, whatever the provider timing, which makes the rules testable with generated data.
- Positive: The base price, the markup percent and the winning provider are kept in `PricedItinerary`, ready for persistence in spec 013.
- Negative: The meaning of `price` changes from provider price to final price. This is documented in `SOLUTION.md`.
- Negative: Dropped offers are lost. There is no fallback to the second-cheapest provider in the response.
- Negative: Identity relies on providers agreeing on carrier code, flight number, airports and departure instant (A-09). A provider with different data creates a separate itinerary instead of a duplicate, and no matching is tolerant or fuzzy.
- Risk: **Single-currency assumption.** Prices are compared by amount only, and the markup keeps the currency of the base price. This is correct while every provider returns euros. If a provider returned another currency, the comparison would pick the wrong offer without any error. Mitigation: the assumption is stated in the spec and in `SOLUTION.md`.
- Risk: A markup typed outside 0 to 100 prevents startup. This is intended, and the message names the setting and the value.

### Revisit when

- A provider returns a currency other than euros. Then compare after conversion, or only within the same currency, and validate the currency on parsing.
- The markup must vary by route, provider, date or customer, or can be negative (a discount) or above 100. Then replace the single percent with a pricing policy.
- Consumers need to compare providers or fall back to another offer. Then reconsider grouping, or return alternatives next to the cheapest one.
- Providers send offers for the same flight with small differences in departure or airport codes. Then consider tolerant matching, with its false-merge risk made explicit.
- Providers add data that separates fares of the same flight, such as cabin, fare class or baggage. Then add it to the key.
- Customers or partners need to see the markup, or accounting needs it in the response. Then add an explicit field to the contract.

## Rejected alternatives

- Option B (add arrival to the key): rejected. Arrival is derived from the flight and adds no identity. It only risks splitting true duplicates when providers compute it differently.
- Option C (carrier name): rejected. Names are free text that vary between providers, so identical itineraries would be split. The carrier code is the identifier.
- Option D (only origin, destination and date): rejected. It merges different flights, such as different departure times or different connections, and contradicts the assignment.
- Option E (group every provider offer under one itinerary): rejected. It changes the API shape, exposes other providers' prices and moves the choice of cheapest to the client, with no requirement that needs the extra data. It was the discarded first attempt.
- Option H (first seen only on ties): rejected. The result would depend on the order in which provider results are collected.
- Option J (HALF_EVEN or an implicit rounding mode): rejected. It gives surprising results for a displayed price, or hides the choice.
- Option L (expose `basePrice` and `markupPercent`): rejected. It reveals the OTA margin without a requirement, and removing a public field later is a breaking change.
