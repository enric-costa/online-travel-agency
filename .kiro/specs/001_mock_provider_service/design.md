# Design Document

## Overview

The Mock Provider Service is a new Maven module, `mock/`, built into one Docker image and started three times (Alpha, Beta, Gamma). Each container serves the same deterministic Flight Catalogue through `GET /itineraries?origin=&destination=&date=`, where every parameter is an optional filter. The endpoint returns itineraries, not individual flights: each result has one or more flight segments and one total price. The container's environment variables choose its Provider Id, Output Format, Seed and Catalogue Window. Only the Provider Id and the Output Format change what a container returns. The Catalogue itself comes from the Seed and the Catalogue Window, which are the same in all three.

### Key decisions

- **Separate module, Java 25 + Spring Boot 4.2.0.** It reuses the backend toolchain, Dockerfile pattern and ArchUnit approach. The choice is recorded in ADR 0002, which compares a Node runtime, plain JDK `HttpServer` and Spring Boot. The module has no dependency on `backend/` (Requirement 9.5), so the two can evolve independently. A copied `pom.xml` parent is the price.
- **Hexagonal split, kept small.** `com.ota.mock.domain` holds the catalogue, the generator and the search rule. `com.ota.mock.infrastructure` holds the HTTP endpoint, the Format Writers and the configuration. The domain needs no port, because it has no outbound dependency. The Format Writers sit behind a small interface only so the controller can use whichever one the configuration selects.
- **A dated catalogue over a Catalogue Window, generated day by day.** The catalogue is not a daily schedule. It covers `MOCK_DAYS` consecutive days from `MOCK_START_DATE` (defaults `7` and `2026-01-01`), and every flight has concrete UTC departure and arrival instants. Each Catalogue Day is generated from its own random stream, derived from the Seed and the day's date, so days have different flights, and a day's flights do not depend on the window's start or length. This per-day independence is what spec 015 needs to generate 100k to 1M flights per day lazily and stream them. A date outside the window returns the Empty Payload. The window has a fixed default rather than "today", because the generator must not read the clock. All times are UTC. Time zone normalisation is out of scope here and belongs to spec 006.
- **All filters optional.** `origin`, `destination` and `date` are each optional. An omitted or empty filter places no constraint, so a request with none returns the provider's whole catalogue. At this spec's size that is at most 31 × 999 flights. At spec 015 volumes it means streaming, which that spec owns.
- **One catalogue, three provider views.** Each catalogue itinerary records which providers offer it and the price at each. Shared itineraries have identical segment data everywhere and differ only by price, so spec 006 can group them and spec 007 can pick the cheapest.
- **Deterministic randomness.** The generator uses `java.util.SplittableRandom(seed)`, whose algorithm is fixed by the JDK specification. It reads no clock, no environment and no iteration-order-dependent collection.
- **No third-party XML or CSV library.** XML is written with the JDK StAX `XMLStreamWriter`, which escapes text and attributes. CSV is a few lines of RFC 4180 quoting. JSON uses the Jackson that Spring Boot already provides. This keeps the dependency set small and the formats under control.
- **Property tests without a PBT library.** jqwik runs on the JUnit 5 platform and is in maintenance mode. Spring Boot 4 ships JUnit 6, so compatibility is not assured. The properties are written as JUnit `@ParameterizedTest` methods over at least 100 seeded cases each, using a small generator helper in test code. The cost is that there is no automatic shrinking. Each failing case prints its seed so it can be reproduced.

## Architecture

```mermaid
flowchart LR
  subgraph Compose[docker-compose.yml]
    A[mock-alpha :8081<br/>ALPHA / JSON]
    B[mock-beta :8082<br/>BETA / XML]
    G[mock-gamma :8083<br/>GAMMA / CSV]
  end
  IMG[(one mock image)] --> A
  IMG --> B
  IMG --> G
  Client[curl / later: Backend adapters] -->|GET /itineraries| A
  Client --> B
  Client --> G
```

```mermaid
flowchart TB
  subgraph infra[com.ota.mock.infrastructure]
    Ctl[web.SearchController]
    Health[web.HealthController]
    W[format.FlightFormatWriter]
    JW[JsonFlightWriter]
    XW[XmlFlightWriter]
    CW[CsvFlightWriter]
    Cfg[config.MockProperties + MockConfiguration]
  end
  subgraph dom[com.ota.mock.domain]
    FS[FlightSearch]
    Cat[FlightCatalogue]
    Gen[CatalogueGenerator]
    M[Segment / ProviderOffer / Money / ProviderId]
  end
  Ctl --> FS
  Ctl --> W
  W -.implemented by.-> JW
  W -.implemented by.-> XW
  W -.implemented by.-> CW
  Cfg -->|wires seed, provider, writer| FS
  Cfg --> Gen
  FS --> Cat
  Gen --> Cat
  infra --> dom
```

