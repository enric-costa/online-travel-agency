# Current architecture (branch `simple-assignment`)

```mermaid
flowchart LR
  Client["Client / frontend"] -->|"GET /api/itineraries<br/>origin, destination, date,<br/>maxPrice, carrier, cursor"| Controller

  subgraph infrastructure["infrastructure"]
    Controller["ItinerariesController<br/>(web)"]
    Codec["CursorCodec<br/>signed, opaque cursors"]
    Cached["PostgresCachedFlightProvider<br/>TTL 5 min,<br/>filters and keyset<br/>pages in SQL"]
    Flight["SingleFlight<br/>one fetch per search"]
    Rules["RuleApplyingFlightProvider"]
    Composite["CompositeFlightProvider<br/>parallel, virtual threads"]
    Alpha["HttpFlightProvider<br/>AlphaJsonParser"]
    Beta["HttpFlightProvider<br/>BetaXmlParser"]
    Gamma["HttpFlightProvider<br/>GammaCsvParser"]
    Carriers["ClasspathCarrierDirectory<br/>carriers.csv"]
    Airports["ClasspathAirportDirectory<br/>airports.csv"]
    Blocked["PropertiesBlockedCountries<br/>pricing.fuel-surcharge.*"]
  end

  subgraph domain["domain"]
    UseCase["SearchFlightsUseCase"]
    Filter["OfferFilter<br/>maxPrice, carriers"]
    PageTypes["PageRequest, OfferPage,<br/>PageAnchor, SortPosition"]
    PagedPort(["PagedFlightProviderPort"])
    Port(["FlightProviderPort"])
    Rule(["BusinessRule"])
    Engine["RuleEngine<br/>owns the order"]
    subgraph chain["rules, in order"]
      direction TB
      R1["ArrivalAfterDepartureRule"] --> R2["DifferentAirportsRule"]
      R2 --> R3["ContinuousRouteRule"] --> R4["NoOverlappingSegmentsRule"]
      R4 --> R5["MinimumLayoverRule"] --> R6["MaximumLayoverRule"]
      R6 --> R7["DeduplicationRule"] --> R8["MarkupRule"] --> R9["FuelSurchargeRule"]
    end
    CarrierPort(["CarrierDirectory"])
    AirportPort(["AirportDirectory"])
    BlockedPort(["BlockedCountries"])
  end

  Controller -->|"search, filter, page"| UseCase
  Controller --> Codec
  UseCase --> Filter
  UseCase --> PageTypes
  UseCase --> PagedPort
  Cached -. implements .-> PagedPort
  Cached -->|"on a miss"| Flight
  Flight -->|"full set, no filter"| Port
  Cached -->|"keyset page with filter / write<br/>flight_search_cache,<br/>flight_search_cache_offer"| DB[("Postgres")]
  Rules -. implements .-> Port
  Rules --> Composite
  Rules -->|"apply(offers)"| Rule
  Engine -. implements .-> Rule
  Engine --> chain
  chain -. implement .-> Rule
  Composite -. implements .-> Port
  Composite -->|"in parallel"| Alpha
  Composite -->|"in parallel"| Beta
  Composite -->|"in parallel"| Gamma
  Alpha -. implements .-> Port
  Beta -. implements .-> Port
  Gamma -. implements .-> Port

  R8 --> CarrierPort
  R9 --> AirportPort
  R9 --> BlockedPort
  Carriers -. implements .-> CarrierPort
  Airports -. implements .-> AirportPort
  Blocked -. implements .-> BlockedPort

  Alpha --> MockA["mock-alpha (JSON)"]
  Beta --> MockB["mock-beta (XML)"]
  Gamma --> MockG["mock-gamma (CSV)"]
```

## Request flow

