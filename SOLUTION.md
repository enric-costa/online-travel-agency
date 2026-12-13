# Solution Report

This is the implementation report for the OTA Flight Aggregation & Cache Optimisation System. It describes what is built, not what is proposed. For the intended direction see [PROPOSED_SOLUTION.md](PROPOSED_SOLUTION.md). For the delivery plan see [ROADMAP.md](ROADMAP.md).

Each spec extends the section it owns. A section marked `Pending: spec NNN` has not been implemented yet and names the spec that fills it. The report is completed and reviewed in spec 017.

## 1. Architecture and component responsibilities

This section describes the foundation delivered by spec 000. It contains no business logic yet. Later specs extend it as components are added.

### 1.1 Stack and containers

`docker compose up --build` starts two containers defined in `docker-compose.yml`. There is no database, cache or mock provider container.

| Container | Technology | Host port | Responsibility |
|---|---|---|---|
| `backend` | Java 25, Spring Boot 4.2.0, Maven | 8080 | Serves `GET /api/health`, returning `{"status":"UP"}`. |
| `frontend` | React 19, TypeScript, Vite, served by `nginx:alpine` | 3000 (container port 80) | Serves the built Health Page and proxies `/api/` to `backend:8080`, so the browser uses one origin and needs no CORS setup. |

```mermaid
flowchart LR
  Browser -->|":3000"| FE[frontend: nginx]
  FE -->|"/api/* proxy"| BE[backend: Spring Boot :8080]
  FE -. "starts after healthy" .-> BE
```

- Both images are multi-stage. The backend builds with `maven:3.9-eclipse-temurin-25` and runs on `eclipse-temurin:25-jre` as a non-root user. The frontend builds with `node:22-alpine` and serves `dist` from `nginx:alpine`.
- Healthchecks: the backend calls `curl -fsS http://localhost:8080/api/health`. The frontend requests `/` with `wget`. The frontend `depends_on` the backend with `condition: service_healthy`.
- The backend port is read from `SERVER_PORT` (default 8080) in `application.yml`.
- The frontend Health Page calls `fetch("/api/health")` and shows loading, healthy or unavailable. It is unavailable if the request fails, the response is not OK, or `status` is not `UP`.

### 1.2 Backend components

| Component | Package | Responsibility |
|---|---|---|
| `OtaApplication` | `com.ota` | Spring Boot entry point and composition root. |
| `HealthController`, `HealthResponse` | `com.ota.infrastructure.web` | Handle `GET /api/health`. Other methods get 405 from Spring MVC. |
| `package-info.java` | `com.ota.domain` | Documents the domain package, which holds no classes yet. |

## 2. Hexagonal architecture and module boundaries

The backend is a modular monolith with two package trees under the base package `com.ota`:

```
com.ota
  OtaApplication            composition root, wires concrete implementations
  domain/                   business rules and ports, framework-free
  infrastructure/           technology-specific code (web, later providers, persistence, cache)
    web/                    HealthController, HealthResponse
```

Spec 012 adds the result store to this split (sections 6 and 7). The ports `FlightSearcher` and `ResultStore`, the decorator `CachedFlightSearch` and the types `SearchKey`, `ResultSet`, `ReadySetRef`, `ResultTtl` and `OfferOrder` are in `com.ota.domain`. `PostgresResultStore`, its row mapper, the migration, the settings and the cleanup job are in `com.ota.infrastructure.store`, and `ResultStoreConfiguration` wires them at the composition root only when the store is enabled.

Dependency rule: dependencies point toward the domain.

```mermaid
flowchart TD
  App["com.ota (composition root)"] --> Infra["com.ota.infrastructure"]
  Infra --> Domain["com.ota.domain"]
```

- `domain` must not depend on `com.ota.infrastructure..`, `org.springframework..`, `org.postgresql..`, `org.flywaydb..` or `com.zaxxer..`.
- `infrastructure` may depend on `domain`.
- Ports are interfaces in `domain`, expressed in domain terms. Implementations live in `infrastructure` and are wired in the composition root.
- The framework choice (Spring Boot) is recorded in [ADR 0001](docs/adr/0001-backend-framework.md). It is confined to `infrastructure` and the composition root.

Enforcement: `ArchitectureTest` (ArchUnit, test scope) checks both domain rules and that the `com.ota.domain` package exists. The domain has no classes yet, so the dependency rules start guarding once spec 002 adds code. Ports and adapters are described in spec 002.

## 3. Domain and data model