Request flow for one Search Request: the controller validates the parameters, builds a `SearchCriteria`, calls `FlightSearch.search(providerId, criteria)`, passes the resulting `ProviderOffer` list to the configured writer, and returns the string with the writer's content type. `MockConfiguration` is the composition root. It validates the environment-driven settings, runs the generator once at startup, and builds the `FlightSearch` and the single selected writer bean.

## Components and Interfaces

### Domain (`com.ota.mock.domain`, plain Java, no framework or format imports)

```java
public enum ProviderId { ALPHA, BETA, GAMMA }

public record Money(BigDecimal amount, String currency) {}            // scale 2, currency "EUR"

public record Segment(String carrierCode, String carrierName, String flightNumber,
                      String origin, String destination,
                      Instant departure, Instant arrival) {}          // flightNumber includes the carrier code, e.g. "IB3201"

public record ProviderOffer(ProviderId provider, String offerId,
                            List<Segment> segments, Money price) {}   // what a provider returns for a date

public record SearchCriteria(Optional<String> origin, Optional<String> destination,
                             Optional<LocalDate> date) {
    public static SearchCriteria any();                                 // no filters
}
```

`SearchCriteria` normalises present origin and destination codes to upper case in its constructor, which gives the case-insensitive behaviour of Requirement 2.6 in one place. An empty `Optional` means "no constraint on this field" (Requirement 2.7).

```java
public record CatalogueWindow(LocalDate startDate, int days) {         // 1 <= days <= 31
    public boolean contains(LocalDate date);
    public List<LocalDate> dates();                                     // startDate .. startDate + days - 1
}

public record CatalogueItinerary(String itineraryId, List<Segment> segments,
                                 Map<ProviderId, Money> priceByProvider, Defect defect) {
    public LocalDate departureDate();                                   // UTC date of the first departure
}

public enum Defect { NONE, SECOND_LEG_BEFORE_FIRST_ARRIVAL, SHORT_LAYOVER, AIRPORT_MISMATCH }

public record FlightCatalogue(CatalogueWindow window, List<String> airports,
                              List<CatalogueItinerary> itineraries) {
    public int flightCountOn(LocalDate date);                           // distinct Segments departing that UTC day
}
```

The catalogue stores concrete `Segment`s with UTC instants. The old `ScheduledSegment` (time of day plus day offset) is removed. A connection's second segment may depart on the next UTC day, but the itinerary's departure date is always the date of its first segment and always a Catalogue Day. `priceByProvider` is the provider membership: a provider offers an itinerary exactly when it has a price entry.

```java
public final class CatalogueGenerator {
    public static FlightCatalogue generate(long seed, CatalogueWindow window);   // pure and deterministic
}

public final class FlightSearch {
    public FlightSearch(FlightCatalogue catalogue);
    public List<ProviderOffer> search(ProviderId provider, SearchCriteria criteria);
}
```

`FlightSearch.search` selects the itineraries that the provider offers and that match every present filter: first segment origin, last segment destination, and departure date. It maps each to a `ProviderOffer` with the provider's price, and returns them sorted by first departure then `offerId`. `offerId` is `<PROVIDER>-<itineraryId>`, so it is stable across calls. Itinerary ids include the day, for example `D03-I0042`, so they are unique across the window. The search indexes itineraries by departure date at construction, so a dated search scans one day. A date outside the window gives an empty list.

### Catalogue generation rules

The generator builds the catalogue in a fixed order so that the same seed and window give the same result:

1. From a catalogue-level random stream `SplittableRandom(seed)`: choose the airport count (5 to 10) and take that many codes from a fixed list of real IATA codes, and choose carriers from a fixed list (code and name). These are shared by every day.
2. For each Catalogue Day, in date order, derive a day stream from the Seed and the day's epoch-day number (for example `new SplittableRandom(mix(seed, date.toEpochDay()))`, with a fixed mixing function). A day's flights therefore depend only on the Seed and that date, not on the window's start or length.
3. Within a day, create direct flights between airport pairs until that day's flight count reaches its target (200 to 999, drawn from the day stream). Departure instants fall on that UTC day. Durations and base prices come from the day stream.
4. Create that day's connecting itineraries by pairing a flight into a hub with a later flight out of the same hub. A valid connection has a layover between 45 minutes and 6 hours, so its second segment may depart on the next UTC day. That segment is an extra flight attributed to the itinerary's departure day.
5. Assign providers and prices. Itineraries are assigned in a repeating pattern drawn from the day stream: offered by all three, offered by two, offered by one. Each provider price is the base price times a provider factor in `[0.90, 1.15]`, rounded to cents. A forced prefix in every day guarantees at least one itinerary of each kind, including one offered by all three at three different prices, so the invariants of Requirement 3 hold for every seed and every day rather than by chance.
6. Append that day's Invalid Itineraries, at least one per `Defect` value other than `NONE`: a second segment that departs before the first arrives, a layover under 30 minutes, and a second segment that leaves from a different airport than the first arrives at. Each is offered by at least one provider.

