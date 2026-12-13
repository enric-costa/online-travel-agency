# Design Document

## Overview

The Backend gains a provider boundary. The domain defines a small common model (`ProviderOffer`, `FlightSegment`, `Money`), a `FlightSearch` request and a `FlightProvider` port. The infrastructure supplies one generic HTTP adapter and three payload parsers (JSON, nested XML, CSV-like). Configuration provides the three base URLs, and the Composition Root wires one adapter per provider. Nothing calls the adapters yet. Spec 003 consumes the port.

### Key decisions

- **One HTTP adapter, three parsers.** The three Alpha, Beta and Gamma Adapters differ only in the format they parse. `HttpFlightProvider` does the request and the status handling once, and delegates to a `ProviderPayloadParser`. The "Alpha Adapter" of the requirements is `HttpFlightProvider` built with `AlphaJsonParser`, and likewise for Beta and Gamma. This avoids three copies of the same transport code, while keeping each format isolated and testable on a fixture string.
- **Declarative `@HttpExchange` client, no hand-written HTTP code.** One interface, `ProviderHttpApi`, declares `GET /itineraries` with `@GetExchange`. Spring's `HttpServiceProxyFactory`, backed by a `RestClient`, generates the implementation, one proxy per provider with its own base URL. This is part of `spring-web`, which the Backend already has through `spring-boot-starter-webmvc`, so it adds no dependency and avoids Spring Cloud OpenFeign. The alternatives were hand-written `java.net.http.HttpClient` code (more code to write and test) and OpenFeign (a new dependency family for a single endpoint). The choice is recorded in an ADR (Requirement 11.8). The HTTP interface is an infrastructure detail and never appears in the domain.
- **Parsers use what the JDK and Spring Boot already ship.** JSON uses Jackson 3 (`tools.jackson`), which Spring Boot 4 provides. XML uses StAX with DTD and external entities disabled. CSV is a small RFC 4180 reader plus a percent decoder, because the Gamma format nests its own separators inside the CSV `segments` field. No new dependency is added.
- **Parse the whole payload or fail.** A parser either returns every offer or throws `ProviderParsingException`. It never returns the offers it could read. This follows Requirement 7.4 and prevents silently wrong data.
- **Domain constructors validate, parsers translate.** `FlightSegment`, `ProviderOffer` and `Money` reject invalid values with `IllegalArgumentException`. Parsers catch that and rethrow `ProviderParsingException` with the provider id and the location of the offending offer. Parsers do not duplicate domain rules.
- **Normalisation lives in the model, not in each parser.** `FlightSegment` upper-cases the carrier code, the origin and the destination in its constructor. Times are `Instant`, which is UTC by definition. Parsers only convert each wire notation to an `Instant`.
- **Gamma carrier code.** The Gamma payload has no carrier code field, so the Gamma parser takes the first two characters of the flight number. This works because IATA carrier designators are two characters. If a flight number is shorter than that, the parser raises a parsing error.
- **Exceptions are part of the port contract.** `ProviderParsingException` and `ProviderCommunicationException` live in the domain, as unchecked exceptions. They carry only domain terms (provider id, location, HTTP status). Spec 010 will map them to provider statuses.
- **No timeouts, retries or streaming here.** These belong to specs 010 and 015. The `RestClient` is used with its default request factory settings and the whole body is read as a `String`. This is a known risk for a slow provider, recorded for spec 010.

## Architecture

```mermaid
flowchart LR
  subgraph domain[com.ota.domain]
    FP[FlightProvider port]
    FS[FlightSearch]
    PO[ProviderOffer / FlightSegment / Money / ProviderId]
    EX[ProviderParsingException / ProviderCommunicationException]
  end
  subgraph infra[com.ota.infrastructure.provider]
    H[HttpFlightProvider]
    API["ProviderHttpApi (@HttpExchange)"]
    PP[ProviderPayloadParser]
    AJ[AlphaJsonParser]
    BX[BetaXmlParser]
    GC[GammaCsvParser]
    CFG[ProvidersProperties + ProvidersConfiguration]
  end
  H -. implements .-> FP
  H --> API
  H --> PP
  AJ -. implements .-> PP
  BX -. implements .-> PP
  GC -. implements .-> PP
  CFG -->|creates 3 adapters| H
  infra --> domain
  API -->|HTTP GET /itineraries| M[(mock-alpha / beta / gamma)]
```

