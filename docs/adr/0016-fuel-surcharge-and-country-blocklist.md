# 0016. Fuel surcharge and country blocklist

- Status: Accepted
- Date: 2026-12-15
- Spec: 017_dynamic_fuel_surcharge_blocklist

## Context

Revenue management asks for a flat EUR 45 fee on itineraries whose origin airport is in a country on a blocklist, and wants to change the list without a code change. Until now the final price was the cheapest provider price plus the OTA markup ([ADR 0006](0006-itinerary-identity-and-pricing.md)).

Three things have to be decided: how the fee is priced, where the country of an airport comes from, and where the blocklist comes from. The constraints are these:

- The provider payloads (JSON, XML, CSV) carry airport codes and no country. The mocks and the parsers are out of scope for this spec.
- Stored result sets keep the prices they were built with until their TTL expires ([ADR 0009](0009-result-store.md), [ADR 0013](0013-stampede-and-stale-policy.md)).
- All prices are in euros (an assumption since ADR 0006).
- The domain must not depend on files, configuration or frameworks, and boundaries follow `.kiro/steering/architecture.md`.

## Options

### The rule

- Flat fee, charged once per itinerary, for the origin of the first segment only, added after the markup (chosen). It is simple to explain, and one origin gives one fee.
- Percentage of the price, per segment, or triggered by any airport of the trip (rejected, see below).

### Airport country source

#### Option A: classpath CSV `reference/airports.csv` (chosen)

- Description: a file with the header `iata,country` and the 12 mock airports, loaded and validated at startup behind the `AirportDirectory` port.
- Benefits: no change to providers, mocks or parsers. Reviewable in a diff. Fails fast on a bad row.
- Costs: a new airport needs a file change and a release. An airport missing from the file is not surcharged.

#### Option B: country fields in the provider payloads

- Description: each provider sends the country of every airport and the parsers read it.
- Benefits: no local reference data.
- Costs: changes three formats, three parsers and three mocks. Real providers may not send it, and the three could disagree.

#### Option C: external reference service

- Description: ask an airport or geography API at search time or at startup.
- Benefits: always current and complete.
- Costs: a new runtime dependency and failure mode on the search path, with its own timeouts and caching, for 12 airports that almost never change.

### Blocklist source

#### Option A: property read at startup (chosen)

- Description: `pricing.fuel-surcharge.blocked-countries`, a list of ISO country codes, empty by default, behind the `BlockedCountries` port. The fee is `pricing.fuel-surcharge.amount`, 45.00 by default. Both are validated at startup and passed to the domain at the composition root.
- Benefits: no new moving parts, same mechanism as `pricing.markup-percent`. "Dynamic" means that revenue management changes configuration (an environment variable) and not code.
- Costs: a change needs a restart.

#### Option B: database table

- Benefits: editable at runtime, with history.
- Costs: a new migration, a read on or near the search path or a refresh job, and an edit tool that does not exist.

#### Option C: admin endpoint

- Benefits: immediate change.
- Costs: needs authentication and authorisation, which the system does not have, and state that must be shared by every instance.

#### Option D: polled external feed

- Benefits: central management.
- Costs: a dependency, a failure policy (what is the list when the feed is down?) and a polling schedule.

#### Option E: hot-reloaded file

- Benefits: change without a restart.
- Costs: file watching, partial-write handling, and a mounted file instead of a variable. Instances can disagree during a reload.

## Decision

The surcharge is flat, charged once per itinerary, triggered only by the origin of the first segment, and added after the markup: `final = round_HALF_UP(base × (1 + markup / 100)) + surcharge`.

- Flat, because the fee covers a fixed cost and is not a margin on the provider price, so it is not marked up.
- Once per itinerary and origin only, because that is the revenue management rule. A connection or destination in a blocked country does not trigger it. This also makes the surcharge depend only on the origin, so every offer of one itinerary has the same fee. It can be computed once after the cheapest offer is selected, and the cheapest offer is the same with or without it.
- After the markup, so the markup keeps its meaning. With a surcharge of 0.00 the price equals the spec 007 price, so prices do not change while the blocklist is empty.

The airport countries come from the classpath CSV (option A) and the blocklist from a property read at startup (option A). Both are read through ports defined in the domain in domain terms (`AirportDirectory`, `BlockedCountries`), so another source is a new adapter and the rule does not change. The compose stack defaults the blocklist to `ES` (MAD and BCN), so the demo shows the fee without editing files. The backend default is empty. A run outside compose has no surcharge until the variable is set.

The surcharge is stored in its own `offer.surcharge` column (migration `V2`, default 0), because `final_price` can no longer be derived from `base_price` and `markup_percent` alone. The API keeps returning only the final price.

## Consequences

- Positive: the rule is a small pure domain class, testable without a file, a framework or a database. Existing prices are unchanged by default. The stored price can be explained from its parts.
- Negative: a blocklist or amount change needs a restart.
- Negative: stored result sets keep their old prices until their TTL (five minutes, thirty seconds for partial sets), so after a restart some searches still see the old fee. A hot reload would not remove this, because the prices are baked into stored sets.
- Negative: an airport that is not in the file is not surcharged. It is logged once per code as a warning, and that log is the signal to extend the file.
- Negative: the amount is in euros and the surcharge must have the currency of the offer. An offer in another currency fails loudly in `PricedItinerary` and is not mixed.
- Negative: a connection or destination in a blocked country is not charged. That is the agreed rule, not an omission.
- Operational: compose and the backend have different defaults for the blocklist, as described above. A reader who runs the jar directly will not see the fee.

## When to revisit

- Revenue management needs a change without a restart, or a restart is not acceptable: add a `BlockedCountries` implementation backed by a table or an endpoint (and decide the cache invalidation of stored sets at the same time).
- The surcharge must apply to old stored prices at once: invalidate or rebuild result sets when the blocklist changes.
- An airport appears in the unknown-airport warning, or the list of airports grows beyond a short file: move the data to a table or a reference service, or read it from the providers.
- A provider returns prices in a currency other than euros: define the currency of the fee and the conversion.
- Any other airport than the origin must trigger the fee, or the fee must scale with the price: change the rule and this ADR.

## Rejected alternatives

- Percentage fee: it would be a second markup, and the requirement is a fixed amount.
- Fee per segment or per blocked airport: it would charge several times for one trip, against the agreed rule.
- Fee on connection or destination: not what revenue management asked for.
- Fee before the markup: the markup would inflate it, and the fee would no longer be flat.
- Country fields in the provider payloads: three formats, parsers and mocks change for data that is static, and the providers may not send it.
- External reference service: a runtime dependency on the search path for 12 stable airports.
- Database table, admin endpoint, polled feed and hot-reloaded file for the blocklist: each adds moving parts, state, failure modes or security needs that the stored-price staleness would make pointless for users in the short term.