Guaranteeing the coverage per day, not only per catalogue, means any single-date search on a busy route can show every case, and spec 015 can keep the same rules when it generates days lazily.

### Infrastructure (`com.ota.mock.infrastructure`)

```java
public interface FlightFormatWriter {
    String contentType();                                               // e.g. "application/json"
    String write(List<ProviderOffer> offers);                           // an empty list gives the Empty Payload
}
```

- `web.SearchController` maps `GET /itineraries`. All three parameters are optional. An absent or blank value becomes an empty `Optional` in `SearchCriteria`. A present, non-blank value is validated: `origin` and `destination` against `^[A-Za-z]{3}$`, `date` with `LocalDate.parse`. A violation returns 400 and `text/plain` with a message such as `invalid parameter: date`. A missing parameter is never an error. It returns the writer output as a `String` with an explicit `Content-Type`.
- `web.HealthController` maps `GET /health` and returns 200 with `{"status":"UP"}`.
- `config.MockProperties` is a `@ConfigurationProperties("mock")` record with `providerId`, `format`, `seed`, `startDate` and `days`, bound from `MOCK_PROVIDER_ID`, `MOCK_FORMAT`, `MOCK_SEED`, `MOCK_START_DATE` and `MOCK_DAYS` through `application.yml`.
- `config.MockConfiguration` validates the properties and fails startup with `IllegalStateException` messages: `MOCK_PROVIDER_ID is required (ALPHA, BETA or GAMMA)`, `MOCK_FORMAT is required`, `MOCK_FORMAT must be one of JSON, XML, CSV but was 'X'`, `MOCK_START_DATE must be an ISO-8601 date but was 'X'`, and `MOCK_DAYS must be an integer between 1 and 31 but was 'X'`. Blank values take the defaults: seed `42`, start date `2026-01-01`, days `7`. It builds the `CatalogueWindow` and generates the catalogue once at startup.

### Wire formats

All timestamps are UTC. Each format uses its own field names and its own date-time and price notation.

**Alpha (JSON list)**: ISO-8601 instants, price as a JSON number.

```json
[{"id":"ALPHA-0412","price":{"amount":129.90,"currency":"EUR"},
  "legs":[{"carrier":"IB","carrierName":"Iberia","flightNo":"IB3201",
           "from":"MAD","to":"BCN","departs":"2026-01-03T08:30:00Z","arrives":"2026-01-03T09:45:00Z"}]}]
```

**Beta (nested XML)**: compact date-time `yyyyMMdd'T'HHmm'Z'`, price in integer minor units. Each segment sits at `FlightSearchResponse/Results/Result/Journey/Slice/Flight`, which is five levels below the root.

```xml
<FlightSearchResponse>
  <Results>
    <Result ref="BETA-0412">
      <Fare><Total currency="EUR" minor="12990"/></Fare>
      <Journey>
        <Slice seq="1">
          <Flight>
            <Airline code="IB">Iberia</Airline>
            <Number>3201</Number>
            <Route><Origin>MAD</Origin><Destination>BCN</Destination></Route>
            <Times><Departure>20260103T0830Z</Departure><Arrival>20260103T0945Z</Arrival></Times>
          </Flight>
        </Slice>
      </Journey>
    </Result>
  </Results>
</FlightSearchResponse>
```

The Empty Payload is `<FlightSearchResponse><Results/></FlightSearchResponse>`. `Number` holds the digits after the carrier code. A reader concatenates `Airline/@code` and `Number` to recover the flight number.

**Gamma (comma-separated stream)**: epoch seconds, price as a two-decimal string, one line per itinerary after a header line.

```
ref,total,ccy,segments
GAMMA-0412,129.90,EUR,IB3201:Iberia:MAD:BCN:1767429000:1767433500
GAMMA-0907,210.40,EUR,IB3201:Iberia:MAD:BCN:1767429000:1767433500|VY1022:Vueling:BCN:AMS:1767438300:1767445500
```