Request flow for one provider call: the caller invokes `FlightProvider.search(FlightSearch)`. `HttpFlightProvider` calls `ProviderHttpApi.itineraries(origin, destination, date)`, which the generated proxy sends as `GET <baseUrl>/itineraries?origin=&destination=&date=`. A non-2xx status or an I/O failure surfaces as a Spring exception and becomes `ProviderCommunicationException`. A 2xx body goes to the parser, which returns `List<ProviderOffer>` or throws `ProviderParsingException`.

Package layout (backend):

```
com.ota.domain
  ProviderId, Money, FlightSegment, ProviderOffer, FlightSearch, FlightProvider
  ProviderParsingException, ProviderCommunicationException
com.ota.infrastructure.provider
  ProviderHttpApi, HttpFlightProvider, ProviderPayloadParser
  AlphaJsonParser, BetaXmlParser, GammaCsvParser
  ProvidersProperties, ProvidersConfiguration
```

## Components and Interfaces

### Domain (`com.ota.domain`, plain Java, no framework, HTTP or parser imports)

```java
public enum ProviderId { ALPHA, BETA, GAMMA }

public record Money(BigDecimal amount, String currency) {
    // Compact constructor: amount non-null and >= 0, set to scale 2 with
    // setScale(2) (throws ArithmeticException -> IllegalArgumentException if cents would be lost);
    // currency is 3 upper-case letters.
}

public record FlightSegment(String carrierCode, String carrierName, String flightNumber,
                            String origin, String destination,
                            Instant departure, Instant arrival) {
    // Compact constructor: every field non-null, strings non-blank; carrierCode, origin and
    // destination are upper-cased and trimmed; origin and destination match [A-Z]{3};
    // flightNumber starts with carrierCode.
}

public record ProviderOffer(ProviderId provider, String offerId,
                            List<FlightSegment> segments, Money price) {
    // Compact constructor: offerId non-blank; segments non-empty and copied immutably.
    // The message of every IllegalArgumentException names the offer id and the field.
}

public record FlightSearch(String origin, String destination, LocalDate date) {
    // Compact constructor: origin and destination match [A-Za-z]{3} and are upper-cased; date non-null.
}

public interface FlightProvider {
    ProviderId id();
    List<ProviderOffer> search(FlightSearch search);   // empty list when nothing matches
}

public class ProviderParsingException extends RuntimeException {
    public ProviderParsingException(ProviderId provider, String location, String message, Throwable cause);
    public ProviderId provider();
    public Optional<String> location();                 // offer ref, line number or element path
}

public class ProviderCommunicationException extends RuntimeException {
    public ProviderCommunicationException(ProviderId provider, OptionalInt httpStatus, String message, Throwable cause);
    public ProviderId provider();
    public OptionalInt httpStatus();
}
```

Notes on the model:

- The common model is deliberately minimal. Specs 006 to 008 extend it (itinerary identity, markup, validation). The `Flight Number` is a `String` that already includes the carrier code, as every provider format can reproduce it.
- `Money` is positive-scale-2 `BigDecimal`. Alpha sends a JSON number, so the Alpha parser reads it as `BigDecimal` and not as `double`.
- `flightNumber` starting with `carrierCode` is validated in the domain so that all three formats are held to the same identity rule. Beta builds it by concatenation, Alpha and Gamma carry it whole.

### Infrastructure (`com.ota.infrastructure.provider`)

```java
public interface ProviderPayloadParser {
    ProviderId providerId();
    List<ProviderOffer> parse(String payload);          // all offers or ProviderParsingException
}

public interface ProviderHttpApi {
    @GetExchange("/itineraries")
    String itineraries(@RequestParam String origin, @RequestParam String destination,
                       @RequestParam String date);   // ISO-8601, e.g. 2026-01-03
}

public final class HttpFlightProvider implements FlightProvider {
    public HttpFlightProvider(ProviderPayloadParser parser, ProviderHttpApi api);
}
```