The common provider offer model (`ProviderOffer`, `FlightSegment`, `Money`, `FlightSearch`) is delivered by spec 002 and described in [section 4.2](#42-ports-and-adapters). It is extended by spec 007 (itinerary identity, cheapest selection and markup, described below) and spec 008 (validation rules, described in [section 3.2](#32-itinerary-validation)).

### 3.1 Itinerary identity, cheapest selection and markup

Delivered by spec 007. Three rules in `com.ota.domain` make every itinerary appear once, at the cheapest provider price plus the OTA markup. The decision and its alternatives are recorded in the itinerary ADR in `docs/adr/`.

| Type | Responsibility |
|---|---|
| `ItineraryKey` | The identity of an itinerary. One `SegmentKey` per segment, in travel order, made of carrier code, flight number, origin, destination and departure instant. `asText()` gives the `itineraryId`. |
| `CheapestOffers` | `select(List<ProviderOffer>)` reduces offers to one per `ItineraryKey`. |
| `Markup` | A percent from 0 to 100. `applyTo(Money)` returns the final price. |
| `PricedItinerary` | One deduplicated itinerary: `itineraryId`, the winning `ProviderOffer`, `basePrice`, `markupPercent` and `finalPrice`. |

Identity rules:

- Two offers are the same itinerary if and only if they have the same number of segments and equal key fields in each position. Carrier name, arrival instant, price, provider and offer id are not part of the key, so they never split an itinerary.
- Segment order matters. The same segments in another order are a different itinerary. Two flights with the same flight number but different departure instants are different itineraries.
- Departures are compared as instants (UTC), so the same instant formatted differently by a provider gives the same key. Carrier code, origin and destination are already trimmed and upper-cased by `FlightSegment`, and the key does the same for the flight number.
- The text form (`itineraryId`) joins the fields of a segment with `|` and segments with `>`, for example `VY|VY1000|LIS|FCO|2026-01-01T13:50:00Z`. The characters `%`, `|` and `>` inside a field are percent-encoded, so different keys never give the same text.

Cheapest selection:

- One offer is kept per key: the lowest base price. On equal prices the provider first in `ALPHA`, `BETA`, `GAMMA` order wins, and on a full tie within one provider the offer that appeared first wins. The result does not depend on which call finished first.
- The kept offer is returned unchanged, and the result is ordered by the first appearance of each key.
- Prices are compared by amount only, in line with the euro assumption (A-22).

Markup:

- `finalPrice = basePrice x (1 + percent / 100)`, rounded `HALF_UP` to two decimals, in the currency of the base price. All arithmetic is `BigDecimal`. For example 100.00 becomes 105.00 and 224.67 becomes 235.90 at 5%.
- `SearchFlights` collects the offers of the providers that answered exactly as in section 4.3, then selects and prices them. Failed or timed-out providers are left out of the selection and keep their outcome. One `DEBUG` log line per search reports the offers received and the duplicates dropped.
- The base price and the markup percent stay in the domain (`PricedItinerary`) so a later spec can persist them. The Search API does not expose them (section 4.4).

### 3.2 Itinerary validation

Delivered by spec 008. Impossible itineraries are removed before the cheapest selection, so the API never returns an itinerary with a dead leg or an invalid connection. The decision and its alternatives are recorded in the validation ADR in `docs/adr/`.

| Type (`com.ota.domain`) | Responsibility |
|---|---|
| `RuleName` | The stable name of each rule, in report order. |
| `ValidationRule` | One rule: `name()` and `isViolatedBy(ProviderOffer)`. |
| `ValidationRules` | One factory method per rule, and `standard(LayoverPolicy)` with all six. |
| `LayoverPolicy` | The two thresholds, `min` and `max`. Defaults are 30 minutes and 12 hours. |
| `ItineraryValidator` | Applies every rule to an offer. `violations(offer)` returns each violated `RuleName` once, in `RuleName` order, and `isValid(offer)` is true when there are none. It never changes the offer. |

The layover of two consecutive segments is `departure of the second - arrival of the first`, in UTC instants.

| Rule | Violated when | Boundary |
|---|---|---|
| `ARRIVAL_NOT_AFTER_DEPARTURE` | A segment arrives before it departs, or at the same instant. | Arrival one minute after departure is valid. |
| `SAME_ORIGIN_AND_DESTINATION` | A segment's origin equals its destination. | |
| `BROKEN_ROUTE` | A segment's destination differs from the next segment's origin. | Compared by IATA code, however long the layover. |
| `OVERLAPPING_SEGMENTS` | The next segment departs before the previous one arrives (negative layover). | A layover of zero is not an overlap. |
| `LAYOVER_TOO_SHORT` | The layover is zero or more and below `min`. | A layover equal to `min` is valid. |
| `LAYOVER_TOO_LONG` | The layover is above `max`. | A layover equal to `max` is valid. |

- Segment rules check every segment, including the only segment of a direct offer. Connection rules check every consecutive pair, so a direct offer never violates one.
- The validator runs every rule. An offer that breaks several rules reports each of them.
- The verdict depends only on the segments and the two thresholds, never on the price, provider, offer id or carrier.
- `SearchFlights` validates each offer of the providers that answered, passes only the valid ones to `CheapestOffers.select`, then prices them as before. A rejected offer is therefore never a candidate, and cannot hide a valid offer with the same `ItineraryKey` from another provider, even when it is cheaper. A provider whose offers are all rejected keeps the outcome `SUCCESS`. Offers of failed or timed-out providers are not validated. If every offer is rejected the result has no itineraries and one outcome per provider.
- With only valid offers the result is the same as before this spec, in the same order.

#### Configuration

| Property | Environment variable | Default | Meaning |
|---|---|---|---|
| `validation.min-layover` | `VALIDATION_MIN_LAYOVER` | `PT30M` | Shortest valid layover, an ISO-8601 duration. Zero is allowed and turns `LAYOVER_TOO_SHORT` off. |
| `validation.max-layover` | `VALIDATION_MAX_LAYOVER` | `PT12H` | Longest valid layover, an ISO-8601 duration. Must be positive. |

`ValidationProperties` binds the two values and `SearchConfiguration` builds the `LayoverPolicy`. Startup fails with a message that names the setting and the rejected value when `min-layover` is negative or not a duration, or when `max-layover` is zero, negative or not a duration. If `max-layover` is shorter than `min-layover`, the message names both settings and both values. `docker-compose.yml` does not set them, so the defaults apply.

#### Log line

One `DEBUG` line per search, from the logger `com.ota.domain.SearchFlights`, reports the offers received, the offers rejected, the rejections per rule and the duplicates dropped:

```
Search FlightSearch[origin=LIS, destination=FCO, date=2026-01-01]: received 12 offers, rejected 3 invalid {BROKEN_ROUTE=1, LAYOVER_TOO_SHORT=2}, dropped 4 duplicates
```

- An offer that breaks two rules counts once in the rejected total and once per rule, so the per-rule counts can add up to more than the total.
- Only rules with a count above zero appear. With no rejections the line reads `rejected 0 invalid {}`.
- The line holds no prices and no markup. Rejections are visible only here: the API and the page do not expose rule names or counts.

## 4. Provider integration and aggregation flow

### 4.1 Mock providers

Delivered by spec 001. The `mock/` Maven module (Java 25, Spring Boot 4.2.0, no dependency on `backend/`) is built into one image and started three times in `docker-compose.yml`: Alpha, Beta and Gamma. Each container serves the same deterministic Flight Catalogue and differs only in provider identity and wire format. The runtime choice is recorded in [ADR 0002](docs/adr/0002-mock-provider-runtime.md). Spec 009 adds latency and failure configuration and spec 016 adds large dataset profiles.

#### Containers and ports

| Service | Host port | Container port | `MOCK_PROVIDER_ID` | `MOCK_FORMAT` | `MOCK_SEED` |
|---|---|---|---|---|---|
| `mock-alpha` | 8081 | 8080 | `ALPHA` | `JSON` | `42` |
| `mock-beta` | 8082 | 8080 | `BETA` | `XML` | `42` |
| `mock-gamma` | 8083 | 8080 | `GAMMA` | `CSV` | `42` |

Each mock has a healthcheck on `GET /health` (200, `{"status":"UP"}`). The backend depends on the three mocks being healthy (spec 002, see section 4.2). The frontend does not use them.

#### Endpoint

`GET /itineraries?origin=<IATA>&destination=<IATA>&date=<yyyy-MM-dd>`

All three filters are optional. An absent or blank filter adds no constraint, and a request with no filters returns the provider's whole catalogue for the Catalogue Window.

| Parameter | Rule |
|---|---|
| `origin` | Optional. Three letters, case-insensitive (`zrh` and `ZRH` are equal). Matches the first segment's origin. |
| `destination` | Optional. Three letters, case-insensitive. Matches the last segment's destination. |
| `date` | Optional. ISO date, for example `2026-01-01`. Matches itineraries whose first segment departs on that UTC date. |

- The endpoint returns itineraries, not single flights. Each has one or more segments and one total price.
- A valid request with no match returns 200 with the format's empty payload (see below). This includes a `date` outside the Catalogue Window.
- A malformed present value returns 400 with `text/plain`, for example `invalid parameter: date`. Absent or blank values are never an error.
- The same request always returns the same bytes. All times are UTC.

#### Catalogue

The catalogue is dated, not a daily schedule repeated every day. It covers a Catalogue Window of `MOCK_DAYS` consecutive days starting at `MOCK_START_DATE` (default 2026-01-01 for 7 days, so 2026-01-01 to 2026-01-07). Each day has its own itineraries, their number drawn from the mandatory range `MOCK_MIN_ITINERARIES_PER_DAY` to `MOCK_MAX_ITINERARIES_PER_DAY`, generated from the seed, the date and that range with `java.util.SplittableRandom`, so the same seed, start date and number of days give the same catalogue and a given day does not depend on the rest of the window. Set the same window in all three mocks so they share one catalogue. The window is at most 31 days. The daily volume has no default: it must be set, from 1 to 1,000,000 itineraries per day (see "Configurable volume" below). The catalogue has 5 to 10 airports. From 10 itineraries per day, every day includes direct and connecting itineraries, itineraries offered by one, two or all three providers, and six deliberately invalid itineraries, one for each defect kind listed under "Invalid itineraries" below. The backend validation of spec 008 (section 3.2) removes them. Itineraries shared by several providers have identical segment data and differ only by price (factor 0.90 to 1.15 of a base price), so spec 007 can match them and keep the cheapest. The offer id is `<PROVIDER>-<itineraryId>` and is stable.

#### Output formats

Each format uses its own field names, date-time notation and price notation. The examples below come from a live `docker compose` run of `curl -i 'http://localhost:808{1,2,3}/itineraries'` (ports 8081, 8082 and 8083) with the compose catalogue (one day, one itinerary, `LIS` to `FCO` on 2026-01-01). Each response is complete. Itinerary `I0001` is offered by all three providers at different prices (230.65 in Alpha, 224.67 in Beta, 252.57 in Gamma), because each provider applies its own price factor to one shared itinerary. The mock still returns all three, one per provider. The backend reduces them to one (section 3.1).

**Alpha, JSON** (`application/json`): a list of itineraries, ISO-8601 instants, price as a JSON number.

```json
[{"id":"ALPHA-D20260101-I0001","price":{"amount":230.65,"currency":"EUR"},
  "legs":[{"carrier":"VY","carrierName":"Vueling","flightNo":"VY1000",
           "from":"LIS","to":"FCO","departs":"2026-01-01T13:50:00Z","arrives":"2026-01-01T20:00:00Z"}]}]
```

Empty payload: `[]`.

**Beta, XML** (`application/xml`): deeply nested, with a compact date-time `yyyyMMdd'T'HHmm'Z'` and the price in integer minor units. A segment sits at `FlightSearchResponse/Results/Result/Journey/Slice/Flight`. `Number` holds only the digits, so a reader joins `Airline/@code` and `Number` to get `VY1000`.

```xml
<!-- line breaks and indentation added; the response is on one line -->
<FlightSearchResponse>
  <Results>
    <Result ref="BETA-D20260101-I0001">
      <Fare><Total currency="EUR" minor="22467"/></Fare>
      <Journey>
        <Slice seq="1">
          <Flight>
            <Airline code="VY">Vueling</Airline>
            <Number>1000</Number>
            <Route><Origin>LIS</Origin><Destination>FCO</Destination></Route>
            <Times><Departure>20260101T1350Z</Departure><Arrival>20260101T2000Z</Arrival></Times>
          </Flight>
        </Slice>
      </Journey>
    </Result>
  </Results>
</FlightSearchResponse>
```

Empty payload: `<FlightSearchResponse><Results/></FlightSearchResponse>`. Text and attributes are escaped by the JDK StAX writer.

**Gamma, CSV** (`text/csv`): one line per itinerary after a header, epoch seconds, price as a two-decimal string. Segments in the `segments` field are separated by `|` and their parts by `:`. Reserved characters inside a part (`%`, `|`, `:`, `,`, CR, LF) are percent-encoded, and RFC 4180 quoting applies to any field with a comma, quote or line break. Lines end with `\n`.

```
ref,total,ccy,segments
GAMMA-D20260101-I0001,252.57,EUR,VY1000:Vueling:LIS:FCO:1767275400:1767297600
```

Empty payload: the header line only.

#### Environment variables

| Variable | Required | Default | Meaning |
|---|---|---|---|
| `MOCK_PROVIDER_ID` | yes | none | `ALPHA`, `BETA` or `GAMMA`. Sets which provider's itineraries and prices are served and the offer id prefix. |
| `MOCK_FORMAT` | yes | none | `JSON`, `XML` or `CSV`. Selects the wire format. |
| `MOCK_SEED` | no | `42` | Seed of the catalogue. Use the same value in all three mocks so they share one catalogue. |
| `MOCK_START_DATE` | no | `2026-01-01` | First day of the Catalogue Window, an ISO-8601 date. Use the same value in all three mocks. |
| `MOCK_DAYS` | no | `7` | Number of days in the Catalogue Window, an integer from 1 to 31. Use the same value in all three mocks. |
| `MOCK_MIN_ITINERARIES_PER_DAY` | yes | none | Lower bound of itineraries per day, an integer from 1 to 1,000,000. Use the same value in all three mocks. |
| `MOCK_MAX_ITINERARIES_PER_DAY` | yes | none | Upper bound of itineraries per day, an integer from the minimum to 1,000,000. Use the same value in all three mocks. |
| `SERVER_PORT` | no | `8080` | Port inside the container. |

`docker-compose.yml` sets `MOCK_SEED=42`, `MOCK_START_DATE=2026-01-01`, `MOCK_DAYS=1`, `MOCK_MIN_ITINERARIES_PER_DAY=1` and `MOCK_MAX_ITINERARIES_PER_DAY=1` explicitly and identically in the three mock services, so the demo catalogue is one itinerary: `LIS` to `FCO` on 2026-01-01.

If a setting is missing or invalid, startup fails with a message naming the variable, and the container exits. Examples:

- `MOCK_FORMAT must be one of JSON, XML, CSV but was 'X'`
- `MOCK_START_DATE must be an ISO-8601 date but was 'tomorrow'`
- `MOCK_DAYS must be an integer between 1 and 31 but was '32'`
- `MOCK_MIN_ITINERARIES_PER_DAY is required` (and the same for `MOCK_MAX_ITINERARIES_PER_DAY`; both are named when both are missing)

#### Configurable volume

`MOCK_MIN_ITINERARIES_PER_DAY` and `MOCK_MAX_ITINERARIES_PER_DAY` set how many itineraries each mock serves on each day of the Catalogue Window. Rules:

- Both are mandatory. There is a single generation path and no default: a mock started without both values fails at startup naming the missing variable(s). The spec 001 generator (200 to 999 flights per day) was removed, so its range no longer applies.
- Each value is at most 1,000,000 per day. Each provider draws, for each day, its own count between the minimum and the maximum, from the seed and the date, and serves exactly that many itineraries that day. The three mocks draw different counts, so with 100 to 200 a mock may return 130 itineraries and another 171.
- The counts size a shared pool of itineraries, `max(largest count, 20/37 of the sum of the counts)`, about 1.6 times one provider's count. Each provider takes its count from the pool, so providers overlap on about half of what they serve; an itinerary the pool holds is served by at least one provider.
- Split of one day's pool of `n` itineraries: with 1 to 9, all are direct. From 10, exactly 6 are deliberately invalid (one per defect kind), `max(2, n/5)` are connections, and the rest are direct.
- The coverage guarantees (several providers per itinerary, every invalid kind present, direct and connecting both present) only hold when the day's pool has 10 or more itineraries, which is always the case when the minimum is 10 or more. Below that, a day may lack some kinds.

Each container generates its own catalogue in memory at startup, so three mocks started with the same seed, window and volume values hold identical catalogues. `docker-compose.yml` sets both values to 1 and `MOCK_DAYS=1` on all three mocks, which gives the single-itinerary catalogue of the demo: `LIS` to `FCO` on 2026-01-01 with seed 42. To run with more data, edit the values in `docker-compose.yml` (the same on all three mocks) and rebuild:

```sh
docker compose up --build -d --wait
curl 'http://localhost:8081/itineraries'   # the one itinerary: LIS to FCO on 2026-01-01
curl 'http://localhost:8080/api/itineraries?origin=LIS&destination=FCO&date=2026-01-01'
```

The three mocks offer this one itinerary at three different prices (230.65, 224.67 and 252.57), but the backend returns it once: the cheapest offer (Beta, 224.67) at the final price 235.90 with the default 5% markup (see section 3.1 and section 4.4). Changing the volume, the seed or the window changes the catalogue, so the demo route must be read again with the call without filters.

Memory and time. Measured in 2026 on an Apple M1 Pro (10 CPUs, 32 GiB, macOS, OpenJDK 25.0.3 Temurin) with `mvn test -Dtest=CatalogueMeasurementTest -Dmock.measure=true`:

- Measured before the per-provider counts (a pool of 1,000,000; the pool is now about 1.6 times larger for the same setting, so expect about 1.6 times the time and heap): 1,000,000 itineraries for one day take about 1.0 to 1.1 s to generate, plus about 0.11 to 0.15 s to build the `FlightSearch`, and about 440 MiB of live heap after GC. The run worked with `-Xmx768m`; lower values were not tried.
- 2,000 itineraries per day for 31 days take well under a second. A test asserts less than 10 s.
- Memory grows roughly linearly with days times itineraries. 31 days at 1,000,000 would need roughly 31 x 440 MiB. That is an extrapolation, not a measurement.
- In a container the JVM defaults to about a quarter of the container memory. For large volumes set `JAVA_TOOL_OPTIONS=-Xmx...` and the container memory limit together, or use fewer days.
- Responses to unfiltered or busy-route requests become very large. Reading them whole under one deadline in the backend is work for the large-dataset spec.

#### Invalid itineraries

Spec 008 extended the defect kinds from three to six, so that every validation rule of section 3.2 has an invalid itinerary to catch. Each invalid itinerary has two segments. Its first segment is a normal direct flight, and the second one is built as follows (times in minutes after the first arrival, `hub` is the first destination):

| Defect kind | Second segment | Rule it breaks (default thresholds) |
|---|---|---|
| `SECOND_LEG_BEFORE_FIRST_ARRIVAL` | Departs 10 to 50 minutes before the first arrives. | `OVERLAPPING_SEGMENTS` |
| `SHORT_LAYOVER` | Departs 5 to 29 minutes after the first arrives. | `LAYOVER_TOO_SHORT` |
| `AIRPORT_MISMATCH` | Leaves from an airport other than `hub`, 60 to 180 minutes after the first arrives. | `BROKEN_ROUTE` |
| `LONG_LAYOVER` (new) | Departs 13 to 24 hours after the first arrives. It may land on the next day, which does not move the itinerary from its catalogue day. | `LAYOVER_TOO_LONG` |
| `ARRIVAL_BEFORE_DEPARTURE` (new) | Departs 60 to 180 minutes after the first arrives, and arrives 10 to 59 minutes before it departs. | `ARRIVAL_NOT_AFTER_DEPARTURE` |
| `SAME_ORIGIN_AND_DESTINATION` (new) | Leaves from `hub` 60 to 180 minutes after the first arrives, and lands at `hub`. | `SAME_ORIGIN_AND_DESTINATION` |

- From 10 itineraries a day each day has exactly one invalid itinerary of each kind. Below 10 a day has none (see "Configurable volume").
- Valid connecting itineraries keep a layover from 45 minutes to 6 hours, so they pass the default 30 minute and 12 hour thresholds. The valid itineraries of a day break no rule.
- Each invalid itinerary is offered by at least one provider. All three writers (JSON, XML, CSV) serialise the new shapes.
- Days of 10 or more itineraries have a different catalogue from spec 007, because six invalid itineraries are reserved instead of three. The compose stack (one itinerary a day) is not affected.

Manual demo. The compose stack has too few itineraries to contain a defect, so start the mocks with at least 10 per day. In `docker-compose.yml` set `MOCK_MIN_ITINERARIES_PER_DAY` and `MOCK_MAX_ITINERARIES_PER_DAY` to 10 or more, the same on all three mocks, then rebuild:

```sh
docker compose up --build -d --wait
curl 'http://localhost:8081/itineraries?date=2026-01-01'          # Alpha still lists its invalid itineraries
curl 'http://localhost:8080/api/itineraries?origin=<ORIGIN>&destination=<DESTINATION>&date=2026-01-01'
```

Take `<ORIGIN>` and `<DESTINATION>` from a connecting itinerary of the Alpha response whose segments break a rule, for example a second leg that departs before the first arrives. The mock still returns it, but the backend response has no offer with that `itineraryId`. To see why, run the backend with the `com.ota.domain.SearchFlights` logger at `DEBUG` and read the log line of section 3.2. The mocks are not validated and keep serving invalid itineraries, which is what makes the demo possible.

#### Latency and failure simulation

Delivered by spec 009. Each mock can delay its search responses and answer some of them with HTTP 500, so the backend can later be tested against slow and failing providers. With no configuration the delay is 0 and the failure share is 0, so the mock behaves as before.

| Variable | Default | Range | Meaning |
|---|---|---|---|
| `MOCK_MIN_LATENCY_MS` | `0` | 0 to `MOCK_MAX_LATENCY_MS` | Lowest delay, in milliseconds, per search response. |
| `MOCK_MAX_LATENCY_MS` | `0` | `MOCK_MIN_LATENCY_MS` to 60,000 | Highest delay, in milliseconds, per search response. |
| `MOCK_FAILURE_PERCENT` | `0` | 0 to 100, decimals allowed | Target share of search requests answered with HTTP 500. |
| `MOCK_FAULT_SEED` | `42` | any 64-bit integer | Fixes the sequence of decisions. Separate from `MOCK_SEED`. |

- Each valid search request gets a delay drawn between the minimum and the maximum (exactly the minimum when both are equal) and an outcome, success or HTTP 500 with the plain-text body `simulated provider failure`. The delay applies to both outcomes, as a real unreliable provider answers an error after a while.
- Faults apply only to `GET /itineraries` after its parameters are validated. A request with an invalid parameter answers 400 at once, takes no request number and is not delayed. `GET /health` is never delayed and never fails.
- A succeeding request returns the same body as before this spec.
- Invalid settings stop startup with a message that names the variable, like the volume settings. The effective settings are logged once at startup at `INFO`, and each decision at `DEBUG`.

Lone minimum or maximum. A blank bound takes its default of 0. A lone `MOCK_MAX_LATENCY_MS=500` therefore means a range of 0 to 500 ms. A lone `MOCK_MIN_LATENCY_MS=500` is rejected at startup, because the maximum (0) is below the minimum.

Reproducibility guarantee:

- The decision for a request depends only on `MOCK_FAULT_SEED` and the request number, the position of the request in the order the mock received it (1, 2, 3, ...). Two mocks with the same fault settings given the same number of sequential requests return the same delays and outcomes call by call.
- For concurrent requests the set of decisions is the same as for the same number of sequential requests, but which request receives which number is arrival order and is not guaranteed.
- A failure is not tied to a route, date or filter. The same query can succeed once and fail the next time.

Example, a mock with a delay of 200 to 800 ms and 30% failures:

```sh
MOCK_MIN_LATENCY_MS=200 MOCK_MAX_LATENCY_MS=800 MOCK_FAILURE_PERCENT=30 MOCK_FAULT_SEED=101
```

The backend copes with slow and failing providers through the shared deadline, partial results and the 503 response described in section 5. Spec 010 proves this against these faulty mocks with integration tests.

### 4.2 Ports and adapters

Delivered by spec 002. The backend can call the three mock providers and turn their different payloads into one common model. Nothing calls the adapters yet: spec 003 consumes the port. The HTTP client choice is recorded in [ADR 0003](docs/adr/0003-provider-http-client.md).

```mermaid
flowchart LR
  subgraph domain[com.ota.domain]
    FP[FlightProvider port]
    PO[ProviderOffer model]
    EX[ProviderParsingException / ProviderCommunicationException]
  end
  subgraph infra[com.ota.infrastructure.provider]
    H[HttpFlightProvider]
    PP[ProviderPayloadParser]
    AJ[AlphaJsonParser]
    BX[BetaXmlParser]
    GC[GammaCsvParser]
  end
  H -. implements .-> FP
  H --> PP
  AJ -. implements .-> PP
  BX -. implements .-> PP
  GC -. implements .-> PP
  H -->|"GET /itineraries, body streamed"| M[(mock-alpha / beta / gamma)]
```

#### Common model and port (`com.ota.domain`)

| Type | Meaning and rules |
|---|---|
| `ProviderId` | Enum `ALPHA`, `BETA`, `GAMMA`. |
| `Money` | `amount` (`BigDecimal`, not negative, always scale 2) and `currency` (three upper-case letters). An amount with more than two decimals is rejected, never rounded. |
| `FlightSegment` | `carrierCode`, `carrierName`, `flightNumber`, `origin`, `destination`, `departure`, `arrival`. Carrier and airport codes are trimmed and upper-cased. Airports are three letters. The flight number must start with the carrier code (`VY1035` for carrier `VY`). Times are `Instant`, so always UTC. |
| `ProviderOffer` | `provider`, `offerId`, `segments` and `price`. Segments are non-empty, in travel order and copied immutably. Error messages name the offer id and the field. |
| `FlightSearch` | `origin`, `destination` (three letters, upper-cased) and `date` (`LocalDate`). |
| `FlightProvider` | The port: `ProviderId id()` and `List<ProviderOffer> search(FlightSearch)`. It returns an empty list only when the provider answered and nothing matched. |

The model is minimal on purpose. Itinerary identity, cheapest selection and markup were added by spec 007 (section 3.1) and validation rules were added by spec 008 (section 3.2). The domain imports no JSON, XML or HTTP types, which `ArchitectureTest` now enforces: `com.ota.domain` must not depend on `tools.jackson`, `com.fasterxml`, `javax.xml`, `jakarta.xml` or `org.springframework.web`, and those types may only be used from `com.ota.infrastructure`.

#### Adapter and parser structure (`com.ota.infrastructure.provider`)

The three providers differ only in payload format, so there is one adapter class and three parsers instead of three copies of the transport code.

- `HttpFlightProvider` implements `FlightProvider`. It calls the provider with `RestClient.exchange`, passes the response `InputStream` to a `ProviderPayloadParser` and translates HTTP failures (see the error contract). The "Alpha, Beta and Gamma adapters" are this class built with the matching parser. An empty body is passed to the parser as an empty string and is rejected there.
- There is no declarative HTTP interface any more. Spec 016 removed `ProviderHttpApi` (`@HttpExchange`): it returned the whole body as a `String`, which cannot be streamed. `HttpFlightProvider` now builds the `GET /itineraries` request (`origin`, `destination` and `date` as ISO-8601 text) on a `RestClient` per provider with its own base URL, and reads the body as a stream inside `exchange`. It adds no dependency. The change is recorded in [ADR 0003](docs/adr/0003-provider-http-client.md) and [ADR 0014](docs/adr/0014-large-volume-miss-path.md).
- `ProviderPayloadParser` turns a payload into `ProviderOffer` values, or throws. `parse(InputStream, Consumer<ProviderOffer>)` emits each offer as soon as it is read, and `parse(String)` is a collecting wrapper over it. Each parser is a pure function that can be tested on a fixture string.

| Parser | Format | How it reads the payload |
|---|---|---|
| `AlphaJsonParser` | JSON | Jackson 3 (`tools.jackson`) tree. The root must be an array. The price is read as `BigDecimal`, never as `double`. Instants use `Instant.parse`. |
| `BetaXmlParser` | nested XML | StAX with DTDs and external entities disabled, so a `DOCTYPE` is not resolved and fails as a parsing error. The price is `Total/@minor` in minor units, converted with `BigDecimal.valueOf(minor, 2)`. Date-times use `yyyyMMdd'T'HHmm'Z'`. The flight number is `Airline/@code` plus `Number`. Slices are ordered by `@seq`, not by document order, and a missing or duplicate `seq` is an error. |
| `GammaCsvParser` | CSV-like | A small RFC 4180 record reader, header check `ref,total,ccy,segments`, segments split on `\|` and parts on `:`, each part percent-decoded. Times are epoch seconds and the price is read with `new BigDecimal(String)`. There is no carrier code field, so the carrier code is the first two characters of the flight number. |

`ParsingSupport` is a package-private helper shared by the three parsers. It turns missing items, unconvertible values and domain `IllegalArgumentException`s into one error shape. Parsers convert wire notations and do not repeat domain rules: the domain constructors validate and the parsers translate the failure.

A parser returns every offer or fails. One bad offer fails the whole payload, so the caller never sees a partial or silently wrong list.

#### Error contract

Both exceptions are unchecked and live in the domain. They carry domain terms only.

| Situation | Result |
|---|---|
| 2xx with the format's empty payload (`[]`, `<Results/>`, header only) | Empty list. |
| Malformed payload (invalid JSON, ill-formed XML, unterminated CSV quote, DTD in Beta) | `ProviderParsingException`. |
| Missing required item, unconvertible value, or value the domain rejects | `ProviderParsingException` naming the provider, the field and the offending value, with the location (JSON path, element path, offer reference or CSV line) in `location()`. |
| Completely empty body (zero bytes) | `ProviderParsingException`. It is not a valid payload in any format. |
| Non-2xx HTTP status (404, 500) | `ProviderCommunicationException` with the provider id and `httpStatus()` set. |
| I/O failure (connection refused, DNS failure) | `ProviderCommunicationException` with the provider id, empty `httpStatus()` and the cause. |

A failure is never reported as an empty list. `HttpFlightProvider` lets `ProviderParsingException` through untouched and does not retry. Spec 010 will map these exceptions to provider statuses.

#### Configuration

| Property | Environment variable | Default | Docker Compose value |
|---|---|---|---|
| `providers.alpha-base-url` | `PROVIDERS_ALPHA_BASE_URL` | `http://localhost:8081` | `http://mock-alpha:8080` |
| `providers.beta-base-url` | `PROVIDERS_BETA_BASE_URL` | `http://localhost:8082` | `http://mock-beta:8080` |
| `providers.gamma-base-url` | `PROVIDERS_GAMMA_BASE_URL` | `http://localhost:8083` | `http://mock-gamma:8080` |

- Defaults in `application.yml` match the mock host ports, so a backend run on the host works against `docker compose` mocks. Inside Compose the URLs use the service name and the container port, not the host ports.
- `ProvidersProperties` binds the three values. `ProvidersConfiguration` validates each one (absolute, scheme `http` or `https`, host present), then builds one `RestClient` and one `HttpFlightProvider` per provider, and exposes three `FlightProvider` beans.
- A missing or invalid URL stops startup with a message that names the setting, for example `providers.alpha-base-url must be an absolute http(s) URL but was 'localhost:8081'`.
- In `docker-compose.yml` the `backend` service now depends on the three mocks with `condition: service_healthy`.

#### Deferred

The adapters are deliberately plain. These are not implemented here:

- Per-provider timeout policy. The `RestClient` is built on a `JdkClientHttpRequestFactory` whose connect and read timeouts both equal `search.provider-timeout` (see `ProvidersConfiguration`), so a hanging provider ends its own call instead of blocking the thread indefinitely. There is one value for everything: no separate connect and read settings, and no per-provider values. Spec 010 decides whether to tune them and adds partial results.
- Retries and circuit breaking. There is no retry: one failed call is one `ProviderCommunicationException`. Spec 010 decides the policy.
- Streaming. Delivered by spec 016: the body is parsed incrementally and offers go to the store as they are read (section 9.2). A-15 records the change.

### 4.3 Real-time aggregation flow

Delivered by spec 003, extended by spec 007. `SearchFlights` (in `com.ota.domain`) queries all configured providers at the same time and returns the offers of those that answered, plus one outcome per provider. Since spec 007 the offers are then reduced to one per itinerary and priced with the markup (section 3.1), so the result holds `PricedItinerary` values and not provider offers. The provider calls, deadline and outcomes described here are unchanged. The Search API (section 4.4, spec 004) is its only caller and exposes it over HTTP. The concurrency model is recorded in [ADR 0004](docs/adr/0004-concurrency-model.md).

```mermaid
sequenceDiagram
  participant C as Caller
  participant S as SearchFlights
  participant X as Virtual-thread executor
  participant A as FlightProvider ALPHA
  participant B as FlightProvider BETA
  participant G as FlightProvider GAMMA

  C->>S: search(FlightSearch)
  Note over S: start = now, deadline = start + providerTimeout
  S->>X: submit one call per provider
  par one virtual thread per provider
    X->>A: search(FlightSearch)
  and
    X->>B: search(FlightSearch)
  and
    X->>G: search(FlightSearch)
  end
  A-->>S: offers (SUCCESS)
  B-->>S: RuntimeException (FAILED)
  Note over S,G: GAMMA does not answer before the deadline
  S->>X: cancel(true) on the GAMMA call (interrupt)
  S-->>C: AggregatedResult(ALPHA offers, [ALPHA SUCCESS, BETA FAILED, GAMMA TIMED_OUT])
```

The diagram shows the provider calls only. After the calls, spec 008 drops the invalid offers (section 3.2), then spec 007 selects the cheapest offer per itinerary and applies the markup before returning.

#### Behaviour

- One call per provider is submitted to an injected `ExecutorService`, then the caller collects the results in configured provider order. Because all calls run at once, the total time is bounded by the slowest answering provider or the deadline, not by the sum of the calls.
- There is one shared deadline for the whole search, `start + providerTimeout`, not one timeout per provider. Each wait uses the time left until that deadline (never below zero), so a provider that is already finished is still collected after the deadline has passed.
- Each provider ends in exactly one `ProviderOutcome` (`provider`, `status`, `elapsed`):

| Status | When | Offers |
|---|---|---|
| `SUCCESS` | The provider returned a list, including an empty one. | Included. |
| `FAILED` | The provider threw a `RuntimeException` (for example `ProviderCommunicationException` or `ProviderParsingException`), or the call failed with another exception. | Left out. |
| `TIMED_OUT` | The provider had not answered when the shared deadline passed. Its `elapsed` is the configured timeout. | Left out. |

- Graceful degradation: a failed or slow provider never fails the search. Its offers are left out, the cause is logged at `WARNING` with the provider id and elapsed time, and the outcome tells the caller what happened. If every provider fails, the result has no offers and three non-`SUCCESS` outcomes, and `search` does not throw. The Search API turns that case into a 503 (section 4.4).
- The offers are collected in the configured provider order (`ALPHA`, `BETA`, `GAMMA`, sorted by id in the composition point), and the offers of one provider keep the order it returned. This collected list is the input of the cheapest selection of spec 007, which orders its result by the first appearance of each itinerary. The result is the same for the same answers however the calls interleave.
- Interruption: if the calling thread is interrupted while it waits, all pending calls are cancelled, the interrupt flag is restored and `SearchInterruptedException` is thrown. This is the only way `search` fails.
- Cancelling a call after the deadline interrupts its thread, so the thread is released when the provider code reacts to the interrupt. The HTTP adapters also have connect and read timeouts equal to `search.provider-timeout` plus a 2 s margin (see section 5.5), so a call blocked in non-interruptible I/O keeps its virtual thread for about one timeout at most. This does not delay the response, because the search stops waiting at the deadline.

#### Executor

- `SearchConfiguration` (`com.ota.infrastructure.search`) creates the executor with `Executors.newThreadPerTaskExecutor` over a virtual-thread factory, named `provider-call-0`, `provider-call-1` and so on. Provider calls are blocking I/O, so a virtual thread per call needs no pool sizing or queue.
- The executor is injected into `SearchFlights`, which does not close it. The Spring context closes it on shutdown (`destroyMethod = "close"`).
- `SearchFlights` is framework-free and depends only on the `FlightProvider` port, so `ArchitectureTest` keeps passing. The wiring (providers sorted by id, executor, timeout) happens in `SearchConfiguration`.

#### Configuration

| Property | Environment variable | Default | Meaning |
|---|---|---|---|
| `search.provider-timeout` | `SEARCH_PROVIDER_TIMEOUT` | `PT6S` | Shared deadline for one search, an ISO-8601 duration. |
| `pricing.markup-percent` | `PRICING_MARKUP_PERCENT` | `5` | OTA markup in percent, applied to the cheapest base price of each itinerary (spec 007, section 3.1). |

A missing, zero or negative timeout stops startup with a message that names the setting, for example `search.provider-timeout must be a positive duration but was 'PT0S'`. `SearchFlights` itself also rejects a null, empty or duplicated provider list, a null executor, a non-positive timeout and a null markup.

`pricing.markup-percent` must be a number from 0 to 100, with `0` meaning no markup. `PricingProperties` binds it and `SearchConfiguration` builds the `Markup`. A negative value, a value over 100 or an empty value stops startup with a message that names the setting and the value, for example `pricing.markup-percent must be between 0 and 100 but was '100.01'`. A value that is not a number fails in Spring binding, whose message also names the property and the value.

#### Not yet available

- Retries, a circuit breaker and metrics: not implemented, by decision (section 5 and [ADR 0008](docs/adr/0008-provider-resilience-policy.md)). Separate or per-provider timeout settings do not exist. The HTTP connect and read timeouts are derived from `search.provider-timeout` (section 5.5).
- Validation of itineraries is delivered by spec 008 (section 3.2).

### 4.4 Search API

Delivered by spec 004, extended by spec 014 (filters), spec 007 (one offer per itinerary at the final price) and spec 012 (stored result set) and spec 013 (keyset pagination). The backend exposes the aggregated search of section 4.3 over HTTP. The controller is a thin delivery adapter in `com.ota.infrastructure.web`: it validates the query parameters, calls the `FlightSearcher` port once (the live `SearchFlights`, or `CachedFlightSearch` wrapping it, section 7) and maps the `AggregatedResult` to DTO records. Domain records are never serialised, so the API contract can change independently of the domain. The error format decision is recorded in [ADR 0005](docs/adr/0005-api-error-format.md).

#### Endpoint

`GET /api/itineraries?origin=<IATA>&destination=<IATA>&date=<yyyy-MM-dd>[&maxPrice=<amount>][&carrier=<code>]...[&cursor=<cursor>]`

Other methods get 405, except `HEAD`, which Spring answers from the `GET` mapping. The old `/api/flights/search` path is not served.

| Parameter | Required | Rule |
|---|---|---|
| `origin` | yes | Three letters, any case. Searched upper-cased (`zrh` becomes `ZRH`). |
| `destination` | yes | Three letters, any case. Searched upper-cased. Must differ from `origin` after case normalisation. |
| `date` | yes | A real calendar date in `yyyy-MM-dd` (`2026-02-30` is rejected). |
| `maxPrice` | no | Highest final price to return, inclusive. Digits with an optional point and one or two decimals (`200`, `200.5`, `200.00`), up to ten integer digits. See "Filters" below. |
| `carrier` | no | A carrier code of one to three letters or digits, any case. Repeat the parameter for several carriers (`carrier=VY&carrier=IB`), up to 10 distinct codes. See "Filters" below. |
| `cursor` | no | An opaque token taken from `page.nextCursor` or `page.previousCursor` of an earlier response. It returns the adjacent Page of the same stored result set, with no provider call. It must belong to the same `origin`, `destination`, `date`, `maxPrice` and `carrier` values. Rules and errors are in section 8. |

Validation (`SearchRequestParser`):

- A missing, empty or whitespace-only parameter gives `MISSING_PARAMETER`.
- An airport value that is not three letters gives `INVALID_AIRPORT_CODE`, and equal origin and destination give `SAME_AS_ORIGIN`. A bad date gives `INVALID_DATE`.
- All invalid parameters are reported in one 400 response.
- The domain `FlightSearch` requires all three values, and `HttpFlightProvider` always sends all three to the providers.

All three parameters stay mandatory: spec 011 was reduced to the route column and does not change the search contract. One route at large mock volumes still returns every matching offer in one response. See A-46.

Unknown query parameters are ignored. The filters are described in the next subsection. Pagination is described below and in section 8.

#### Filters (spec 014)

Two optional filters narrow the stored result set. The decision and its alternatives are recorded in [ADR 0012](docs/adr/0012-search-filters.md).

| Filter | Semantics |
|---|---|
| `maxPrice` | An offer matches when its final price (markup included) is less than or equal to the value. The comparison is inclusive, so an offer at exactly the value matches, and `maxPrice=0` is valid. The base price is never compared or exposed. The value is rescaled to two decimals, so `200` and `200.00` are the same filter. |
| `carrier` | An offer matches when at least one of its segments is flown by one of the requested carriers (any-segment semantics). An offer with a requested carrier on one leg and another carrier on the next still matches. "Only these airlines" cannot be expressed. Codes are upper-cased and de-duplicated, so order, case and repeats do not matter. An offer that matches several requested carriers is returned once. |

- Both filters together are an AND: an offer must satisfy the price bound and the carrier condition. Absent filters add no constraint, and a request without them behaves as in spec 013.
- Filters are not part of the Search_Key. One stored set serves every filter combination, so changing a filter on a stored route calls no provider (section 7.2). A filter that matches nothing gives 200 with an empty `offers`, `page.size` 0, both cursors `null` and the stored `providers`.
- The filter is applied in the database before the keyset condition and the limit, so every Page except the last is full and `page.nextCursor` is `null` only on the last matching Page.
- With the store disabled, or when the store fails and the search falls back to the live result, the same filter is applied in memory (`OfferFilter.matches`) to the full live result. The answer holds the same offers as the database path, and `PostgresResultStoreFilterEquivalenceTest` checks that the two agree over generated sets.

Validation, in `SearchRequestParser`, before any store or provider call, and reported together with the other parameter errors in one 400:

| Code | Parameter | When |
|---|---|---|
| `INVALID_MAX_PRICE` | `maxPrice` | The value is empty or blank, negative, has more than two decimals, has an exponent or sign, is not a number, or has more than ten integer digits. |
| `INVALID_CARRIER` | `carrier` | Any value is empty, longer than three characters or not a letter or digit, or more than 10 distinct codes are sent. |

Cursor binding. The cursor payload moved from version 1 to version 2 and now holds the Max_Price (`m`, a string or `null`) and the sorted carrier codes (`c`). The signature is still checked first. A cursor with another version, or with an unexpected set of fields, answers 400 `INVALID_CURSOR`, so cursors of spec 013 stop working when this spec is deployed (A-56). The controller compares the filter in the cursor with the filter of the request, by value, before the store is read. A cursor sent with another filter answers 400 `INVALID_CURSOR`, so a Page cannot be mixed with another filtered sequence. The next and previous cursors of a response carry the filter of that Page. To change a filter the client searches again, without a cursor.

Carrier_Index. Migration `V2__offer_carrier_price.sql` adds a `final_price` column to `offer_carrier` (backfilled from `offer`, then `not null`) and the index `offer_carrier_keyset_idx` on (`result_set_id`, `carrier_code`, `final_price`, `offer_id`). The save writes the offer's final price into each of its carrier rows. The price is denormalised so that the carrier index alone yields the order. `PostgresResultStore.readPage` uses three fixed SQL shapes, with bound parameters only and no `OFFSET`:

| Filter | Query |
|---|---|
| No carrier (with or without `maxPrice`) | The keyset query of section 8.2 on `offer`, with `final_price <= ?` as an extra condition. It uses `offer_keyset_idx`. |
| One carrier | An ordered range scan of `offer_carrier_keyset_idx` for that carrier, limited to the Page size plus one, joined to `offer` by primary key for those rows. |
| Several carriers | One ordered branch per carrier, each limited to the Page size plus one rows, merged with `UNION` (which drops the copies of an offer that matches several carriers), ordered, limited again and joined to `offer`. |

The branches are bounded: at most 10 carriers, each reading at most Page size plus one rows, so the rows read depend on the Page size and the number of carriers, not on the size of the set or the rarity of the carrier. Limiting each branch loses nothing, because an offer among the first Page size plus one merged matches is among the first Page size plus one rows of every branch that holds it (ADR 0012). `PostgresResultStoreFilterPlanTest` asserts with `EXPLAIN`, on a set of 200,000 offers with a rare carrier, that the one-carrier query uses `offer_carrier_keyset_idx` with no sort node. The total cost is one extra column and index on `offer_carrier`, so a save writes slightly more.

#### Pages (spec 013)

While the result store is enabled (`result-store.enabled=true`, the default), `offers` holds one Page: at most `result-store.page-size` entries (default 25), ordered by final price ascending, then `itineraryId` ascending. The order is fixed and no parameter changes it. The `page` field carries the cursors to the neighbouring Pages, and a request with a `cursor` returns that Page from the stored set. The same order and page size apply to a live answer, a cached answer and a cursor answer, so the response does not change shape with the cache state. `providers` is unchanged and, for a cached answer or a cursor answer, holds the stored statuses of the aggregation that built the set (section 7). A search without a `cursor` follows the cache flow of section 7. A request with a `cursor` never calls a provider. The order, the cursor, the 410 decision and the reasoning are in section 8.

With the store disabled (`result-store.enabled=false`) the API behaves as before spec 012: `offers` holds the full live result in order of first appearance (see the `offers` row below), `page.size` is the number of offers, both cursors are `null`, and any `cursor` is answered with 400 `INVALID_CURSOR`. A route with more offers than the page size is still read whole from the providers on a miss (A-46, spec 016).

#### Response (200, `application/json`)

The body is an object so later specs can add fields without breaking clients.

| Field | Meaning |
|---|---|
| `offers` | One entry per distinct itinerary. With the store enabled, one Page in final price then `itineraryId` order (see Pages above). With the store disabled, all itineraries in order of the first appearance of each in the aggregation (providers `ALPHA`, `BETA`, `GAMMA`, each in the order it returned). Empty when nothing matched. |
| `offers[].provider` | `ALPHA`, `BETA` or `GAMMA`: the provider of the cheapest offer for the itinerary. |
| `offers[].offerId` | The offer id of the cheapest offer, for example `BETA-D20260101-I0001`. |
| `offers[].itineraryId` | The stable identity of the itinerary (section 3.1), for example `VY|VY1000|LIS|FCO|2026-01-01T13:50:00Z`. |
| `offers[].price` | `{ "amount", "currency" }`. `amount` is the final price: the cheapest base price plus the markup, a JSON number with two decimals and no floating-point error. `currency` is copied unchanged from the provider offer. The base price and the markup percent are not in the response. |
| `offers[].segments[]` | Ordered flight segments: `carrierCode`, `carrierName`, `flightNumber`, `origin`, `destination`, `departure`, `arrival`. Times are ISO-8601 UTC instants. |
| `page` | Always present. Describes the Page held by `offers`. There is no total count. |
| `page.size` | The number of entries in `offers`. |
| `page.nextCursor` | The `cursor` value that returns the following Page, or `null` when this is the last Page. |
| `page.previousCursor` | The `cursor` value that returns the preceding Page, or `null` when this is the first Page. |
| `page.stale` | `true` when every provider failed and the Page comes from an expired stored set within the stale window. Such a Page has no cursors. `false` otherwise. |
| `providers` | One entry per provider, always present, also when `offers` is empty. |
| `providers[].provider` | `ALPHA`, `BETA` or `GAMMA`. |
| `providers[].status` | `SUCCESS`, `FAILED` or `TIMED_OUT` (see section 4.3). |
| `providers[].elapsedMs` | Time of the provider call in milliseconds. For `TIMED_OUT` it is the configured timeout. |

A provider that fails or times out does not fail the request: the answer is still 200 with the offers of the other providers and that provider's status. Prices are in euros by project assumption. The API does not convert or validate currencies.

#### When the API answers 200 and when 503

The use case tolerates failing or slow providers (spec 003) and reports a status per provider (spec 004). Spec 010 uses those statuses to separate "no flights" from "could not search".

| Provider outcomes | Answer |
|---|---|
| At least one provider is `SUCCESS` (the others may be `FAILED` or `TIMED_OUT`) | 200 with the offers of the providers that answered. |
| At least one provider is `SUCCESS` and nothing survived validation or deduplication | 200 with an empty `offers` array. |
| Every provider is `FAILED` or `TIMED_OUT` (a total failure) | 503 `ALL_PROVIDERS_UNAVAILABLE`, the Unavailable_Response below. |

The decision uses the outcomes, not the number of offers. A route with no flights is a 200 with an empty list, and a search where no provider could be reached is a 503.

#### Unavailable response (503, `application/problem+json`)

On a total failure the body is a problem body with a fixed `title` and `detail`, the code `ALL_PROVIDERS_UNAVAILABLE` and a `providers` list. The list has one entry per provider, in the same order and with the same `provider`, `status` and `elapsedMs` fields as `providers` in the 200 response (both are built by the same mapper). There is no `offers` member. The body is built only from provider ids, status names and numbers, so exception messages, class names, stack traces, URLs and provider payloads never reach the client. For a `TIMED_OUT` provider `elapsedMs` is the time until the shared deadline, as in the 200 response.

```
HTTP/1.1 503
Content-Type: application/problem+json
```

```json
{
  "type": "about:blank",
  "title": "All providers unavailable",
  "status": 503,
  "detail": "No provider could be searched. Please try again.",
  "instance": "/api/itineraries",
  "code": "ALL_PROVIDERS_UNAVAILABLE",
  "providers": [
    { "provider": "ALPHA", "status": "FAILED", "elapsedMs": 12 },
    { "provider": "BETA", "status": "TIMED_OUT", "elapsedMs": 6000 },
    { "provider": "GAMMA", "status": "FAILED", "elapsedMs": 9 }
  ]
}
```

`SEARCH_UNAVAILABLE` is the other 503. It is answered when the thread is interrupted while waiting for providers, and it has no `providers` member. A client tells the two apart by `code`. The server also writes one `WARNING` log entry per total failure with the search parameters and the provider statuses (section 5.4).

#### Errors

Errors use RFC 9457 problem details (`application/problem+json`). Bodies never contain exception messages, class names or stack traces.

| Situation | Status | `code` |
|---|---|---|
| One or more invalid parameters | 400 | `INVALID_REQUEST`, with an `errors` entry per invalid parameter |
| Every provider failed or timed out | 503 | `ALL_PROVIDERS_UNAVAILABLE`, with a `providers` list (see above) |
| `cursor` malformed, tampered with, of version 1, for another search or another filter, or sent while the store is disabled | 400 | `INVALID_CURSOR`, no `errors` entries and no cursor content |
| `cursor` of a result set that expired, was deleted or is not ready | 410 | `RESULT_SET_EXPIRED` |
| Search interrupted while waiting, or the store failed while reading a Page for a `cursor` | 503 | `SEARCH_UNAVAILABLE`, no `providers` member |
| Unexpected exception in the use case | 500 | `INTERNAL_ERROR` (the query string and cause are logged) |
| Method other than `GET` or `HEAD` | 405 | Spring default |

Every invalid parameter is reported in one response, and the use case is not called. Each `errors` entry has `parameter`, `code` and `message`. Codes: `MISSING_PARAMETER`, `INVALID_AIRPORT_CODE`, `INVALID_DATE`, `INVALID_MAX_PRICE`, `INVALID_CARRIER` and `SAME_AS_ORIGIN` (reported on `destination`, only when both airport codes are individually valid).

#### Examples

The examples call the backend on port 8080 of the full stack (backend and the three mocks) started with `docker compose up --build`. The first is complete apart from line breaks and indentation. The second comes from the live run of spec 004 and is not trimmed apart from line breaks.

Request, with a lower-case origin:

```
curl -i 'http://localhost:8080/api/itineraries?origin=lis&destination=FCO&date=2026-01-01'
```

Response: the compose catalogue holds one itinerary for this route. The three providers offer it at 230.65 (Alpha), 224.67 (Beta) and 252.57 (Gamma), and the answer has one offer: Beta's, the cheapest, at the final price 235.90 (224.67 plus the default 5% markup, rounded half up). All three providers answered `SUCCESS`. The offer shown is derived from the documented mock prices and the markup rule, not copied from a live run after spec 007; the provider statuses keep the values of the live run of spec 004.

```
HTTP/1.1 200
Content-Type: application/json
```

```json
{
  "offers": [
    {
      "provider": "BETA",
      "offerId": "BETA-D20260101-I0001",
      "itineraryId": "VY|VY1000|LIS|FCO|2026-01-01T13:50:00Z",
      "price": { "amount": 235.90, "currency": "EUR" },
      "segments": [
        {
          "carrierCode": "VY", "carrierName": "Vueling", "flightNumber": "VY1000",
          "origin": "LIS", "destination": "FCO",
          "departure": "2026-01-01T13:50:00Z", "arrival": "2026-01-01T20:00:00Z"
        }
      ]
    }
  ],
  "providers": [
    { "provider": "ALPHA", "status": "SUCCESS", "elapsedMs": 67 },
    { "provider": "BETA", "status": "SUCCESS", "elapsedMs": 64 },
    { "provider": "GAMMA", "status": "SUCCESS", "elapsedMs": 64 }
  ]
}
```

An invalid request, `origin=zz&destination=LIS&date=2026-02-30`, answers 400 with every invalid parameter (`application/problem+json`, not trimmed apart from line breaks):

```json
{
  "detail": "One or more request parameters are invalid.",
  "status": 400,
  "title": "Invalid search request",
  "code": "INVALID_REQUEST",
  "errors": [
    { "parameter": "origin", "code": "INVALID_AIRPORT_CODE", "message": "origin must be a three-letter airport code" },
    { "parameter": "date", "code": "INVALID_DATE", "message": "date must be a real calendar date in yyyy-MM-dd format" }
  ]
}
```

#### Not yet available

- Other filters (duration, departure time, stops) and other sort orders. The sort order is fixed and `maxPrice` and `carrier` are the only filters.
- Rejections through the API: since spec 008 invalid itineraries are removed before the response (section 3.2), but the API does not report rule names or counts. They are only in the debug log.
- Retries, a circuit breaker and metrics: decided against in [ADR 0008](docs/adr/0008-provider-resilience-policy.md) (section 5).
- A dedicated all-providers-failed state on the search page. The page shows its generic error for a 503, as for any other non-2xx status other than 400 and 410.

### 4.5 Frontend

Delivered by spec 006 (minimal search page), updated by spec 014. The frontend has one page, the Search_Page, which replaces the placeholder of spec 000. It has a form with five labelled fields (origin, destination, date and, since spec 014, the optional Max price and Carriers), a results area and the Health_Line from section 1.1 below the title. It shows the offers of section 4.4 exactly as the API returns them, with no grouping, sorting or arithmetic. Since spec 007 each offer is one itinerary at its final price, so the page shows that price as received and uses `itineraryId` as the row key. The response guard now also requires `itineraryId` to be a string. Columns, empty state and provider warning are unchanged.

#### States

The page holds one state, `idle | loading | success | failure`, so an error and a table can never show together.

| State | What the user sees |
|---|---|
| `idle` | The empty form. |
| `loading` | A loading message in a polite live region and a disabled search button. Earlier results are cleared. |
| `success` | The offer count and a table of offers (route, provider, carriers, flight numbers, departure and arrival in UTC, price with two decimals and currency). With no offers and no provider problems, `No results`. |
| `failure` | An error message in an alert region and no table. The form values are kept. |

- Empty fields are rejected in the browser, naming the fields, and no request is sent.
- A 400 lists the messages from the API's `errors`. Any other status, a network failure or an unexpected body gives a generic message. Response bodies and exception text are never shown.
- Starting a search aborts the previous request, and unmounting aborts the current one, so an older and slower answer never replaces a newer one.

#### Filters and paging (spec 014)

Delivered by spec 014, on top of the API of section 4.4. There is no new page and no new dependency.

- Filters. The form has a labelled `Max price` field and a labelled `Carriers` field with the hint "Comma or space separated, for example AA, BA". `parseCarriers` (`SearchForm.tsx`) splits the carriers text on commas and whitespace and drops empty parts. The page does no other validation of either field: it trims the price and sends it as typed, and the backend normalises and validates both, so its messages (`INVALID_MAX_PRICE`, `INVALID_CARRIER`) are shown like any other 400. Empty filters are not sent. Carriers are sent as repeated `carrier` parameters.
- Submitted query. `SearchPage` keeps the query of the last search apart from the form values. Editing the form after a search does not change what Next and Previous request. A paging request is the submitted query plus the cursor, so the filters of the page on screen always travel with its cursor. Submitting the form replaces the submitted query, which discards the cursors of the earlier search.
- Pager. `Pager.tsx` shows `Previous` and `Next` buttons in a `nav` labelled "Pages". A button is enabled only when its cursor (`page.previousCursor`, `page.nextCursor`) is not `null` and no request is running. There is no page number and no total, because the API returns none (A-50, A-55).
- Count. The results show "N offers on this page", with N the number of offers received, not a total.

States added to the table above:

| State | What the user sees |
|---|---|
| Loading (search or paging) | "Searching…" in the live region. The form and the pager are disabled. While paging, the current page stays visible. For a new search the earlier results are cleared. |
| Empty | `No results` when a page has no offers and every provider answered `SUCCESS`. A filter that matches nothing lands here. The pager is still shown, with both buttons disabled. |
| Expired (410) | The message "The results expired. Please search again." in the alert region and no offers, because the stored set behind the cursor is gone (section 8.4). The form keeps its values, so the user searches again from the first Page. |
| Partial notice | The warning of the provider statuses (see below) is shown on every page, first or later, because a cursor answer carries the stored provider statuses of its set. |
| Failed paging request | A message in the alert region, while the page on screen and its pager stay usable. A 410 is the exception: that page is stale and is removed. |

The response guard now also requires `page` (`size` a number, both cursors a string or `null`). The component tests cover the filter inputs and the request they build, carrier parsing, the pager states, paging after the form was edited, cursors discarded by a new search, the 410 message, the empty state, 400 and malformed bodies, the partial notice on later pages and a stale answer being ignored.

#### API call and provider warning

The page calls `fetch` with the relative URL `/api/itineraries?origin=...&destination=...&date=...`. Values are URL-encoded and sent as typed, with no case change, and `maxPrice`, `carrier` and `cursor` are added only when present. The relative path means the page works on any host, with no configured backend address.

Each response carries a status per provider. If any provider is not `SUCCESS`, the page shows a warning that names it and its status, for example `Some providers did not answer: ALPHA (timed out), BETA (failed).` The table is still shown when offers exist. When there are no offers and a provider failed, only the warning is shown, not `No results`.

#### Route column

Delivered by spec 011. The results table has a Route column as its first column, before provider. It is added to the existing columns and replaces none. The text is built from the offer's segments by a pure function, `routeText` in `format.ts`, and is frontend only, with no API change. The search parameters stay `origin`, `destination` and `date`, all mandatory.

- When the segments join (each segment's origin equals the previous segment's destination), the text is the first origin followed by every destination, joined by ` → `. A direct flight reads `BCN → MAD`. One connection reads `BCN → MAD → LHR`.
- When any consecutive pair does not join, the text shows one `origin → destination` pair per segment, in order, separated by `, `, for example `BCN → MAD, LHR → JFK`. The gap is shown, not hidden. This is a defensive display rule, because the itinerary validation rules (spec 008, `BROKEN_ROUTE` in section 3.2) filter such itineraries out.

#### Same-origin proxy

The browser only talks to the frontend container on port 3000. Its nginx serves the built page and proxies `/api/` to `backend:8080` (see section 1.1), so the browser uses one origin and the backend needs no CORS setup.

## 5. Resilience and failure handling

Delivered by specs 003, 004 and 010 together. Spec 003 built the shared deadline, partial results and failure logging in the domain. Spec 004 exposed the provider statuses over HTTP. Spec 010 added the 503 response for a total failure, integration tests against the faulty mocks of spec 009, and the policy decisions in [ADR 0008](docs/adr/0008-provider-resilience-policy.md).

### 5.1 Shared deadline

One deadline per search, `start + search.provider-timeout` (default 6 s), shared by all providers (section 4.3). The calls run at the same time on virtual threads, so the search time is bounded by the deadline plus the time to build the response, however many providers hang. There is no per-provider timeout and no retry budget.

### 5.2 Partial results and provider statuses

- A failed or timed-out provider is left out and the search still answers 200 with the offers of the providers that answered.
- Every search reports one status per provider: `SUCCESS`, `FAILED` (the provider threw, for example on HTTP 500 or an unparsable payload) or `TIMED_OUT` (no answer at the deadline). The statuses are in `providers` of the 200 response and of the 503 response.
- A provider whose offers were all rejected by validation stays `SUCCESS`.

### 5.3 Unavailable response

When no provider is `SUCCESS` the Search API answers 503 `ALL_PROVIDERS_UNAVAILABLE` with the provider statuses (section 4.4). The rule is `AggregatedResult.isTotalFailure()` in the domain, and the status, media type and body shape are decided in the web adapter. `SearchFlights` is unchanged and still returns a result and never throws because of a provider, so the use case tests of spec 003 stay valid. The controller throws a web-layer exception that `ItinerariesExceptionHandler` maps to the problem body, next to the other error bodies of ADR 0005.

### 5.4 Failure logging

- Each failed or timed-out provider is logged at `WARNING` by `SearchFlights` with the provider id, the elapsed time and the cause, once per search.
- A total failure adds one `WARNING` entry from the exception handler with the search parameters and the provider statuses. It has no stack trace, because the causes were already logged per provider.
- Nothing from these logs reaches the client.

### 5.5 HTTP client timeout and the shared deadline

The HTTP connect and read timeouts of the provider adapters are the search timeout plus a 2 s margin (`HTTP_TIMEOUT_MARGIN` in `ProvidersConfiguration`). The margin is there so the shared deadline fires first. Integration tests against the real faulty mocks found the problem it fixes: with the client timeout equal to the search timeout, the two raced, and a slow provider could be reported `FAILED` (client read timeout) instead of `TIMED_OUT`. With the margin, a slow provider is always reported `TIMED_OUT` and the search answers at the deadline. The client timeout still ends an abandoned call by itself, so a thread blocked in non-interruptible I/O is released about one timeout plus the margin after the search started. This does not delay the response, because the search stops waiting at the deadline.

### 5.6 Integration tests against the faulty mocks

`ResilienceScenariosTest` starts the real mock jars as child processes (one per provider and behaviour: healthy, always failing, slow) and a real backend per scenario. Scenarios use only 0 or 100 percent failures and fixed latencies, so the expected statuses are certain. They cover a healthy baseline, Beta failing (200, `FAILED`), Gamma slow (200, `TIMED_OUT`, answered within the timeout plus 1 s), all failing (503, three `FAILED`), all slow (503, three `TIMED_OUT`, within the timeout plus 1 s) and a mix of one failing and two slow (503). The class is skipped with a stated reason when the mock jar is not built. How to run it is in [README.md](README.md).

### 5.7 Decisions of ADR 0008

| Question | Decision | Revisit when |
|---|---|---|
| Baseline | One shared deadline per search, no per-provider extension. | Slow providers need different budgets. |
| Retries | No retry. A retry must fit inside the same deadline, so it only helps fast failures, and it multiplies the load on a provider that is already failing. | Real providers show transient failures that a second attempt within the deadline would fix, and searches are idempotent. |
| Circuit breaker | None. The system is stateless per search and the calls run in parallel, so a broken provider costs the others nothing and a search pays at most one timeout. | Slow providers saturate threads or connections across concurrent searches, or the time budget drops below the timeout. |
| Metrics | Logs only. No monitoring stack exists and each failure logs provider, outcome, elapsed time and cause. | A metrics backend is added, or failure rates must be tracked over time. |
| Response when every provider failed | 503 with a problem body. It separates "could not search" from "no flights" at the HTTP level and tells clients that retrying later is reasonable. Alternatives: keep 200 (every client must read the array) and 502 (describes an invalid upstream response, not a timeout). | A client needs the partial data of a total failure, or the contract gains external consumers who depend on 200. |

## 6. Persistence

Delivered by spec 012. Postgres is the single result store. The stored result set is also the cache (section 7). Query and write tuning was added by spec 016 and is in section 9.

### 6.1 Decision

Postgres 17 holds the outcome of every aggregation. It was chosen over Redis with the Redis Query Engine, over Postgres plus Redis, over an embedded database and over an in-process cache. The full comparison, the access patterns and the rejected options are in [ADR 0009](docs/adr/0009-result-store.md). In short:

- The access patterns are a key lookup, filters on max price and carrier, a sort by price then id, keyset pagination, a bulk write of up to 1M rows and TTL expiry. Postgres serves all of them natively with one index per pattern. Redis would keep up to 1M offers per cached set in RAM, and it has no native TTL for the rows of a relational set, which `expires_at` and a cleanup job cover in Postgres.
- One technology means one thing to run, back up and reason about. No second store is added.
- The Redis RAM estimate is an estimate. It was not measured, and no spike was done. ADR 0009 states the conditions under which Redis would be the better choice.
- The technology is contained behind the `ResultStore` port. The domain knows only `SearchKey`, `ResultSet`, `ReadySetRef` and `PricedItinerary`. A change of store means a new adapter and no change to the domain rules.
- Carriers are stored in a child table, one row per distinct carrier of an offer, so spec 014 can filter on any carrier of an itinerary. The decision is in [ADR 0010](docs/adr/0010-offer-carrier-modelling.md).

### 6.2 Schema and wiring

`PostgresResultStore` (`com.ota.infrastructure.store`) implements `ResultStore` with `JdbcClient` and a Hikari pool. Flyway applies `V1__result_store.sql` at startup, so an empty database gets the schema with no manual step. Wiring is explicit in `ResultStoreConfiguration`, active only when `result-store.enabled=true`. The Boot JDBC and Flyway starters are not used, so with the store disabled there is no `DataSource` and the backend starts with no database.

### 6.3 Data model

```mermaid
erDiagram
  result_set ||--o{ offer : contains
  result_set ||--|{ provider_status : reports
  offer ||--|{ offer_carrier : "operated by"
  result_set {
    uuid id PK
    date search_date
    char3 origin
    char3 destination
    text status "building or ready"
    boolean partial
    int offer_count
    timestamptz created_at
    timestamptz expires_at
  }
  offer {
    uuid result_set_id PK,FK
    text id PK "itinerary id, collate C"
    numeric final_price "scale 2"
    numeric base_price "scale 2"
    char3 currency
    numeric markup_percent
    text provider "winning provider"
    text provider_offer_id
    jsonb segments
  }
  offer_carrier {
    uuid result_set_id PK,FK
    text offer_id PK,FK
    text carrier_code PK
  }
  provider_status {
    uuid result_set_id PK,FK
    text provider PK
    text status
    bigint elapsed_ms
  }
```

| Table | Holds | Key and indexes |
|---|---|---|
| `result_set` | One aggregation: the search key (`search_date`, `origin`, `destination`), `status` (`building` or `ready`), `partial`, `offer_count`, `created_at` and `expires_at`. | Primary key `id`. `result_set_lookup_idx` on (`search_date`, `origin`, `destination`, `created_at desc`) for ready sets only. `result_set_expiry_idx` on `expires_at`. |
| `offer` | One itinerary of the set after deduplication, validation and markup. | Primary key (`result_set_id`, `id`), where `id` is the itinerary id. Keyset index `offer_keyset_idx` on (`result_set_id`, `final_price`, `id`). |
| `offer_carrier` | One row per distinct carrier code of an offer. | No primary key since V5 (it had no reader and cost write time). Since spec 014 (migration V2) also `final_price`, a copy of the offer's final price, and the carrier index `offer_carrier_keyset_idx` on (`result_set_id`, `carrier_code`, `final_price`, `offer_id`). See section 4.4, "Filters". |
| `provider_status` | The outcome of each provider in the aggregation: status and elapsed milliseconds. | Primary key (`result_set_id`, `provider`). |

Since spec 016 only `provider_status` references its parent with `on delete cascade`. The per-row foreign keys of `offer`, `offer_carrier` and `offer_staging` were dropped in V4 because they cost more than half of the bulk write (section 9.2), and a `before delete` trigger on `result_set` deletes the rows of the set from those three tables, so deleting a result set still deletes its offers, carriers, staging rows and statuses. `offer_staging` (V3, unlogged since V4) holds rows during a miss only. The `offer_carrier` primary key was dropped in V5 because no query reads it. In the diagram above the keys and relations of `offer` and `offer_carrier` are logical, not enforced by the database.

Design choices:

- The itinerary id column uses `COLLATE "C"`. SQL order then equals Java `String.compareTo` order for the ASCII ids, so the first answer (sorted in memory) and a cached answer (read through the keyset index) list the same offers in the same order.
- Prices are `numeric(12,2)`, never floating point. `segments` is `jsonb`, read back as a whole and never filtered on.
- A search key is not unique: after an expiry a new set is saved for the same key and the old one stays until cleanup. The lookup index serves the newest ready set.

### 6.4 Provenance

Each offer keeps where its price came from, so a stored price can be explained and a later spec can filter or audit on it:

| Column | Provenance it records |
|---|---|
| `provider` | The provider of the cheapest offer for the itinerary, the winner of the selection of section 3.1. |
| `provider_offer_id` | That provider's own offer id, for example `BETA-D20260101-I0001`. |
| `base_price` | The winning provider's price, before markup. |
| `markup_percent` | The percent applied when the set was built, so the markup of that moment stays visible even if `pricing.markup-percent` changes later. |
| `final_price` | `base_price` with the markup applied, `HALF_UP` to two decimals. This is the price the API returns. |
| `result_set.created_at` | When the aggregation ran. |
| `provider_status` rows | Which providers answered, failed or timed out for this set, and how long each took. |
| `result_set.partial` | Whether a provider failed or timed out while at least one answered. |

A set holds only what the aggregation produced: one offer per itinerary id, no offer rejected by validation, and `final_price` computed from `base_price`. `CachedFlightSearch` never re-prices or filters a result.

### 6.5 Save protocol

`save` inserts the `result_set` row as `building` with its `expires_at` already set. It then inserts offers and carriers in batches of 1,000 (one transaction per batch, `reWriteBatchedInserts=true` in the JDBC URL), inserts the provider statuses, and only then updates the set to `ready` with its offer count. A `building` set is never read, so a reader never sees half a set. If a step fails, the set is deleted on a best-effort basis and the error is raised to the caller. A set abandoned by a crash is removed by the cleanup job, because its `expires_at` is already set.

### 6.6 Configuration and Compose

| Property | Environment variable | Default |
|---|---|---|
| `result-store.enabled` | `RESULT_STORE_ENABLED` | `true` |
| `result-store.database.url` | `RESULT_STORE_DB_URL` | `jdbc:postgresql://localhost:5432/ota?reWriteBatchedInserts=true` |
| `result-store.database.username` | `RESULT_STORE_DB_USER` | `ota` |
| `result-store.database.password` | `RESULT_STORE_DB_PASSWORD` | `ota` |

`docker-compose.yml` adds a `postgres:17-alpine` service with a named volume (`postgres-data`) and a `pg_isready` healthcheck. The `backend` service waits for it with `condition: service_healthy`, applies the migration on start and reports healthy. The TTL, bound and cleanup settings are in section 7.

## 7. Caching

Delivered by spec 012. Persistence and caching are one result store: the stored result set is the cache. It only avoids provider calls. It never replaces the aggregation, which stays the single source of offers. Spec 015 added single flight (concurrent misses for one key run one aggregation) and a stale policy (an expired set is served when every provider fails). The decision and its alternatives are in [ADR 0013](docs/adr/0013-stampede-and-stale-policy.md).

### 7.1 Strategy: cache-aside as a decorator

`CachedFlightSearch` implements the same `FlightSearcher` port as `SearchFlights` and wraps it. `ItinerariesController` depends on the port only. When the store is enabled, `ResultStoreConfiguration` registers the decorator as the primary `FlightSearcher`. When it is disabled, the controller receives `SearchFlights` directly and the behaviour is the one of spec 011.

```mermaid
sequenceDiagram
  participant API as ItinerariesController
  participant C as CachedFlightSearch
  participant S as ResultStore
  participant L as SearchFlights
  API->>C: search(FlightSearch)
  C->>S: findReady(key, now)
  alt ready set found
    C->>S: readPage(ref, FORWARD, no position, page size)
    S-->>C: first Page by price then id, and whether more exist
    C-->>API: Page + cursors + stored provider statuses
  else miss, expired, building or store error
    C->>L: search(FlightSearch)
    L-->>C: AggregatedResult
    alt at least one provider succeeded
      C->>S: save(ResultSet, expiry by completeness)
    end
    C-->>API: first Page + cursors + provider statuses
  end
```

A request with a cursor takes a shorter path. The controller verifies the cursor, `CachedFlightSearch.page` finds the set by id and reads the adjacent Page. It never calls `SearchFlights`:

```mermaid
sequenceDiagram
  participant API as ItinerariesController
  participant K as CursorCodec
  participant C as CachedFlightSearch
  participant S as ResultStore
  API->>K: decode(cursor)
  K-->>API: anchor (set id, direction, position, search key)
  API->>C: page(search, anchor)
  C->>S: findReadyById(set id, now)
  alt ready set found
    C->>S: readPage(ref, direction, position, page size)
    S-->>C: Page and whether more exist
    C-->>API: Page + cursors + stored provider statuses
  else expired, deleted or not ready
    C-->>API: ResultSetExpiredException (410)
  end
```

- A hit calls no provider. A repeat within the TTL returns the same offers and the same provider statuses, in the same fields, as the first answer.
- A miss runs the live aggregation, saves the result and answers with its first Page (section 8). When the save failed, the first Page has no next cursor, because there is no stored set to page.
- A total failure (every provider `FAILED` or `TIMED_OUT`) is never saved and is returned unchanged, so the controller answers 503 as in section 4.4.
- A store failure never fails a search. A failed read is logged at `WARNING` with the cause and the search runs live. A failed save is logged the same way and the answer comes from the live result.
- A live failure and `SearchInterruptedException` pass through unchanged. Only the store calls are guarded.

### 7.2 Key

The key is the `SearchKey`: the date, the origin and the destination, with origin and destination upper-cased. `lis`, `Lis` and `LIS` share one stored set. A different date, origin or destination gives a different key. No other parameter is part of the key. Today there are no others, and when spec 014 adds filters they are applied to the stored set, not to the key, so one aggregation serves every filter combination. The key is stored as three columns, not as a string, so the lookup index serves it directly.

### 7.3 TTL, expiry and cleanup

| Property | Environment variable | Default | Meaning |
|---|---|---|---|
| `result-store.complete-ttl` | `RESULT_STORE_COMPLETE_TTL` | `PT5M` | Life of a Complete_Set: every provider answered. |
| `result-store.partial-ttl` | `RESULT_STORE_PARTIAL_TTL` | `PT30S` | Life of a Partial_Set: at least one provider failed or timed out and one answered. |
| `result-store.page-size` | `RESULT_STORE_PAGE_SIZE` | `25` | Offers in one Page (section 8). Replaces the `response-bound` of spec 012. |
| `result-store.cursor-secret` | `RESULT_STORE_CURSOR_SECRET` | a development value | Secret that signs cursors (section 8). Replace it in production. |
| `result-store.cleanup-interval` | `RESULT_STORE_CLEANUP_INTERVAL` | `PT1M` | Delay between two runs of the cleanup job. |
| `result-store.stale-window` | `RESULT_STORE_STALE_WINDOW` | `PT10M` | How long an expired set stays usable as a stale answer (section 7.6). Zero turns stale serving off. |
| `result-store.single-flight-wait` | `RESULT_STORE_SINGLE_FLIGHT_WAIT` | `PT15S` | Longest a Follower waits for the Leader of its key (section 7.6). Must be positive. |

- When a set is saved, `expires_at` is its creation time plus the complete TTL, or plus the partial TTL when the set is partial. The partial TTL is shorter so a set missing a provider is retried sooner (the trade-off is in section 10).
- Expiry is decided by the application clock. `CachedFlightSearch` reads an injected `Clock` and passes `now` to the store, so the database `now()` is never used and TTL tests control time.
- A set is ready to serve only when its status is `ready` and `expires_at` is later than `now`. A `building` set and an expired set count as a miss. After an expiry the providers are called again and a new set is saved for the same key. If more than one ready set exists for a key, the one with the latest `created_at` is served.
- `ExpiredResultSetCleanup` runs with a fixed delay of `cleanup-interval`. It deletes every set whose `expires_at` plus the stale window is not later than now (`deleteExpired(now - stale window)`), so a set is kept for its TTL plus the window, and the delete (the V4 trigger and the `provider_status` cascade) removes its offers, carriers, staging rows and statuses. It never calls a provider. A failed run is logged and retried at the next interval. Expiry is correct without it: an expired set is never served, the job only keeps the database from growing.
- A missing, zero or negative TTL, page size, cleanup interval or single-flight wait, or a negative stale window, stops startup with a message that names the setting and its value, for example `result-store.complete-ttl must be a positive duration but was 'PT0S'`. A blank `cursor-secret` stops startup with a message that names the setting.

### 7.4 Staleness

A cached answer can be up to one TTL old. The stored price is final: the markup and the validation thresholds in force when the set was built are baked into it, and a later change of `pricing.markup-percent` or of the layover settings applies only to sets built after it, once the old ones expire. The consequences are recorded in section 10.

### 7.5 Delivered elsewhere

- Pagination by cursor is delivered by spec 013 (section 8) and filters on the stored set by spec 014 (section 4.4, "Filters").
- Stampede protection and stale serving are delivered by spec 015 (section 7.6).

### 7.6 Single flight and stale policy

Delivered by spec 015 ([ADR 0013](docs/adr/0013-stampede-and-stale-policy.md)). Without it, 50 concurrent identical searches on a cold or just-expired key each called all three providers, 150 calls for one answer.

#### Single flight

`SingleFlight` (`com.ota.domain`) keeps an in-process map from `SearchKey` to a running flight. On a miss, the first caller (Leader) runs the miss path on its own thread: it re-reads the store, and only if nothing is ready it runs the live aggregation and saves the set. Later callers with the same key (Followers) wait on the Leader's future. They hold no database connection.

- The flight shares the outcome (the aggregation or its failure), not the Page. Each caller builds its own Page with its own Offer_Filter, so one flight serves every filter combination.
- The Leader re-reads the store before aggregating, so a request that missed just before another flight saved its set calls no provider.
- The key is released before the outcome is published, so the next search starts a new flight and finds the saved set.
- A Total_Failure, or an exception, is given to the Leader and every Follower of that flight, never saved and never remembered. The next search starts a new flight.
- A Follower waits at most `RESULT_STORE_SINGLE_FLIGHT_WAIT`. On expiry it stops waiting and the API answers 503 `SEARCH_UNAVAILABLE`. It does not aggregate by itself, because that would bring the stampede back while the providers are slow. The Leader keeps running and saves its set, so a retry is served from the store. An interrupted Follower restores its interrupt flag and gets the same 503.
- The expiry herd of a partial set (30 seconds) is handled by the same flight. No jitter and no background refresh are used.

```mermaid
sequenceDiagram
  participant U1 as Search 1 (Leader)
  participant U2 as Search 2..N (Followers)
  participant F as SingleFlight
  participant S as ResultStore
  participant L as SearchFlights
  U1->>F: run(key)
  U2->>F: run(key)
  F-->>U2: join the flight, wait up to single-flight-wait
  F->>S: findReady(key, now)
  alt ready set found
    S-->>F: set (no provider call)
  else miss
    F->>L: search(FlightSearch)
    L-->>F: AggregatedResult
    opt at least one provider succeeded
      F->>S: save(ResultSet)
    end
  end
  F-->>U1: outcome
  F-->>U2: same outcome
  Note over U1,U2: each builds its own Page with its own filter
  opt Total_Failure
    U1->>S: findStale(key, now, stale-window)
    U2->>S: findStale(key, now, stale-window)
    S-->>U1: expired set within the window, or none
  end
```

#### Stale policy

- A set is a Stale_Set when `expires_at` is at or before now and later than now minus `RESULT_STORE_STALE_WINDOW`. The newest one is chosen.
- It is served only when the live aggregation ends in a Total_Failure (every provider failed or timed out). A live result with at least one successful provider always wins, also when it is partial and a fuller stale set exists.
- The answer carries the stored offers filtered by the request, the stored provider statuses and `page.stale` true. The frontend shows a notice above the results.
- A stale Page has no next or previous cursor, because a cursor reads only a fresh set (`findReadyById`, ADR 0011) and would answer 410. The user cannot page past the first Page while the providers are down.
- With no stale set, a window of zero, or a failed store read (logged at `WARNING`), the Total_Failure is returned and the API answers 503 as before.
- A zero window turns stale serving off. Retention is the TTL plus the window (section 7.3), so no migration was needed.

#### Multi-instance limitation

The flight is in the memory of one Backend process. With N Backend instances each runs one aggregation per key, so a provider sees at most N calls per key, not one. The Compose_Stack runs one Backend, so it sees one. This is accepted: the factor is the number of instances, not the number of users. A database-level lock, taken without holding a pooled connection during the wait, becomes worth its cost when the instance count produces measurable provider cost or rate limiting (ADR 0013, Decision 3).

## 8. Pagination

Delivered by spec 013. A user pages through a stored result set one Page at a time, forward and backward, with an opaque cursor. The decision and its alternatives are recorded in [ADR 0011](docs/adr/0011-keyset-pagination.md). The API fields and errors are in section 4.4, the settings in section 7.3.

### 8.1 Order

Every Page is ordered by final price ascending, then `itineraryId` ascending in byte order (the `collate "C"` order of spec 012). The `itineraryId` is unique within a set, so the pair (final price, id), the Sort_Position, is unique and ties on price never skip or repeat an offer. The order is fixed: no parameter changes it. Another order would need its own index and a cursor bound to that order (ADR 0011).

### 8.2 Keyset query

The adapter reads a Page with a row-value comparison on the Sort_Position, never with `OFFSET`:

```sql
-- next Page
where result_set_id = ? and (final_price, id) > (?, ?)
order by final_price, id limit ? + 1
-- previous Page: the comparison is < and the order is reversed, then the adapter restores ascending order
```

The first Page has no comparison. The query asks for `page size + 1` rows. The extra row only tells whether another Page exists in the direction read, so no count is needed. `offer_keyset_idx` on (`result_set_id`, `final_price`, `id`) serves the range scan, so there is no sort step. `PostgresResultStorePlanTest` asserts with `EXPLAIN`, on a stored set large enough for the planner to choose it, that the query uses `offer_keyset_idx` and has no sort node. Cursors are built by `CachedFlightSearch` from the first and last offers of the Page. The next cursor exists only when a following Page exists, and the previous cursor only when a preceding Page exists. An empty set gives an empty Page and no cursors.

### 8.3 Cursor

The cursor is `base64url(payload) + "." + base64url(HMAC-SHA256(secret, payload))`. The payload is JSON with a version (2 since spec 014), the direction, the set id, the Search_Key, the final price, the itinerary id, the Max_Price (or `null`) and the sorted carrier codes. Version 1 cursors and any payload with another field set are rejected. The encoding, signing and checking are in `CursorCodec`, outside the domain and outside the Postgres adapter.

- The signature is checked in constant time before the payload is parsed. A malformed, modified or unsigned cursor answers 400 `INVALID_CURSOR` without reading the store.
- The cursor is tamper-evident, not secret. The payload is encoded, not encrypted, and holds nothing confidential. Clients must treat it as opaque, and its content is not part of the API contract.
- The cursor is bound to the Search_Key and, since spec 014, to the filter. A cursor sent with a different `origin`, `destination` or `date`, or with a different `maxPrice` or `carrier` set (compared by value), answers 400 `INVALID_CURSOR`, again without reading the store.
- With the store disabled there is nothing to page, so a cursor answers 400 `INVALID_CURSOR`, and a search returns the full live result with both cursors `null`.
- The problem detail never includes the cursor, the signature, exception messages or stack traces.
- The secret is `result-store.cursor-secret`. The default is a development value that works in the Compose stack and must be replaced in production. Changing the secret invalidates open cursors, which is acceptable because sets live only for the TTL.

A cursor request calls no provider. It returns the stored provider statuses of its set, in the same `providers` field as a first Page. The same cursor sent twice before expiry returns the same Page.

### 8.4 Expired result set: 410

A cursor of a set that expired, was deleted or is not `ready` is answered with 410 and the code `RESULT_SET_EXPIRED`. The Backend does not restart the search and calls no provider. A new live search can return other offers or prices than the old set, so serving it under an old cursor would shift, skip or repeat offers under the user, and it would hide provider cost behind a call that looks like a cheap read. The client repeats the search without a cursor, which follows the cache flow of section 7. Expiry is decided by the application clock, never by `now()` in SQL. If the store fails while reading a Page for a cursor, the answer is 503 `SEARCH_UNAVAILABLE` and no provider is called. A failed read for a first search is logged and falls back to the live search, as in spec 012.

### 8.5 No total count

The API returns no total. Counting the offers of a set scans all its rows, which is the cost keyset avoids, and spec 014 adds filters, so a total would need a count per filter combination (spec 014 adds none). A Page reports only the number of offers it holds and whether a next and a previous Page exist. Adding a total later is a deliberate contract change.

### 8.6 Why keyset

A stored result set is immutable, so the usual argument that rows change while paging does not apply here. It is not the reason for this decision. The reasons are:

- `OFFSET n` makes Postgres scan and discard n rows, so the latency of a Page grows with its depth, and the last Pages of a 1M-offer set are the slowest. A keyset Page starts at a key in the index, reads `limit + 1` rows and stops, so its cost does not depend on depth. This follows from how the two queries execute and has not been measured.
- Keyset needs no count of all rows.

The cost is that users can go to the next or previous Page, not jump to Page N. See A-49 and A-50.

### 8.7 Known limit

A cursor request takes two steps: `findReadyById`, then `readPage`. If the cleanup job deletes the set between them, the delete trigger removes the offers and the Page comes back empty with no cursors, which a client reads as the end of the results. The window is milliseconds, the next request answers 410, and it is not defended against (ADR 0011).

## 9. Performance and scalability

Delivered by spec 016 (sections 9.2 to 9.8) on top of the scaling strategy of section 9.1. Every number below comes from the reports in [docs/performance/](docs/performance/), and nothing is claimed beyond the profiles measured there.

### 9.1 Scaling strategy: scale out behind a load balancer

The Backend keeps no state in its own memory that a request depends on. Search results, pages and cursors live in Postgres (the Result_Store), so any instance can serve any request, including the next page of a search another instance started. The Backend runs as a Docker container, so the way to serve more users is to run more containers behind a load balancer. Postgres acts as the shared, distributed cache between them.

What this gives:

- **Cache hits scale with instances.** Every instance reads the same stored sets, so a search computed by one instance is a hit for all the others.
- **No sticky sessions.** Cursors are self-contained and resolved against the store, so the load balancer can use plain round robin.
- **Stampede protection holds per instance.** Each instance runs at most one aggregation per key (section 7.6), so a provider sees at most N calls per key with N instances, not one call per user.

What it does not give, and what to watch:

- **Postgres is the shared limit.** Scaling the Backend moves the bottleneck to the database: connection pool size across all instances, read load on the offer table, and cleanup. Options are read replicas for page reads and a connection pooler. Neither is built.
- **Provider calls grow with instances.** The factor is N per key (section 7.6). A database lock becomes worth its cost when provider rate limits or cost make N calls per key a problem.
- **Distinct keys are not coalesced.** Many different routes at once each cost a full aggregation. Provider rate limits and per-instance thread pools set the ceiling.
- **Not measured.** The Compose_Stack runs one Backend and no load balancer. Spec 016 measured one Backend instance only (sections 9.2 to 9.8). This section is the intended strategy for several instances, not a measured result.

### 9.2 Large-volume handling

Delivered by spec 016. A cold search with three Providers of 1,000,000 offers each used to build the whole response as an in-memory list. The miss path now streams, and the decision with its rejected alternatives is in [ADR 0014](docs/adr/0014-large-volume-miss-path.md).

- **Incremental parsing.** `HttpFlightProvider` reads the response with `RestClient.exchange` and hands the `InputStream` to the parser, which emits one `ProviderOffer` at a time (Jackson token stream for Alpha, StAX for Beta, line by line for Gamma). A malformed payload still fails that Provider as a whole and its offers are discarded (A-14, A-15).
- **Engine and intakes.** `SearchFlights` validates each offer and passes it to an `OfferIntake`. Without the store it is an in-memory intake, capped by `search.max-in-memory-offers`. With the store it is a `ResultSetWriter` that buffers `result-store.chunk-size` rows (1,000 by default) and writes them in one transaction per Chunk to `offer_staging`. A Provider that finishes is committed. One that fails, times out or is interrupted is discarded with its staging rows.
- **Set-based deduplication.** `complete` applies the Cheapest_Rule in one statement over the staging rows (`distinct on` in the Cheapest_Rule order), inserts `offer` and `offer_carrier`, writes the provider statuses, marks the set `ready` and deletes the staging rows, all in one transaction. An aborted miss deletes its building set. The first Page after a miss is read from the store, as on a hit.
- **Failure.** A Total_Failure leaves no set and no staging rows and takes the stale path of spec 015. A failure after the first Chunk aborts the set and answers `PageUnavailableException`. If `begin` fails the search falls back to the in-memory path.

### 9.3 Indexing and query plans

Every index has a reader or was removed (`docs/performance/index-review.md`):

| Index | Read by | Decision |
|---|---|---|
| `result_set_lookup_idx`, `result_set_expiry_idx`, `result_set_pkey` | Key lookup, `deleteExpired`, lookups by id | Kept |
| `offer_pkey` (`result_set_id`, `id`) | The join of the carrier path | Kept |
| `offer_keyset_idx` | First Page, keyset forward and backward, max price | Kept |
| `offer_carrier_keyset_idx` | Every carrier shape, as an ordered index only scan | Kept |
| `offer_carrier_pkey` | Nothing | Dropped in V5 |

Plans were checked on a stored set of 1,000,000 offers and 1,901,452 carrier rows with the same writer, in `PostgresResultStorePlansAtOneMillionSlowTest` and SQL-only runs ([plans-1m.md](docs/performance/plans-1m.md)). Every page query uses `offer_keyset_idx` (or `offer_carrier_keyset_idx` plus `offer_pkey` for carrier shapes), with no Seq Scan on `offer` and no sort over the set. The only Sort allowed is over the bounded union of a several-carrier shape (at most carriers x row limit rows). The plans are the same on the first read after `complete`, before any `ANALYZE`, and after it, and with custom and generic plans. Database execution time was 0.1 to 1.5 ms for the shapes in the slow test and at worst 5.2 ms in the SQL-only run (rare carrier with a tight price bound). `complete` does not run `ANALYZE`: it costs about 0.5 s per 1M-offer miss and gains under 1 ms per read.

### 9.4 Write tuning

Measured with three Providers of 1,000,000 offers each (1,666,666 offers stored after deduplication) in `MemoryBoundSlowTest`, Backend in `-Xmx512m` ([tuning-notes-bulk-write-2026-12-13.md](docs/performance/tuning-notes-bulk-write-2026-12-13.md), [index-review.md](docs/performance/index-review.md)). Each change was kept only when the numbers gained.

| Step | Miss | Fetch and staging | Dedup and ready |
|---|---|---|---|
| After streaming (starting point) | 93.9 s | 33.1 s | 60.7 s |
| V4: no per-row foreign keys, delete trigger | 49.1 s | 20.0 s | 28.9 s |
| V4 and unlogged staging | 45.7 s and 45.8 s | 19.6 s and 19.3 s | 26.1 s and 26.5 s |
| V5: `offer_carrier_pkey` dropped (rerun of the final code, `final-report-1m-2026-12-13.md`) | 42.1 s | 19.4 s | 22.6 s |

The foreign key triggers were 58 s of an 88 s `complete` statement. Not kept, because they did not gain: a larger `work_mem` for the ready transaction, `chunk-size` 5,000 and 20,000 (indicative only, see the notes), and a staging index (not tried). Cost of V4 and V5: the database no longer enforces the references of `offer`, `offer_carrier` and `offer_staging` or the uniqueness of a carrier within an offer. Only `PostgresResultSetWriter` writes those tables.

### 9.5 Pool and cleanup

- **Pool.** `result-store.database.pool-size` stays at 10 ([pool-and-cleanup.md](docs/performance/pool-and-cleanup.md)). With 8 concurrent distinct cold searches of 300,000 offers each, pools of 4, 6 and 8 finished the writes in 44 to 56 s but starved readers of another stored set (a read waited up to 19 to 44 s in one of two runs each). Pools of 10 and 20 kept the worst read at 59 to 161 ms, and 20 was not faster. Rule: the pool must exceed the number of concurrent distinct cold searches plus a few connections for reads.
- **Cleanup.** `deleteExpired` of an expired set of 1,000,000 offers (1,881,807 carrier rows) took 3.0 to 3.4 s in two runs, and the first Page p95 of another 1M set was 1.1 ms while it ran, against 1.05 to 1.08 ms with the delete idle.
- **Partitioning is not adopted.** The rule was a delete above 30 s or a read p95 above 200 ms while it runs. Neither was met. The vacuum after a delete and a cold-cache delete were not measured.

### 9.6 Timeouts at volume

Presets set `SEARCH_PROVIDER_TIMEOUT` and `RESULT_STORE_SINGLE_FLIGHT_WAIT` ([timeouts-at-volume.md](docs/performance/timeouts-at-volume.md)):

| Profile | Provider_Timeout | Single_Flight_Wait | Measured miss |
|---|---|---|---|
| default | `PT6S` | `PT15S` | n/a |
| 100k | `PT20S` | `PT40S` | 4.39 s (harness, small stored set) |
| 1m | `PT60S` | `PT150S` | 5.79 s (harness, small stored set), about 45.8 s with 3 x 1M offers |

The Provider_Timeout covers the fetch, parse and staging of each Provider (about 20 to 23 s at 3 x 1M), through the shared deadline. It does not cover the deduplication and ready statement (about 22.5 s) or the first Page read. A Leader can therefore take up to the timeout plus those phases (about 83 s at 1m), and only the Follower's Single_Flight_Wait bounds what other callers wait. The wait is kept above the Provider_Timeout so a Follower never gives up while the Leader is inside its deadline. A Follower whose wait elapses is answered as in spec 015.

### 9.7 Results and environment

Targets: first Page p95 200 ms, filtered keyset Page p95 300 ms, Backend heap at most 512 MB with no `OutOfMemoryError`. Full reports: [final-report-100k-2026-12-13.md](docs/performance/final-report-100k-2026-12-13.md) and [final-report-1m-2026-12-13.md](docs/performance/final-report-1m-2026-12-13.md), each with the Baseline_Run side by side.

The harness stored set is small. The Mock returns only the itineraries of the searched route and date, so `100k` and `1m` set the size of the Mock catalogue and not of the response. The harness stored 1,782 offers at 100k and 17,893 at 1m (one Provider delivered them all). The harness verdicts say only that the run did not exceed the Targets on those sets.

| Measure | Baseline_Run | Final run | Source |
|---|---|---|---|
| First Page p95, 100k harness (1,782 offers) | 2.0 ms | 2.0 ms | harness |
| Filtered keyset Page p95, 100k harness | 2.1 ms | 2.2 ms | harness |
| First Page p95, 1m harness (17,893 offers) | 2.1 ms | 2.1 ms | harness |
| Filtered keyset Page p95, 1m harness | 2.2 ms | 2.3 ms | harness |
| Peak Backend container memory, 100k and 1m harness | 383 and 500 MiB | 401 and 454 MiB | harness |
| Cold miss, client side, 100k and 1m harness | 4,297.8 and 5,506.1 ms | 4,294.9 and 5,170.9 ms | harness |

The baseline and the final run differ by less than the run-to-run noise on the small sets. The streaming change shows at 3 x 1M offers, which only the slow tests exercise:

| Evidence at 1M offers | Number | Source |
|---|---|---|
| Heap at 3 x 1M offers, `-Xmx512m` | No `OutOfMemoryError`. Sampled peak used heap 225 MiB (158 to 166 MiB in an earlier run), 1,666,666 offers stored | `MemoryBoundSlowTest` |
| Miss time at 3 x 1M offers | 42.1 s in the final rerun (93.9 s before the write tuning) | `MemoryBoundSlowTest` |
| First Page and keyset Page on a stored 1M set | Database execution 0.1 to 1.5 ms, worst 5.2 ms. Database part only | `PostgresResultStorePlansAtOneMillionSlowTest`, SQL-only run |
| Cleanup of an expired 1M set | 3.0 to 3.4 s | `PoolSizeAndCleanupSlowTest` |

The HTTP p95 of a first Page and of a filtered keyset Page on a stored 1M-offer set was not measured. The 1M evidence is from the slow tests, which run Postgres in Testcontainers and the Backend inside the test JVM with generated offers, not through the compose stack. No Target is recorded as not met, and none is claimed as met through HTTP at 1M.

Environment of every run: one laptop (Apple M1 Pro, 10 cores, 32 GiB), Docker with 10 CPUs and 7.7 GiB, one Backend instance, one `postgres:17-alpine` with default settings, `grafana/k6:1.0.0`, Backend `-Xmx512m` and a 1 GB container limit, Mock `-Xmx512m` (100k) or `-Xmx2g` (1m).

### 9.8 Limits of the measurements

- One machine and one Backend instance. Nothing says how this behaves on other hardware, with several Backend instances or behind a load balancer.
- Only the profiles `small`, `100k` and `1m` on this stack were measured. No capacity claim is made beyond them.
- Data shape: the harness set is small (above), and the 3 x 1M data is generated with a seeded price and carrier distribution, not real Provider data. The duplicate collisions (1,666,666 stored of 3,000,000) come from that generator.
- The cold miss and the stampede in the harness are one sample and 20 clients on one key. k6 reads use fixed routes against a warm cache. Container memory is not the JVM heap.
- Mock latency and payload are those of the compose stack, not of real Providers.
- The Baseline_Run was taken on the small stored set, so it cannot show how the old miss path failed at 3 x 1M.
- Pool and cleanup runs are one or two runs each, with wall times varying by about 10 %. Cleanup was measured on freshly loaded sets.
- The final harness runs were taken with uncommitted files, so the commit in the reports is the base commit.

## 10. Assumptions and trade-offs

This section is the running register of every assumption made and every trade-off accepted, and it covers the system's limitations. Each spec adds its own rows when it is delivered (see the delivery conventions in [ROADMAP.md](ROADMAP.md)). IDs are never reused or renumbered. A row that a later spec resolves stays in the table, and its consequence column names the spec that resolves it.

Columns: ID, assumption or trade-off, reason, consequence, introduced by (spec). Rows were gathered by reviewing the requirements, design, ADRs and `SOLUTION.md` sections of each spec.

| ID | Assumption or trade-off | Reason | Consequence | Introduced by |
|---|---|---|---|---|
| A-01 | The stack has no database, cache or message broker yet. Only the backend, frontend and three mock providers run. | Spec 000 delivers a minimal running stack with no business behaviour. | Nothing is persisted or cached. Every search calls all providers. Specs 012 and 015 add storage and caching. | 000 |
| A-02 | The frontend reaches the backend through an nginx proxy on one origin, so no CORS is configured. | A same-origin URL is the simplest setup for a local compose stack. | The backend does not accept cross-origin browser calls. Running the frontend from another origin needs CORS added. | 000 |
| A-03 | Health is a small hand-written controller (`GET /api/health`), not Spring Boot Actuator. | It avoids a dependency and gives Docker and the frontend one stable URL. | There are no readiness details, metrics or dependency checks. Add Actuator if a later spec needs them. | 000 |
| A-04 | Spring Boot 4.2.0 on Java 25 is the backend framework ([ADR 0001](docs/adr/0001-backend-framework.md)). The framework is confined to `infrastructure` and the composition root. | Ecosystem fit for HTTP clients, validation, data access and tests, plus Java 25 support. | The stack depends on recent Spring Boot 4.x and Java 25 images. Replacing the framework means rewriting `infrastructure` and the composition root, not the domain. | 000 |
| A-05 | The mock providers are deterministic. One seed, start date and day count give the same catalogue every time, and all three mocks must be configured with the same values to share it. | Repeatable tests and demos, and shared itineraries that spec 007 can match and compare. | Results do not vary between runs, so the mocks do not model real-world churn. A mock configured differently from the others stops sharing itineraries. | 001 |
| A-06 | The catalogue is dated: a Catalogue Window of 1 to 31 days (default 7 days from 2026-01-01; compose sets 1 day), with a number of itineraries per day drawn from the mandatory range `MOCK_MIN_ITINERARIES_PER_DAY` to `MOCK_MAX_ITINERARIES_PER_DAY` (compose sets 1 to 1). It is not a daily schedule repeated every day. The spec 001 range of 200 to 999 flights per day is superseded. | Keeps the catalogue small and each day independent of the rest of the window. | Searches outside the window return an empty result, not an error. Volumes of 100k to 1M itineraries per day are possible with more heap (A-29); the backend side belongs to the large-dataset spec. | 001, 005 |
| A-07 | All filters of the mock endpoint are optional, and a request with none returns the whole catalogue for the window. | Simple, predictable mock behaviour. | At spec 016 volumes this means very large responses. Streaming and large profiles are owned by spec 016. | 001 |
| A-08 | All times are UTC. The mocks and the backend do no time zone normalisation. | Removes time zone ambiguity from the first specs. | Local airport times are not represented. Itinerary identity (spec 007) compares UTC instants. | 001 |
| A-09 | A shared itinerary has identical segment data in every provider and differs only by price (factor 0.90 to 1.15 of a base price). The mocks also emit deliberately invalid itineraries. | Gives specs 007 and 008 realistic input to deduplicate, price and validate. | Real providers will not always agree so exactly on segment data. The exact key of spec 007 (A-39) would then fail to merge them and may need to be more tolerant. Since spec 008 the invalid itineraries are removed by the backend validation and no longer returned by the API (section 3.2, A-L1 to A-L14). | 001 |
| A-10 | The mock runtime is Spring Boot, in a separate `mock/` module that does not depend on `backend/` ([ADR 0002](docs/adr/0002-mock-provider-runtime.md)). | Reuses the backend toolchain, build and boundary tests. | Three Spring Boot containers use more memory and start more slowly than a Node or plain JDK server. The `pom.xml` parent is duplicated, so version bumps are made twice. | 001 |
| A-11 | The common offer model is deliberately minimal (`ProviderOffer`, `FlightSegment`, `Money`, `FlightSearch`). | Identity, deduplication, markup and validation are decided later, in specs 007 and 008. | The model had no itinerary identity key and no base and final price. Spec 007 added them (`ItineraryKey`, `Markup`, `PricedItinerary`, A-38 to A-45). Spec 008 added validation (`RuleName`, `ValidationRule`, `ValidationRules`, `LayoverPolicy`, `ItineraryValidator`, A-L1 to A-L14) without changing the model records. | 002, 007 |
| A-12 | `Money` is a `BigDecimal` of scale 2, and an amount with more than two decimals is rejected, never rounded. The currency is three upper-case letters and is not checked against a list. | Prevents silent loss of precision from a provider. | A provider that sends three decimals fails its whole payload (see A-14). A non-existent currency code is accepted. | 002 |
| A-13 | One `HttpFlightProvider` class serves all providers, built with one of three payload parsers (JSON, XML, CSV), over `RestClient` ([ADR 0003](docs/adr/0003-provider-http-client.md); the `@HttpExchange` interface was removed by spec 016 to stream the body). | One copy of the transport code, and each format testable on a fixture string, with no new dependency. | Per-provider transport differences need a change to the shared class. | 002 |
| A-14 | A parser returns every offer or fails with `ProviderParsingException`. One bad offer fails the whole provider payload. A completely empty body is also a parsing error. | A partial or silently wrong list is worse than an error. | A single malformed offer hides all valid offers from that provider, which is then reported `FAILED`. | 002 |
| A-15 | The provider response is parsed incrementally from the HTTP stream and each valid offer goes to the store as it is read. A response is never held as a whole `String` or list on the miss path. Replaces the original assumption that the whole body was read into a `String`. | One search can hold 3 x 1M offers, which does not fit a 512 MB heap as a list ([ADR 0014](docs/adr/0014-large-volume-miss-path.md)). | A provider payload that fails parsing or runs past the deadline has already written rows to staging, so they are discarded with that provider. `parse(String)` remains for tests and holds the whole payload. The in-memory path (store disabled) still holds offers, capped by `search.max-in-memory-offers` (500,000 by default). | 002, replaced by 016 |
| A-16 | The Gamma CSV format has no carrier code field, so the carrier code is taken as the first two characters of the flight number. | The Gamma payload carries only the flight number. | A carrier with a code that is not two characters would be misread. The mock only uses two-letter codes. | 002 |
| A-17 | Adapters do not retry. One failed call is one `ProviderCommunicationException`. A failure is never reported as an empty list. | Retry policy is a resilience decision. | A transient provider error loses that provider's offers for the search. Spec 010 decided against retries and a circuit breaker (A-L21, A-L22). | 002 |
| A-18 | Provider calls run on a virtual thread per call ([ADR 0004](docs/adr/0004-concurrency-model.md)). Structured concurrency is not used because it is a preview API on Java 25. | The calls are blocking I/O. There is no pool to size, and a cancelled call releases its thread. The decision rests on a spike with fake providers and fixed sleeps, with no real network. | **Concurrency is unbounded.** N concurrent searches create 3N concurrent provider calls with no limiter, which can overload providers or exhaust sockets. Spec 010 or the load tests of spec 016 decide whether to add a limiter or bulkhead. | 003 |
| A-19 | One shared deadline applies to the whole search: `start + search.provider-timeout` (default 6 s). The HTTP connect and read timeouts were set to the same value, and spec 010 made them that value plus 2 s (A-L24). | Bounds the search at about one timeout however many providers hang. | There is no per-provider timeout and no separate connect and read setting. A slow but healthy provider gets no more time than a hung one. Spec 010 kept it this way. | 003, 010 |
| A-20 | A failed or timed-out provider is dropped from the result. The search still succeeds with the offers of the others. The cause is logged, and the outcome carries only the status and elapsed time. | A provider failure must not break the search. | Callers see less data without an error. The outcome has no error detail, and a log is needed to diagnose it. Spec 010 builds the partial-result policy on top. | 003 |
| A-21 | Offers are returned per provider, in the fixed order `ALPHA`, `BETA`, `GAMMA`, each in the order the provider returned them. There is no merging or ranking. | The result is the same for the same answers however the calls interleave. | This order is the input of the cheapest selection and decides ties between providers. Since spec 007 the API no longer lists the same itinerary once per provider: it returns the cheapest offer per itinerary (A-38). | 003, 007 |
| A-22 | All prices are in euros (the Euro_Assumption). The API does not convert, default or validate currencies, and the mocks only emit `EUR`. Currency conversion is out of scope. | The OTA operates in euros only. | The `currency` field is copied unchanged from the provider offer. A provider that sent another currency would be shown as is, and offers in different currencies would not be comparable. | 004 |
| A-23 | The API response includes one status per provider (`SUCCESS`, `FAILED`, `TIMED_OUT`) before spec 010 defines the failure policy. | Without it, a search where every provider failed looks the same as a route with no flights. | The contract exposes provider names and statuses to clients. Resolved by spec 010: a total failure now answers 503 with the same statuses (A-L20). | 004, 010 |
| A-24 | A search with the same origin and destination (compared after case normalisation) is rejected with 400 `SAME_AS_ORIGIN`. | A flight from an airport to itself is not a meaningful search. | The provider is never called for such a search, and the client gets an error and not an empty result. | 004 |
| A-25 | The search endpoint has no pagination, sorting or filters. | They are owned by specs 013 and 014. | The whole result is returned in one response, which does not scale to large result sets. Resolved in part by spec 013: with the store enabled the response is one Page and the order is fixed (A-49). Filters are delivered by spec 014 (A-54 to A-58). | 004, 013, 014 |
| A-26 | Request validation is hand-written and reports every invalid parameter in one response. Bean Validation is not used. | It avoids a dependency, and gives one error path and message format for missing values, bad airport codes and bad dates. | Validation rules are maintained by hand and do not use Bean Validation annotations. | 004 |
| A-27 | The API path is not versioned (`/api/itineraries`, no `/v1`). The response is a JSON object, not a bare array. | Versioning prefixes are out of scope. The object shape lets later specs add fields without breaking clients. | A breaking change to the contract has no version to hide behind. It would need a new path or a negotiated change. | 004 |
| A-28 | The volume setting accepts at most 1,000,000 itineraries per day. | The cap matches the upper bound of the assignment. Generation is linear in the count, so the cap is about capacity and not about generation time. | A request above the cap makes the mock fail at startup with a message naming the variable and the cap. A larger volume needs a change to the cap. | 005 |
| A-29 | From 100,000 itineraries per day upwards the mock needs more heap and fewer days. Measured: 1,000,000 itineraries for one day took about 440 MiB of live heap and about 1 s to generate on an Apple M1 Pro (see section 4.1). Everything is held in memory per container. | The catalogue is generated and kept in memory, so memory grows with days times itineraries. | Set `JAVA_TOOL_OPTIONS`/`-Xmx` and the container memory limit together, or use fewer days. The backend side of large volumes belongs to spec 016 (`016_performance_tuning_and_validation`) in [ROADMAP.md](ROADMAP.md). | 005 |
| A-30 | The coverage guarantees of spec 001 hold only when the day's pool has 10 or more itineraries (always, with a minimum of 10 or more). | Below 10 itineraries the day is too small to contain every kind of itinerary. | With fewer than 10 itineraries per day the catalogue may lack some itinerary kinds, so tests that need full coverage must use at least 10. | 005 |
| A-31 | The volume settings are mandatory and the legacy generator (200 to 999 flights per day, all-pairs connection search) was removed. A mock without both settings fails at startup naming the missing variable(s). There is one generation path. The compose stack sets both explicitly (1 and 1, with `MOCK_DAYS=1`). | Two generation paths meant two generators to maintain and a hidden default. One path keeps the catalogue explicit and the code smaller. The sized output was unchanged by the removal, checked by fingerprint equality before and after. | Nobody can start a mock with the old 200 to 999 catalogue. Routes and dates used in docs and live tests must exist in the catalogue the configured volume generates; the compose demo route is `LIS` to `FCO` on 2026-01-01. | 005 |
| A-32 | Connections are built from a direct flight with a new second leg, instead of searching flight pairs. | Searching pairs does not scale to large counts, and the new leg keeps generation linear. | Connections reuse fewer existing flights than the removed pair search did, so the mix of shared flights differs from the spec 001 catalogue. | 005 |
| A-33 | The search page shows offers per provider, exactly as the API returns them, with no deduplication, grouping or sorting. | Itinerary identity and deduplication are owned by spec 007. The page only renders what it receives. | Resolved by spec 007: the API now returns one offer per itinerary at its final price, so the page shows each itinerary once. The table columns did not change, only the row key (`itineraryId`) and the response guard. | 006, 007 |
| A-34 | The page shows all times in UTC, formatted from the instants the API returns. | The mocks and the backend work in UTC (A-08). A browser time zone would make the same offer read differently per user. | Local airport times are not shown. Users in other time zones read UTC times, so a departure can fall on a different calendar day from the one they expect. | 006 |
| A-35 | Client validation is limited to empty fields. Airport code format, equal origin and destination, and date validity are left to the API, whose 400 errors the page shows next to the fields. | The backend is the single source of truth for the rules (A-24, A-26). A second copy in the browser could drift from it. | An invalid but non-empty search costs one round trip before the user sees the error. | 006 |
| A-36 | The response guard is hand-written and reads only the fields the page uses. A response with a missing or mistyped used field is reported as invalid, and extra fields are ignored. No schema library is added. | It avoids a dependency, and ignoring unused fields lets the API add fields without breaking the page (A-27). | The guard is maintained by hand next to the API contract. A change to a used field must be made in both places. | 006 |
| A-37 | The page is checked by an on-demand smoke test with `playwright-cli` against the running compose stack. It is not part of `npm test` or the build. | It needs the full stack and a browser, which would make the unit test run slow and dependent on Docker. | A regression in the full path from browser to mocks is only caught when someone runs the smoke test. Component tests cover the page logic on every run. | 006 |

| A-38 | Only the cheapest offer of each itinerary is kept and returned. The other providers' offers for it are dropped, not grouped under the itinerary. | The assignment defines deduplication as reducing identical itineraries to the cheapest option. A grouped list was tried first and discarded: it would change the API twice and expose data no requirement uses. | The API and the page cannot show alternative providers or prices for an itinerary. The dropped offers are only counted in a debug log. Showing them later needs a contract change. | 007 |
| A-39 | Itinerary identity is exact: carrier code, flight number, origin, destination and departure instant of every segment, in travel order. Arrival, carrier name, price, provider and offer id are not part of it. The key uses no tolerance or fuzzy matching. | It follows the assignment ("same airline, flight numbers, connections, and departure times"), and the mocks share identical segment data (A-09). | Offers whose departure differs by even a minute are different itineraries. Two providers that disagree on a flight number format are not merged. Arrival is ignored, so a provider with a wrong arrival still merges with the others. | 007 |
| A-40 | Cheapest offers are compared by amount only, with no check of the currency. | All prices are euros by assumption (A-22). | If a provider sent another currency, its amount would be compared with euro amounts and could win wrongly. Revisit this when currency conversion or validation exists. | 007 |
| A-41 | On equal prices for one itinerary, the provider first in `ALPHA`, `BETA`, `GAMMA` order wins. Within one provider, the first offer in its response wins. | A fixed tie-break gives the same result whatever call finishes first. | The order favours Alpha on ties and is not related to quality or commercial terms. | 007 |
| A-42 | The markup is one global percentage, `pricing.markup-percent` (env `PRICING_MARKUP_PERCENT`, default 5), applied to the cheapest base price. It is not per route, per provider or per date, and it is read at startup. | The assignment asks for a default 5% operational markup. A single setting is the simplest rule that meets it. | Changing the markup needs a restart. A value outside 0 to 100 or not a number stops startup. No dynamic or differentiated pricing. | 007 |
| A-43 | Final prices are rounded `HALF_UP` to two decimals, once, on the cheapest base price. Cheapest selection compares base prices, and the markup is applied after it. | Rounding once on the winner avoids accumulated error. A uniform percentage never changes which offer is cheapest, except that two different base prices could round to the same final price. | Two itineraries priced at different base amounts can show the same final price. The final price is not guaranteed to be an exact percentage of the base price (224.67 gives 235.90, not 235.9035). | 007 |
| A-44 | The API shows only the final price in `price`. The base price and the markup percent are kept in the domain (`PricedItinerary`) and are not returned. | The OTA margin is not for clients, and no requirement uses it. A later spec can persist the provenance. | A client cannot tell the markup from the price, and `price` changed meaning from the provider price to the final price in spec 007. Clients written against spec 004 see higher amounts and one offer per itinerary. | 007 |
| A-45 | The `itineraryId` is a readable text key (`VY\|VY1000\|LIS\|FCO\|2026-01-01T13:50:00Z`, segments joined with `>`), not a hash. The characters `%`, `\|` and `>` in fields are percent-encoded. | A readable key is easy to debug and cannot collide. | The id is long for connecting itineraries, and its format is part of the API contract. A shorter or opaque id would be a contract change. | 007 |
| A-L1 | A layover is measured only between two consecutive segments of one offer: departure of the second minus arrival of the first, both UTC instants (A-08). | One simple definition that needs no time zone or daylight saving handling. | Local airport times and time zone changes are not considered. | 008 |
| A-L2 | A negative layover (the second segment departs before the first arrives) is reported as `OVERLAPPING_SEGMENTS`, separate from a short layover. | The cause stays visible in the log counts. | There are two rule names for "too little time", and a reader must know that zero or positive and below the minimum is `LAYOVER_TOO_SHORT`. | 008 |
| A-L3 | The minimum layover is 30 minutes. A layover from zero up to, not including, 30 minutes is `LAYOVER_TOO_SHORT`, and exactly 30 minutes is valid. It is one global default for every airport, airline and connection type, and a business judgement, not a published minimum connection time. | It sits below the 45 minutes of valid mock connections and above the 29 minutes of the mock short-layover defect. | A tight but real connection under 30 minutes is rejected, and a connection that is too tight at a large airport but over 30 minutes is accepted. Configurable with `validation.min-layover`. | 008 |
| A-L4 | The maximum layover is 12 hours. A layover above 12 hours is `LAYOVER_TOO_LONG`, and exactly 12 hours is valid. A longer wait is treated as an overnight stop that this OTA does not sell as one itinerary. | It sits above the 6 hours of valid mock connections. | A legitimate long connection is hidden from users. Configurable with `validation.max-layover`. | 008 |
| A-L5 | The two thresholds are global. There are no per-airport, per-airline, domestic or international values, no change of terminal and no baggage check. | Airline and airport connection data is outside the project, and the assignment asks for one rule. | Connections are judged by one yardstick. Airline-specific times would need a data source and a new spec. | 008 |
| A-L6 | A connection is valid only at the same IATA airport. A change between two airports of one city is `BROKEN_ROUTE`, however long the layover. | Changing airport needs ground transport, which this OTA does not sell. | Valid itineraries that change between airports of one city are not offered. | 008 |
| A-L7 | Every consecutive pair of an offer is checked against the same thresholds. There is no limit on the number of segments and no total journey time rule. | A per-pair rule is simple and follows from A-L1. | An itinerary with many segments or a very long total journey is valid if every pair is valid. | 008 |
| A-L8 | The offer is the unit of rejection. One violated rule rejects the whole offer. The system does not repair, shorten or reorder segments, and it does not reject a provider's payload. | Repairing data would invent itineraries, and rejecting a payload would hide valid offers (A-14 applies only to unparsable payloads). | A provider that sends many invalid offers loses only those offers, and its outcome stays `SUCCESS`. | 008 |
| A-L9 | Provider data is trusted otherwise. Segment times are used as sent, and the system does not check them against a schedule or check that a flight number exists. | No schedule data is available, and the assignment does not ask for it. | A wrong but internally consistent offer is accepted. | 008 |
| A-L10 | Validation runs on each offer before the cheapest selection, not after it. | An invalid offer then never wins, so a valid offer with the same itinerary key from another provider can still be returned even if it costs more. Validating after the selection would drop the itinerary altogether when the invalid offer was the cheapest. | Every offer is validated, including offers that would later lose to a cheaper one. The cost is linear in the number of offers and each check is a few comparisons. | 008 |
| A-L11 | Rejected offers are reported only in one debug log line with counts per rule. The API, the page and the database do not show them. | Requirement scope: no contract change, and persistence of rejections belongs to spec 012. | A user or client cannot tell a rejected itinerary from one that does not exist. Diagnosis needs the debug log, and with the log level above `DEBUG` there is no trace at all. | 008 |
| A-L12 | The thresholds are read at startup. Changing them needs a restart, and `docker-compose.yml` does not set them. | It follows the other settings (A-42) and keeps the compose file unchanged. | No per-request or runtime change of the rule. | 008 |
| A-L13 | The mock reserves six invalid itineraries per day (one per defect kind) from 10 itineraries a day, up from three. Days below 10 have none. The mocks themselves are not validated and still serve invalid itineraries. | Every rule needs an invalid itinerary to catch end to end, and the mocks play the role of unreliable providers. | The catalogue of days with 10 or more itineraries differs from spec 007 for the same seed. Valid connections stay in 45 minutes to 6 hours, so the defaults keep separating valid from invalid. A threshold change in the backend that overlaps this range makes valid mock itineraries invalid. | 008 |
| A-L14 | The mock test side restates the six rules and default thresholds on its own and does not import the backend. | The mock module must stay independent of `backend/` (A-10). | The rules exist twice, and a change to one side must be repeated on the other. The mock tests and the backend tests would diverge silently if only one were updated. | 008 |

| A-L15 | `MOCK_MAX_LATENCY_MS` is capped at 60,000 ms. | The cap stops a typo from hanging a mock for hours. It is well above the 5000 ms of the demo range. | A longer delay cannot be configured and startup fails. Raise the cap in `FaultPolicy` if a later test needs it. | 009 |
| A-L16 | Faults use `MOCK_FAULT_SEED`, separate from `MOCK_SEED`. | `MOCK_SEED` fixes the catalogue and must be equal in the three mocks. Faults need their own seed so each provider can fail on different requests. | Both default to 42. Setting only `MOCK_SEED` does not change the fault sequence. | 009 |
| A-L17 | Only latency and HTTP 500 are simulated. | They are enough to exercise timeouts, partial results and retries. | Malformed payloads, dropped connections, HTTP 429 and slow-body streaming are not simulated. | 009 |
| A-L18 | A delayed request blocks its servlet thread (thread-per-request). | It is the simplest way to delay a response in the mock. | Concurrent requests are delayed in parallel while threads are free. Long delays under heavy parallel load can exhaust Tomcat's default 200 threads, which is acceptable for a mock. | 009 |
| A-L19 | The backend is not yet resilient to the faults. | Resilience is the scope of spec 010. | Resolved by spec 010: a slow or failing mock gives a partial result, or a 503 when every provider fails (section 5). | 009 |
| A-L20 | A total failure answers 503 `ALL_PROVIDERS_UNAVAILABLE`, not 200 with an empty list. This replaces the behaviour of A-23. | A client must be able to tell "could not search" from "no flights" without reading the `providers` array ([ADR 0008](docs/adr/0008-provider-resilience-policy.md)). | A client written against spec 004 that expected 200 on a total failure now gets a problem body. The 503 carries the provider statuses. A search where a provider answered but nothing survived validation is still 200 with an empty list. | 010 |
| A-L21 | Retries are not implemented. One failed call is one failure for that search. | A retry must fit inside the shared deadline, so it only helps fast failures, and it multiplies the load on a provider that is already failing. The mocks fail independently of the request, which would make a retry look better than it is with real providers ([ADR 0008](docs/adr/0008-provider-resilience-policy.md)). | A transient provider error loses that provider's offers for the search. Revisit when real providers show transient failures and searches are idempotent. | 010 |
| A-L22 | There is no circuit breaker. | The system is stateless per search and calls providers in parallel, so a broken provider costs the others nothing and a search pays at most one timeout. A breaker adds shared state and tuning for a small gain ([ADR 0008](docs/adr/0008-provider-resilience-policy.md)). | Every search still calls a provider that is known to be down and waits for its timeout. Revisit when slow providers saturate threads or connections across concurrent searches. | 010 |
| A-L23 | There are no outcome metrics. Failures are only logged. | No monitoring stack exists, and each failure already logs provider, outcome, elapsed time and cause ([ADR 0008](docs/adr/0008-provider-resilience-policy.md)). | Failure rates over time cannot be charted or alerted on. Revisit when a metrics backend is added. | 010 |
| A-L24 | The HTTP client timeout is the search timeout plus a 2 s margin (`HTTP_TIMEOUT_MARGIN`). The shared deadline therefore decides `TIMED_OUT`, not the client. | Found by the integration tests against the faulty mocks (section 5.5). | An abandoned call can hold its thread for up to the timeout plus 2 s. This does not delay the response. | 010 |
| A-L25 | The integration tests start the real mock jars as child processes and are skipped, not failed, when the jar is not built. | No new dependency and no Docker needed for a test run. | A build that never runs `mvn -f mock/pom.xml package` silently skips them. Timing checks allow a 1 s margin and assert an upper bound only. | 010 |
| A-46 | `origin`, `destination` and `date` stay mandatory search parameters. Spec 011 was reduced to the route column only, and the optional-filter implementation was dropped, so date-only searches do not exist. A route search still returns every matching offer in one response, with no result cap. | Keeps the search contract agreed after spec 010. Optional filters would have returned a whole day (up to 1,000,000 itineraries per day, A-28) before any pagination existed. | One route at large mock volumes can still produce a large response, high memory use and slow rendering, and may hit the shared deadline (A-19). The response is bounded by spec 012 (first page of 25 offers) and paged by keyset pagination in spec 013. The read of the providers on a miss is addressed by streaming in spec 016. | 011 |
| A-47 | The cached result is the final result: the markup and the validation thresholds are baked into the stored result set. A change to `pricing.markup-percent`, `validation.min-layover` or `validation.max-layover` takes effect for a search key only after its stored set expires (5 minutes by default for a complete set). Stored sets are not recomputed on a configuration change. | A short TTL bounds the staleness, and recomputing or invalidating stored sets on a configuration change adds complexity for little gain. Both settings are read at startup (A-42, A-L12) and a change already needs a restart. | For up to one TTL after a restart with new settings, clients can still see prices or itineraries computed under the old markup or thresholds, and the same search may differ between instances if they restarted at different times. Clearing the stored sets forces an immediate effect. | 012 |
| A-48 | A partial result set expires sooner than a complete one: `result-store.partial-ttl` (default 30 seconds) against `result-store.complete-ttl` (default 5 minutes). | A transient provider failure then heals quickly, instead of serving a degraded result for the full TTL. | While a provider stays down, each key re-aggregates once every 30 seconds. Each re-aggregation calls all three providers again, not only the failed one, and can wait up to the provider timeout (default 6 s), so provider load and latency spikes grow. A possibly large set is rewritten each time. The result can flap between partial and complete from one request to the next. Concurrent requests of one key at an expiry are collapsed into one aggregation by spec 015 (A-59, A-63). A TTL that is too short defeats the cache and one that is too long hides recovery, so both values are configurable. Rejected for now: not caching partial results (every search then hits the failing provider), and re-querying only the failed provider and merging it into the stored set (more complexity, a possible later improvement). | 012 |

| A-49 | Deep paging is bounded by the TTL of the Result_Set. A cursor points to one stored set and is valid only while that set is `ready` and not expired (5 minutes for a complete set, 30 seconds for a partial one, by default). | A cursor that restarted the search would return different offers and shift Pages under the user (section 8.4, ADR 0011). | After the TTL a cursor answers 410 `RESULT_SET_EXPIRED` and the client must search again and start from the first Page. A user who browses slowly through a partial set can lose it within 30 seconds. A client must handle the 410. | 013 |
| A-50 | Users go to the next or previous Page. They cannot jump to Page N, and the API returns no total count and no "page x of y". | Keyset needs no count and no offset. A total is a scan of the set, and spec 014 filters would need one per combination (section 8.5). | A UI can offer only next and previous. Jumping or showing a total needs a contract change and a count strategy. | 013 |
| A-51 | The sort order is fixed: final price ascending, then `itineraryId` ascending. | One order is served by the existing keyset index with no sort step. | A user cannot sort by duration or departure. Another order needs its own index and a cursor bound to it (ADR 0011). | 013 |
| A-52 | The cursor is signed with HMAC-SHA256 and a configured secret. It is tamper-evident, not secret, and its default secret is a development value. | A signature stops forged positions and set ids from reaching the store, and encryption is not needed for non-confidential content (section 8.3). | The default secret must be replaced in production. Changing the secret invalidates open cursors. A client can read the payload, so it must not rely on its format. | 013 |
| A-53 | A page size is one server setting (`result-store.page-size`, default 25). The client cannot choose it. | Keeps the cursor contract and the load per request simple. | A client cannot ask for more or fewer offers per Page. | 013 |

| A-54 | A carrier filter matches on any segment: an offer matches when at least one of its distinct carriers is requested ([ADR 0012](docs/adr/0012-search-filters.md)). | `offer_carrier` already holds one row per distinct carrier, the mock data has no marketing or operating carrier, and the reading is served by an ordered index scan. | An offer with one requested-carrier leg and other carriers on the rest still matches. "Only these airlines" cannot be asked for and would need another query shape. | 014 |
| A-55 | No total count of matches, with or without filters. The UI shows "N offers on this page" and Previous and Next only. | A count of a filtered set is a scan of its matches, which is the cost keyset paging avoids (section 8.5). | A user cannot see how many offers match or how many pages exist. A total needs a contract change and a count strategy. | 014 |
| A-56 | Cursors of spec 013 (version 1) are invalid after this spec is deployed and answer 400 `INVALID_CURSOR`. Version 2 cursors carry the filter. | The filter must be bound to the cursor, which changes the payload. Keeping a second format alive for at most one TTL was not worth it (ADR 0012). | A user holding an old cursor sees an error and repeats the search. The exposure is at most the TTL of a stored set, 5 minutes for a complete set. | 014 |
| A-57 | `maxPrice` is inclusive and compares the final price, markup included. It accepts at most two decimals and `0`. The base price is not compared or exposed. | The final price is the only price the user sees, and "up to" reads as less than or equal. | An offer at exactly the value matches. A user cannot filter on the provider price. A value with more than two decimals is rejected, not rounded. | 014 |
| A-58 | The carrier index denormalises the final price into `offer_carrier` and a request accepts at most 10 distinct carriers. | The price in the index gives the order without the `offer` table, and the cap bounds the rows read by the several-carrier query ([ADR 0012](docs/adr/0012-search-filters.md)). | Extra storage and write cost on every save, and a migration that rewrites existing rows. An eleventh carrier answers 400 `INVALID_CARRIER`. Write cost on 1M-offer sets is not measured yet. | 014 |
| A-59 | Single flight is in process: one `SingleFlight` map per Backend instance, keyed by `SearchKey` ([ADR 0013](docs/adr/0013-stampede-and-stale-policy.md)). | A waiting Follower holds no database connection, nothing new is deployed, and the outcome is shared in memory so each caller builds its own filtered Page. A `building` row or an advisory lock would need polling or a connection per waiter. | With N instances, a provider can get N calls per key instead of one. Move to a database-level lock when this is a measurable cost or rate-limit problem. | 015 |
| A-60 | A stale set is served only when every provider failed, and only within `result-store.stale-window` (default 10 minutes) after expiry. A live result with at least one successful provider always wins. | Freshness is not traded for availability when availability is not at risk, and the user is told with `page.stale`. | A partial failure returns the partial live result even when a fuller stale set exists. Stored sets live 10 minutes longer by default, which adds storage. Stale-while-revalidate and negative caching were rejected. | 015 |
| A-61 | A stale Page has no Cursors. | A Cursor reads only a fresh set (`findReadyById`), so one into a stale set would answer 410. | While the providers are down a user sees the first Page only and cannot page further. | 015 |
| A-62 | A long miss holds its Followers. A Follower waits at most `result-store.single-flight-wait` (default 15 seconds) and then gets 503 `SEARCH_UNAVAILABLE`, without starting its own aggregation. The Leader still finishes and saves. | An own aggregation after the bound would recreate the stampede exactly when the providers are slow. | A miss longer than the bound is worse for Followers than for the Leader, and a retry a few seconds later is served from the store. Parked Followers occupy request threads. The bound must stay above the provider timeout (6 s) plus the save time, and large sets (spec 016) may need a larger value. | 015 |
| A-63 | Failures are shared by the flight but neither stored nor remembered. | A temporary outage does not stick after the providers recover. Retry policy belongs to [ADR 0008](docs/adr/0008-provider-resilience-policy.md). | During a long outage every search after a flight ends starts a new flight, one per key at a time. The partial-set expiry herd is handled by the flight, with no jitter. | 015 |

Measured limits of spec 016 are in section 9.8. The register is consolidated and reviewed in spec 017.

## 11. AI tools and workflows

Pending: spec 017 (summary). The running log is [docs/AI_WORKFLOW.md](docs/AI_WORKFLOW.md), and each spec adds an entry as part of its definition of done.