1. `ItinerariesController` builds a `FlightSearch` (route and date), an `OfferFilter` (`maxPrice`, `carrier`) and a `PageRequest`, and calls `SearchFlightsUseCase`. With a `cursor`, `CursorCodec` checks the signature and that the cursor belongs to this search and filter, and the page starts at its position.
2. The use case asks `PagedFlightProviderPort` for that page of the matching offers.
3. `PostgresCachedFlightProvider` looks up the route and date in `flight_search_cache`.
4. On a miss the request joins the `SingleFlight` of that search: the first one fetches, and identical requests that arrive meanwhile wait for it. The fetch asks `RuleApplyingFlightProvider` through `FlightProviderPort` for the full set, which asks `CompositeFlightProvider` and runs the `RuleEngine` over the result. The cache stores every offer.
5. Every answer, miss or hit, is then read from SQL: the filter in the `where` clause (`price <= maxPrice`, `carriers && carrier codes`), `(price, itinerary_id)` compared with the cursor position, `order by price, itinerary_id`, `limit size + 1`. The extra row tells that another page exists. A first page also gets `total` from a count.
6. `CompositeFlightProvider` calls Alpha, Beta and Gamma at the same time and waits for all three.

## Notes

- The use case depends only on `PagedFlightProviderPort`. It does not know how many providers exist, that rules run, that a cache is in front, or where the filter and the paging are applied.
- There are two ports. `FlightProviderPort` answers a search with its full set of offers. `PagedFlightProviderPort` sits above it and also takes the `OfferFilter` and a `PageRequest`. They only mean something at the cache, so the providers, the composite and the rules never see them.
- `ProvidersConfiguration` wires the providers, the composite and the rule-applying provider. `CacheConfiguration` wires the Postgres cache as the `@Primary` `FlightProviderPort`.
- The filter and the page are applied by the cache, in SQL, on every answer. The cache is keyed by route and date only, so searches that differ only in their filter, and every page of a search, share one cache entry and one set of provider calls.
- Pagination is keyset, in the fixed order of price ascending then itinerary id ascending. The primary key of the offer table is that order, so a page is a range scan whose cost does not depend on depth. There is no jump to page N, and `total` is only sent on a first page.
- A cursor is a position (price and itinerary id) and a direction, not a row number, signed with HMAC (`search.cursor-secret`) and bound to its search and filter. A cursor still works if the cache entry expired and the search is fetched again. A malformed, modified or foreign cursor is answered with 400.
- `RuleApplyingFlightProvider` holds no business logic. It calls one `BusinessRule`, the `RuleEngine`, which chains the rules in the order shown. Both live in `domain`, so the order is a domain decision. `ProvidersConfiguration` only builds the rules.
- The order matters. Invalid offers go first, duplicates are collapsed on the providers' base price, then the markup is added, and the fuel surcharge comes last so it is not marked up.
- Markup and fuel surcharge change the price by returning a new `ProviderOffer`. The base price is not kept. The filter compares the final price.
- `CompositeFlightProvider` has no timeout. If a provider fails it is logged and left out, so the result can be partial. If all three fail, the first failure is rethrown. A partial result is cached like any other.
- The cache stores the offers after the rules, one row per offer with the price, the itinerary id and the carrier codes in their own columns and the offer as `jsonb`, and deletes expired searches on the next write. Failures are never cached. If Postgres fails, the search fails: there is no longer a fallback without the cache.
- Stampede prevention: `SingleFlight` keeps one fetch per search in flight inside one backend instance. Requests that arrive while it runs wait and then read what it stored. If it fails they get the same error, nothing is stored, and the next request tries again. Waiters have no timeout of their own: they wait as long as the fetch, which the providers' HTTP timeouts bound. With several backend instances each one may fetch once, and the second write of the same search is dropped as a duplicate key.
- The schema is created at startup with Flyway, in its own history table, so the backend needs Postgres to start.
- Not built on this branch: input validation, per-provider statuses (the response always says `SUCCESS`), stale results and protection against concurrent identical searches across several backend instances.