`ProviderHttpApi` has no implementation class in the code base. `ProviderHttpApi` returns the body as a `String`, so the parser, not the HTTP layer, owns the format. The date is a `String` so that the ISO-8601 format is explicit: `HttpFlightProvider` passes `search.date().toString()`.

`HttpFlightProvider.search` calls the API and passes the body to the parser. It catches `RestClientResponseException` (any non-2xx status, since `RestClient` raises it by default) and rethrows `ProviderCommunicationException` with the status, and catches `ResourceAccessException` (I/O failure, connection refused) and rethrows it with the cause. It does not retry. It never catches `ProviderParsingException`.

**`AlphaJsonParser`.** Reads the document as a Jackson tree. The root must be an array. For each element: `id`, `price.amount` (read with `decimalValue()`), `price.currency`, and `legs[]` with `carrier`, `carrierName`, `flightNo`, `from`, `to`, `departs`, `arrives`. Instants are parsed with `Instant.parse`. A missing node, a wrong node type, or a non-array root is a parsing error naming the JSON path.

**`BetaXmlParser`.** Uses a StAX `XMLStreamReader` created from an `XMLInputFactory` with `IS_SUPPORTING_EXTERNAL_ENTITIES=false`, `SUPPORT_DTD=false` and `IS_NAMESPACE_AWARE=false`. It walks `FlightSearchResponse/Results/Result` and for each `Result` reads `@ref`, `Fare/Total/@currency`, `Fare/Total/@minor` (integer minor units, converted with `BigDecimal.valueOf(minor, 2)`), and each `Journey/Slice` with `@seq` and `Flight`: `Airline/@code`, `Airline` text, `Number`, `Route/Origin`, `Route/Destination`, `Times/Departure`, `Times/Arrival`. The flight number is `code + Number`. Date-times use a `DateTimeFormatter` for `yyyyMMdd'T'HHmm'Z'` in UTC. Slices are sorted by `seq` before building the segments, and a missing or duplicate `seq` is a parsing error. A wrong root element name is a parsing error.

**`GammaCsvParser`.** Reads the payload with a small RFC 4180 record reader (quoted fields, doubled quotes, line breaks inside quotes, `\n` or `\r\n` line ends). The first record must be the header `ref,total,ccy,segments`. Each later record must have four fields. The `segments` field is split on `|`, each segment on `:` into six parts (flight number, carrier name, origin, destination, departure epoch seconds, arrival epoch seconds), and each part is percent-decoded (`%XX`, an invalid escape is a parsing error). The carrier code is the first two characters of the flight number. The total is parsed with `new BigDecimal(String)`. A blank trailing line is ignored. The location reported for a Gamma error is the record's line number, and the field name.

All three parsers share one small helper (`ParsingSupport`) that wraps domain `IllegalArgumentException`, `DateTimeParseException` and `NumberFormatException` into `ProviderParsingException` with provider id, location, field and offending value. The helper keeps the error messages consistent, so Requirement 7 is tested once per rule.

### Configuration and wiring

```java
@ConfigurationProperties("providers")
public record ProvidersProperties(URI alphaBaseUrl, URI betaBaseUrl, URI gammaBaseUrl) {}
```

Bound from `application.yml` as `providers.alpha-base-url`, `providers.beta-base-url` and `providers.gamma-base-url`, with the environment overrides `PROVIDERS_ALPHA_BASE_URL`, `PROVIDERS_BETA_BASE_URL` and `PROVIDERS_GAMMA_BASE_URL`. Defaults in `application.yml` point to `http://localhost:8081`, `:8082` and `:8083` so that local runs against the Compose mocks work.

`ProvidersConfiguration` is the wiring class. It validates each URL (absolute, scheme `http` or `https`, host present) and fails startup with `IllegalStateException("providers.alpha-base-url must be an absolute http(s) URL but was '...'")`. It then exposes three `FlightProvider` beans, one per provider. For each one it builds a `RestClient` with `RestClient.builder().baseUrl(url)`, creates the `ProviderHttpApi` proxy with `HttpServiceProxyFactory.builderFor(RestClientAdapter.create(restClient)).build().createClient(ProviderHttpApi.class)`, and passes it with the provider's parser to `new HttpFlightProvider(parser, api)`. `OtaApplication` remains the Composition Root in spirit, and `ProvidersConfiguration` is the part of it that handles providers.