Inside the `segments` field, segments are separated by `|` and each segment's parts by `:`. Reserved characters inside a part (`%`, `|`, `:`, `,`, CR, LF) are percent-encoded, so the field never contains a raw separator. The CSV layer then applies RFC 4180 quoting to any field with a comma, quote or line break. The Empty Payload is the header line only. Lines end with `\n`.

### Deployment

- `mock/Dockerfile` copies the backend Dockerfile pattern: Maven 3.9 on Temurin 25 to build, Temurin 25 JRE to run, `curl` installed for the Healthcheck, a non-root user, and port 8080 inside the container.
- `docker-compose.yml` gains three services built from `./mock`:

| Service | Host port | `MOCK_PROVIDER_ID` | `MOCK_FORMAT` | `MOCK_SEED` |
|---|---|---|---|---|
| `mock-alpha` | 8081 | `ALPHA` | `JSON` | `42` |
| `mock-beta` | 8082 | `BETA` | `XML` | `42` |
| `mock-gamma` | 8083 | `GAMMA` | `CSV` | `42` |

All three also set the same `MOCK_START_DATE=2026-01-01` and `MOCK_DAYS=7`. These equal the defaults, but stating them in the Compose File makes the shared window visible (Requirement 8.4).

Each has a Healthcheck that runs `curl -fsS http://localhost:8080/health`. The Backend and the Frontend do not depend on the mocks yet (spec 002 adds that). No latency or failure variables are defined.

## Data Models

The domain records above are the data model. The mock keeps no persistent state: the catalogue is held in memory and built once at startup from the Seed and the Catalogue Window.

Catalogue size is bounded by construction: at most 10 airports, between 200 and 999 flights per day, and at most 31 days, so at most about 31k flights in memory. `FlightSearch` keeps one map from departure date to that day's itineraries, built once. A dated search scans one day. An undated search scans the whole window in date order. No further index is added without a measured need. Spec 015 replaces the in-memory catalogue with per-day lazy generation and streaming output for 100k to 1M flights per day.

## Error Handling

| Situation | Behaviour |
|---|---|
| `MOCK_PROVIDER_ID` or `MOCK_FORMAT` missing or invalid | Startup fails, and the message names the variable and (for the format) lists accepted values. The container exits and Compose shows it as unhealthy. |
| `MOCK_START_DATE` or `MOCK_DAYS` invalid | Startup fails, and the message names the variable and the rejected value. |
| Malformed `origin`, `destination` or `date` | HTTP 400, `text/plain`, message names the first invalid parameter. |
| Omitted or blank `origin`, `destination` or `date` | Not an error. That filter places no constraint. |
| No filters at all | HTTP 200 with every itinerary the provider offers in the window. |
| Valid parameters, no match | HTTP 200 with the format's Empty Payload. |
| Date outside the Catalogue Window | HTTP 200 with the format's Empty Payload. |
| Unexpected exception while writing | HTTP 500 from the framework default. No custom failure simulation exists in this spec. |

## Testing Strategy

The mock is plain request-response logic with a deterministic core, so the main tests are unit tests on the domain and the writers, plus property tests over many seeds, and a small number of HTTP integration tests. The property tests use JUnit 6 `@ParameterizedTest` with at least 100 seeded cases per property (see Key decisions for the library choice). Every property test tags itself `Feature: 001_mock_provider_service, Property N: <title>` in its display name.

Test levels:

- **Unit and property tests** (`CatalogueGeneratorTest`, `FlightSearchTest`, `JsonFlightWriterTest`, `XmlFlightWriterTest`, `CsvFlightWriterTest`). The writers are checked by round trip: an independent reader in test code parses the output back into `ProviderOffer`-comparable values, and the result equals the input.
- **Example tests**: configuration validation (missing and invalid variables, default seed, default and invalid start date and days), 400 parameter errors, Empty Payload per format, and the differing field names and notations across formats.
- **Integration tests** (`@SpringBootTest` with MockMvc, one per Output Format via property overrides): status, content type and content of `/itineraries`, unknown route returns an Empty Payload, malformed parameters return 400, omitted and blank parameters return 200, no filters returns every offered itinerary, a date outside the window returns an Empty Payload, and `/health` returns 200.

