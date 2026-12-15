# 0017. Budget carrier markup

- Status: Accepted
- Date: 2026-12-15
- Spec: 018_budget_carrier_markup

## Context

Revenue management asks for a higher markup on itineraries flown by budget carriers: 12% instead of the default 5% ([ADR 0006](0006-itinerary-identity-and-pricing.md)). Two things have to be decided: how the markup of an itinerary is chosen when its segments have different carriers, and where the type of a carrier (budget or full service) comes from. The constraints are these:

- An itinerary can have several segments with different carriers, and a provider offer has no price per segment.
- The provider payloads (JSON, XML, CSV) carry a carrier code and a carrier name, and no carrier type. The mocks and the parsers are out of scope for this spec.
- Stored result sets keep the prices they were built with until their TTL expires ([ADR 0009](0009-result-store.md), [ADR 0013](0013-stampede-and-stale-policy.md)).
- The fuel surcharge of [ADR 0016](0016-fuel-surcharge-and-country-blocklist.md) is added after the markup.
- The domain must not depend on files, configuration or frameworks, and boundaries follow `.kiro/steering/architecture.md`.

## Options

### Markup of a mixed itinerary

#### Option A: any budget segment gives the budget markup (chosen)

- Description: if at least one segment is flown by a budget carrier, the itinerary gets the budget markup. Otherwise it gets the standard markup. The budget markup replaces the standard one and is not added to it.
- Benefits: simple to explain and to verify. Needs only the carrier codes. The result does not depend on the provider, so every offer of one itinerary gets the same markup.
- Costs: an itinerary with one short budget leg and a long full-service leg pays the full budget markup.

#### Option B: all segments must be budget

- Description: the budget markup applies only when every segment is budget.
- Benefits: the higher markup is limited to purely budget trips.
- Costs: a trip with one budget segment, the case revenue management wants to capture, keeps the standard markup.

#### Option C: markup weighted by segment

- Description: the markup is a blend of the two percentages, weighted by the share of budget segments, or by segment price or duration.
- Benefits: a gradual result that follows the mix.
- Costs: needs a weight. Provider offers have no price per segment, so the weight would be the number of segments or the flight time, which is arbitrary. It gives odd percentages that are hard to explain and to test.

#### Option D: markup of the first segment

- Description: the first segment decides the markup.
- Benefits: trivial to implement.
- Costs: the price depends on the order of the segments and ignores the rest of the trip. The same carriers in another order give another price.

### Source of the carrier type

#### Option A: classpath CSV `reference/carriers.csv` (chosen)

- Description: a file with the header `code,name,type` and the 8 mock carriers, loaded and validated at startup behind the `CarrierDirectory` port.
- Benefits: no change to providers, mocks or parsers. Reviewable in a diff. Fails fast on a bad row. Same mechanism as the airport file of spec 017.
- Costs: a new carrier or a change of type needs a file change and a release.

#### Option B: carrier type field in the provider payloads

- Description: each provider sends the type of every carrier and the parsers read it.
- Benefits: no local reference data.
- Costs: changes three formats, three parsers and three mocks. Real providers may not send it, and the three could disagree about one carrier.

#### Option C: name-based rule

- Description: decide from the carrier name, for example a list of known words or a pattern.
- Benefits: no reference file.
- Costs: the name is free text that differs between providers. A rule on it misclassifies carriers silently and cannot be validated.

#### Option D: external reference service

- Description: ask an airline data API at search time or at startup.
- Benefits: always current and complete.
- Costs: a new runtime dependency and failure mode on the search path, with its own timeouts and caching, for 8 carriers that almost never change.

## Decision

An itinerary gets the budget markup when any of its segments is flown by a budget carrier, and the standard markup otherwise. The budget markup replaces the standard markup. The final price stays `round_HALF_UP(base × (1 + applied markup / 100)) + surcharge`, so the surcharge is still not marked up.

- Any segment, because that is the revenue management rule and it is the simplest rule to explain and to verify. It needs only the carrier codes of the segments, which every offer has.
- Replace, not add, so 12% means 12%. Adding would give 17% and make the setting hard to read.
- The markup depends only on the carrier codes, and the key of an itinerary contains them. All offers of one itinerary therefore get the same markup. It is chosen after the cheapest offer is selected, so the selection still compares base prices and does not change.

The carrier types come from the classpath CSV (option A), read through a `CarrierDirectory` port defined in the domain in domain terms. Another source is a new adapter and the rule does not change. Both percentages are properties read at startup (`pricing.markup-percent`, 5, and `pricing.budget-markup-percent`, 12), validated and passed to the domain at the composition root. The applied percent is already recorded in `PricedItinerary` and in `offer.markup_percent`, so there is no schema change. The API keeps returning only the final price.

## Consequences

- Positive: the rule is a small pure domain class, testable without a file, a framework or a database. With no budget carrier in an itinerary the price equals the previous one. The stored price can be explained from its parts, and one result set can hold offers with different markups.
- Negative: a carrier file or percentage change needs a restart.
- Negative: stored result sets keep their old prices until their TTL (five minutes, thirty seconds for partial sets), so after a restart some searches still see the old markup. A hot reload would not remove this, because the prices are baked into stored sets.
- Negative: a carrier that is not in the file is treated as not budget and gets the standard markup. This is a safe default compared with failing the search or charging more, but it can underprice a real budget carrier. It is logged once per code as a warning, and that log is the signal to extend the file.
- Negative: an itinerary with one budget segment among several full-service segments pays the full budget markup. That is the agreed rule, not an omission.
- Negative: the CSV loading code of the airport and carrier files is now shared in a small package-private helper (`ReferenceCsv`). This changes the airport loader of spec 017, with its tests as the safety net. Two files justify the helper. Each directory keeps its own row validation.

## When to revisit

- Revenue management needs a change of carrier data or percentages without a restart: add a `CarrierDirectory` backed by a table or an endpoint, and decide the invalidation of stored sets at the same time.
- A price change must be visible at once: invalidate or rebuild result sets when the settings or the carrier file change.
- A carrier appears in the unknown-carrier warning, or the list grows beyond a short file: move the data to a table or a reference service, or read it from the providers.
- Providers start to send a reliable carrier type: read it from the payload and keep the file as a fallback, or drop it.
- Providers return a price per segment, or revenue management wants the markup to follow the share of budget travel: reconsider a weighted markup.
- A third carrier type with its own markup appears: replace the two-value choice by a markup per type.
- Underpricing from unknown carriers becomes material: change the default for unknown carriers or fail on them.

## Rejected alternatives

- All segments must be budget: it leaves the case revenue management wants to capture, a trip with a budget segment, at the standard markup.
- Weighted markup: there is no price per segment to weight by, and a weight by count or duration is arbitrary and gives percentages that are hard to explain.
- Markup of the first segment: the price would depend on the order of the segments and ignore the rest of the trip.
- Adding the budget markup to the standard one: 17% instead of the requested 12%, and a setting that does not mean what it says.
- Carrier type in the provider payloads: three formats, parsers and mocks change for data that is static, and the providers may not send it or may disagree.
- Name-based rule: the name is free text and the rule would fail silently and could not be validated at startup.
- External reference service: a runtime dependency on the search path for 8 stable carriers.