### Docker Compose

The `backend` service gains:

```yaml
environment:
  PROVIDERS_ALPHA_BASE_URL: http://mock-alpha:8080
  PROVIDERS_BETA_BASE_URL: http://mock-beta:8080
  PROVIDERS_GAMMA_BASE_URL: http://mock-gamma:8080
depends_on:
  mock-alpha: { condition: service_healthy }
  mock-beta:  { condition: service_healthy }
  mock-gamma: { condition: service_healthy }
```

The URLs use the container port (8080) and the service name, not the host ports.

## Data Models

The domain records above are the data model. The Backend holds no state for providers. Wire formats are those documented in spec 001 and are summarised here:

| Provider | Content | Times | Price | Flight number | Carrier code |
|---|---|---|---|---|---|
| Alpha | JSON array, `legs[]` | ISO-8601 instant | JSON number | `flightNo` | `carrier` |
| Beta | XML, `Result/Journey/Slice/Flight` | `yyyyMMdd'T'HHmm'Z'` | `Total/@minor` (integer minor units) | `Airline/@code` + `Number` | `Airline/@code` |
| Gamma | CSV header + one record per itinerary | epoch seconds | two-decimal string | first part of segment | first two characters of the flight number |

## Error Handling

| Situation | Behaviour |
|---|---|
| Payload not syntactically valid (bad JSON, ill-formed XML, unterminated CSV quote) | `ProviderParsingException` with the provider id and, when known, the position. |
| Required element, field or attribute missing | `ProviderParsingException` naming the missing item and its path. |
| Value cannot be converted (bad instant, non-numeric price, bad percent escape, bad `seq`) | `ProviderParsingException` naming the field and the offending value. |
| Domain rejects a value (blank field, no segments, flight number without carrier prefix) | Wrapped in `ProviderParsingException` with the offer reference. |
| One bad offer among many | Whole payload fails. No partial list. |
| Payload contains a DTD or external entity (Beta) | Parser does not resolve it. The result is a `ProviderParsingException`. |
| Non-2xx HTTP status | `ProviderCommunicationException` with the provider id and the status. |
| Connection refused, DNS failure, I/O error | `ProviderCommunicationException` with the provider id and the cause. |
| Missing or invalid base URL | Startup fails and the message names the setting. |
| 2xx with an empty payload for the format (`[]`, no `Result`, header only) | Empty list. |

A completely empty body (zero bytes) is not a valid payload in any format and is a `ProviderParsingException`.

## Testing Strategy

The parsers are pure functions from `String` to a list of offers, so they carry most of the tests. The HTTP adapter is tested against a stub server and the wiring against a Spring context. Property-based tests are used where the behaviour is a round trip or a generated error condition, and example tests cover everything else.

**Property-based tests.** The Backend uses JUnit 6, so, as in spec 001, properties are written as `@ParameterizedTest` methods over at least 100 seeded cases each, with a small generator in test code (`OfferGenerator`) and no automatic shrinking. Each failing case prints its seed. Each test is tagged `Feature: 002_provider_adapters, Property N: <title>` in its display name. The generator produces offers with one to three segments, random carriers, airports, UTC instants truncated to the minute, prices with cents, and carrier names that include hostile characters (`<`, `>`, `&`, quotes, `,`, `|`, `:`, `%`, line breaks and non-ASCII letters).

Test-only writers (`AlphaJsonTestWriter`, `BetaXmlTestWriter`, `GammaCsvTestWriter`) serialise generated offers to each wire format. They follow the format described in spec 001 and are independent of the production parsers. They are a copy of the mock's format knowledge, so a small optional check against the real mocks (Requirement 11.5) guards against drift between the writers and the mock service.

**Example and integration tests.**