Property tests use small windows (1 to 3 days) so each seeded case stays fast.
- **Architecture test** (`ArchitectureTest`, ArchUnit): `com.ota.mock.domain..` must not depend on `com.ota.mock.infrastructure..`, `org.springframework..`, `tools.jackson..`, `com.fasterxml..`, `javax.xml..` or `jakarta.xml..`. It also asserts that the domain package exists. The domain will have classes from the start, so the rules do not need `allowEmptyShould`.
- **Compose smoke check**: after `docker compose up --build`, `curl` each of ports 8081, 8082 and 8083 with a known route and date and expect HTTP 200 and the right content type. This is run by hand and the result is recorded.

## Correctness Properties

*A property is a characteristic that should hold across all valid executions. Each one below is a universal statement checked by a property test.*

### Property 1: Catalogue generation is deterministic

*For any* seed and Catalogue Window, generating a Flight Catalogue twice produces equal catalogues.

**Validates: Requirements 3.2, 3.10**

### Property 2: Catalogue size bounds

*For any* seed and Catalogue Window, the generated catalogue has between 5 and 10 airports, and for every Catalogue Day between 200 and 999 flights depart on that day.

**Validates: Requirements 3.1**

### Property 3: Catalogue coverage invariants

*For any* seed, Catalogue Window and Catalogue Day, the itineraries departing on that day contain at least one direct itinerary and one connecting itinerary, at least one itinerary offered by exactly one provider, at least one offered by at least two providers, at least one offered by all three, and at least one invalid itinerary for each of the three defect kinds. In every itinerary offered by two or more providers, at least two providers have different prices, and in the itinerary offered by all three, the prices differ.

**Validates: Requirements 3.3, 3.4, 3.5, 3.6, 3.7, 3.8**

### Property 4: Search equals the reference filter

*For any* seed, Catalogue Window, provider and criteria in which each of origin, destination and date is independently present or absent, the result of `FlightSearch.search` contains exactly the itineraries of that provider whose first-segment origin, last-segment destination and first-departure date (UTC) equal every present criterion, and no others. With no criteria present, that is every itinerary the provider offers. Dates are drawn from inside and outside the window.

**Validates: Requirements 2.2, 2.7, 2.8, 2.9, 4.1**

### Property 5: Airport codes are case-insensitive

*For any* seed, provider, route and date, and *for any* letter-case variant of the origin and destination codes, the search result equals the result for the upper-case codes.

**Validates: Requirements 2.6**

### Property 6: Shared itineraries differ only by price across providers

*For any* seed, date and itinerary offered by several providers, the segment data (carrier, flight numbers, airports, departure and arrival times) is equal in every provider's offer, and only the price and the offer id may differ.

**Validates: Requirements 4.2**

### Property 7: Search is repeatable

*For any* seed, Catalogue Window and search criteria (with any filters absent), running the same search twice returns equal lists in the same order.

**Validates: Requirements 4.3**

### Property 13: The catalogue is dated, not a repeated schedule

*For any* seed and Catalogue Window, every itinerary's departure date is a Catalogue Day. Where the window has two or more days, at least two Catalogue Days have different sets of flights when compared by carrier, flight number, route and UTC time of day.

**Validates: Requirements 3.11, 3.12**

### Property 14: A day does not depend on the rest of the window

*For any* seed and date, the itineraries departing on that date are equal whether the date is generated in a one-day window or inside a longer window that contains it.

**Validates: Requirements 3.2, 3.12**

### Property 8: JSON writer round trip

*For any* list of provider offers, including empty lists and offers with hostile airline names, parsing the writer's JSON output yields a list equal to the input in every field the format carries (carrier, carrier name, flight number, airports, departure, arrival, price, currency).

**Validates: Requirements 4.4, 4.5, 5.1, 5.3**

### Property 9: XML writer round trip

*For any* list of provider offers, including empty lists and airline names containing `<`, `>`, `&`, quotes and non-ASCII characters, the output is a well-formed XML document with one root element, and parsing it yields a list equal to the input in every field the format carries.

**Validates: Requirements 4.4, 4.5, 6.1, 6.4, 6.5**

### Property 10: XML segments are deeply nested

*For any* non-empty list of provider offers, every flight element in the XML output is at least three element levels below the document root.

**Validates: Requirements 6.3**

### Property 11: CSV writer round trip

*For any* list of provider offers, including empty lists and airline names containing commas, quotes, line breaks, `|`, `:` and `%`, parsing the output with an RFC 4180 reader and the segment decoder yields a list equal to the input in every field the format carries.

**Validates: Requirements 4.4, 4.5, 7.1, 7.4, 7.5**

### Property 12: CSV has one line per itinerary

*For any* list of provider offers, the number of logical records in the CSV output, after the header, equals the number of offers, and every offer's segments appear in a single record.

**Validates: Requirements 7.3**