- Parser unit tests per format on stored Fixture Payloads in `src/test/resources/providers/`: a valid single flight, a connection, an empty payload, and one malformed fixture per rule in Requirement 7.
- A Beta test with a DOCTYPE and external entity payload (Requirement 4.9).
- `HttpFlightProvider` integration tests, with the real generated `@HttpExchange` proxy, against a JDK `com.sun.net.httpserver.HttpServer` stub: the request path and query (including the ISO date), success, empty body, 404, 500, a closed port, and a request counter that proves no retry (Requirements 3.1, 4.1, 5.1, 8.1 to 8.4).
- Domain unit tests for the constructor rules (Requirements 1.4, 1.5).
- A `@SpringBootTest` for wiring: three `FlightProvider` beans with the expected ids, properties override, and failing startup for missing, relative and non-HTTP URLs (Requirements 9.1 to 9.3).
- `ArchitectureTest` is extended: the existing two rules lose `allowEmptyShould`, and a rule forbids `tools.jackson`, `com.fasterxml`, `javax.xml`, `jakarta.xml` and `org.springframework.web..` in `com.ota.domain..`, and a rule requires those parser and HTTP types to be confined to `com.ota.infrastructure..` (Requirements 10.1 to 10.3).
- Optional live check, enabled by an environment variable, that calls each real mock through its adapter and checks that the offers parse and that the three providers agree on shared flights (Requirement 11.5).
- Compose smoke check by hand: `docker compose up --build`, all services healthy, and the Backend container sees the mocks through the configured URLs (Requirements 9.4, 9.5).

## Correctness Properties

*A property is a characteristic that should hold across all valid executions. Each one below is a universal statement checked by a property test.*

### Property 1: Alpha parsing round trip

*For any* list of Provider Offers (including the empty list, connecting itineraries and carrier names with hostile characters), writing it in the Alpha JSON format and parsing the result with the Alpha parser yields a list equal to the input, in the same order, with every offer's Provider Id equal to `ALPHA`.

**Validates: Requirements 3.2, 3.3, 3.4, 3.5, 3.6, 6.2**

### Property 2: Beta parsing round trip

*For any* list of Provider Offers (including the empty list, connecting itineraries and carrier names containing `<`, `>`, `&`, quotes and non-ASCII characters), writing it in the Beta XML format and parsing the result with the Beta parser yields a list equal to the input, in the same order, with every offer's Provider Id equal to `BETA`.

**Validates: Requirements 4.2, 4.3, 4.4, 4.5, 4.7, 6.2**

### Property 3: Beta segment order follows seq, not document order

*For any* Provider Offer with several segments and *for any* permutation of its `Slice` elements in the XML document, the Beta parser returns the segments in the order of their `seq` attribute, equal to the original travel order.

**Validates: Requirements 4.6**

### Property 4: Gamma parsing round trip

*For any* list of Provider Offers (including the empty list, connecting itineraries and carrier names containing `,`, `"`, line breaks, `|`, `:` and `%`), writing it in the Gamma CSV-like format and parsing the result with the Gamma parser yields a list equal to the input, in the same order, with every offer's Provider Id equal to `GAMMA`, and every carrier code equal to the first two characters of its flight number.

**Validates: Requirements 5.2, 5.3, 5.4, 5.5, 5.6, 5.7, 5.9, 6.2**

### Property 5: The three formats agree on the same flights

*For any* list of Provider Offers, serialising it in the Alpha, Beta and Gamma formats and parsing each with its own parser produces three lists whose Flight Segments and prices are equal pairwise, differing only in Provider Id.

**Validates: Requirements 6.1**

### Property 6: Codes are normalised to upper case

*For any* list of Provider Offers and *for any* letter-case rewriting of the carrier codes and airport codes in the serialised payload of each format, the parsed Flight Segments carry upper-case carrier, origin and destination codes equal to those of the original offers.

**Validates: Requirements 6.3**

### Property 7: A missing required item fails the whole payload

*For any* non-empty list of Provider Offers, in each format, and *for any* single required element, field or attribute removed from any one offer in the serialised payload, the parser raises a `ProviderParsingException` that carries the Provider Id, names the missing item, and no offers are returned.

**Validates: Requirements 7.2, 7.4, 7.5, 7.6**

### Property 8: An unconvertible value fails the whole payload

*For any* non-empty list of Provider Offers, in each format, and *for any* single typed value (instant, price, epoch seconds, minor units, `seq`) in any one offer replaced by a value that cannot be converted, the parser raises a `ProviderParsingException` that carries the Provider Id and names the field and the offending value, and no offers are returned.

**Validates: Requirements 7.3, 7.4, 7.5, 7.6**
