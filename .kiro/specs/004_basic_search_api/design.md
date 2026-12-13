# Design Document

## Overview

Spec 004 exposes the `SearchFlights` use case from spec 003 as `GET /api/itineraries?origin=&destination=&date=`. The endpoint is a thin delivery adapter in `com.ota.infrastructure.web`. It does three things: validate the query parameters, call the use case, and map the `AggregatedResult` to JSON DTOs. The domain is not touched.

Key decisions:

- **Resource-style path.** `/api/itineraries` is a collection resource filtered by query parameters, not a verb path. Spec 013 and 014 add filters and paging as further query parameters on the same resource.
- **Hand-written request validation, all errors at once.** Parameters are read as raw strings and checked by a small parser that collects every problem before answering. Bean Validation is not used: it would add a dependency, and type-conversion failures (such as a bad date) would arrive through a different path with different messages. The domain `FlightSearch` still validates its own invariants, so the parser is a first, friendlier line of defence and never the only one.
- **DTOs are separate records.** Response records live next to the controller and are built by a static mapper. Domain records are never serialised, so a domain refactor cannot change the contract silently.
- **Nested price object.** `price: {amount, currency}` leaves room for spec 007 to add base and final prices without renaming fields.
- **Euros only.** The project assumes every price is in euros (the Euro_Assumption). The API still returns `currency` next to `amount`, taken unchanged from the domain `Money`. It is kept because it makes the contract self-describing and leaves room for a later change without a breaking rename. The API does not convert, default or validate currencies, and the mocks only emit `EUR`.
- **Provider statuses in the body.** The response carries one status per provider, so an all-failed search is distinguishable from a route with no flights. The 503-on-total-failure policy stays in spec 010.
- **Errors use RFC 9457 problem details.** Spring's `ProblemDetail` carries the standard fields plus an `errors` extension with one entry per invalid parameter. Alternatives are recorded in ADR 0005.
- **Scoped exception advice.** A `@RestControllerAdvice` limited to the itineraries controller maps validation errors to 400, interruption to 503 and anything unexpected to a generic 500. It does not change the behaviour of other endpoints or of Spring's own 405 handling.

## Architecture

```mermaid
flowchart LR
  Client -->|GET /api/itineraries| Ctl[ItinerariesController]
  Ctl --> Parser[SearchRequestParser]
  Parser -->|FlightSearch| Ctl
  Ctl --> UC[SearchFlights domain use case]
  UC --> P[FlightProvider ports]
  Ctl --> Map[SearchResponse.from]
  Map --> Client
  Ctl -.invalid.-> Adv[ItinerariesExceptionHandler]
  Adv --> Client
```

Dependencies point inward: `infrastructure.web` depends on `domain`, never the reverse. The existing ArchUnit rules already forbid the domain from depending on infrastructure, Spring or Jackson; they are re-run unchanged.

```mermaid
sequenceDiagram
  participant C as Client
  participant K as ItinerariesController
  participant R as SearchRequestParser
  participant S as SearchFlights
  C->>K: GET /api/itineraries?origin=mad&destination=bcn&date=2026-06-01
  K->>R: parse(origin, destination, date)
  alt invalid
    R-->>K: InvalidSearchRequestException(errors)
    K-->>C: 400 problem+json (errors per parameter)
  else valid
    R-->>K: FlightSearch(MAD, BCN, 2026-06-01)
    K->>S: search(FlightSearch)
    S-->>K: AggregatedResult(offers, outcomes)
    K-->>C: 200 SearchResponse(offers, providers)
  end
```

## Components and Interfaces

All new types are in `com.ota.infrastructure.web`.

### ItinerariesController

```java
@RestController
class ItinerariesController {
    ItinerariesController(SearchFlights searchFlights);

    @GetMapping("/api/itineraries")
    SearchResponse search(
        @RequestParam(required = false) String origin,
        @RequestParam(required = false) String destination,
        @RequestParam(required = false) String date);
}
```

The parameters are optional at the Spring level so that missing values are reported by the parser with the same error shape as other problems. The method returns the DTO, never a domain type. Spring MVC answers `HEAD` from the `GET` mapping and rejects other methods with 405 (Requirements 1.1, 1.5).

### SearchRequestParser

```java
final class SearchRequestParser {
    static FlightSearch parse(String origin, String destination, String date);
}
```

Rules, applied independently so every invalid parameter is reported (Requirement 5.6):

| Parameter | Rule | Error code |
|---|---|---|
| `origin`, `destination` | present, not blank | `MISSING_PARAMETER` |
| `origin`, `destination` | matches `[A-Za-z]{3}` | `INVALID_AIRPORT_CODE` |
| `date` | present, not blank | `MISSING_PARAMETER` |
| `date` | matches `\d{4}-\d{2}-\d{2}` and `LocalDate.parse` accepts it (strict ISO, rejects `2026-02-30`) | `INVALID_DATE` |
| `destination` | equals `origin` ignoring case, checked only when both are individually valid | `SAME_AS_ORIGIN` |

On success it builds a `FlightSearch`, which upper-cases the codes (Requirement 1.4). On any error it throws `InvalidSearchRequestException` carrying a list of `ParameterError(parameter, code, message)`. The service is never reached on that path (Requirement 5.7). Unknown query parameters are not read, so they are ignored (Requirement 5.10).

### Response DTOs

```java
record SearchResponse(List<OfferDto> offers, List<ProviderStatusDto> providers) {
    static SearchResponse from(AggregatedResult result);
}
record OfferDto(String provider, String offerId, PriceDto price, List<SegmentDto> segments) {}
record PriceDto(BigDecimal amount, String currency) {}
record SegmentDto(String carrierCode, String carrierName, String flightNumber,
                  String origin, String destination, Instant departure, Instant arrival) {}
record ProviderStatusDto(String provider, String status, long elapsedMs) {}
```

`provider` and `status` are the enum names (`ALPHA`, `SUCCESS`, ...). `elapsedMs` is `Duration.toMillis()`. Order is the domain order for offers, segments and providers (Requirements 2.7, 2.8).

Serialisation relies on Spring Boot's default Jackson configuration: `Instant` is written as an ISO-8601 UTC string and `BigDecimal` as a JSON number that keeps its scale. Neither is assumed; both are asserted by tests (Requirements 2.5, 2.6).


### Error handling component

```java
@RestControllerAdvice(assignableTypes = ItinerariesController.class)
class ItinerariesExceptionHandler {
    ProblemDetail invalidRequest(InvalidSearchRequestException e);   // 400
    ProblemDetail interrupted(SearchInterruptedException e);         // 503
    ProblemDetail unexpected(RuntimeException e, HttpServletRequest r); // 500, logs
}
```

### Composition

`ItinerariesController` receives the `SearchFlights` bean that `SearchConfiguration` already provides. No new configuration is needed (Requirement 7.4).

## Data Models

Success body:

```json
{
  "offers": [
    {
      "provider": "ALPHA",
      "offerId": "A-1001",
      "price": { "amount": 120.50, "currency": "EUR" },
      "segments": [
        {
          "carrierCode": "IB", "carrierName": "Iberia", "flightNumber": "IB3210",
          "origin": "MAD", "destination": "BCN",
          "departure": "2026-06-01T08:00:00Z", "arrival": "2026-06-01T09:15:00Z"
        }
      ]
    }
  ],
  "providers": [
    { "provider": "ALPHA", "status": "SUCCESS", "elapsedMs": 143 },
    { "provider": "BETA", "status": "FAILED", "elapsedMs": 87 },
    { "provider": "GAMMA", "status": "TIMED_OUT", "elapsedMs": 6000 }
  ]
}
```

Error body (`application/problem+json`, 400):

```json
{
  "title": "Invalid search request",
  "status": 400,
  "detail": "One or more request parameters are invalid.",
  "code": "INVALID_REQUEST",
  "errors": [
    { "parameter": "date", "code": "INVALID_DATE", "message": "date must be a real calendar date in yyyy-MM-dd format" }
  ]
}
```

Under the Euro_Assumption `price.currency` is always `EUR` in practice. The mapper copies whatever the domain holds and adds no currency logic (Requirement 2.11).

The 500 and 503 bodies use the same shape with a fixed generic `detail` and no `errors` entry. They never include exception messages or class names (Requirements 2.10, 5.9, 6.1, 6.3).

## Error Handling

| Situation | Status | Body | Logging |
|---|---|---|---|
| One or more invalid parameters | 400 | `INVALID_REQUEST` with an `errors` entry per invalid parameter | none |
| `SearchInterruptedException` | 503 | generic message | warning |
| Any other `RuntimeException` from the use case | 500 | generic message | error with query string (control characters stripped) and cause |
| Provider failure or timeout | 200 | partial offers, provider status `FAILED` or `TIMED_OUT` | already logged by the use case |
| Method other than GET/HEAD | 405 | Spring default | none |

Only `RuntimeException` is handled by the advice, and only for this controller. Framework exceptions raised before a handler is chosen, such as 405, keep Spring's behaviour. The query string is sanitised before logging to avoid log injection.

## Assumptions and Trade-offs Register

`SOLUTION.md` gets one new top-level section, "Assumptions and trade-offs", placed after the architecture sections so later specs keep adding rows to it. It is a table with the columns: ID, assumption or trade-off, reason, consequence, introduced by (spec). Spec 004 populates it in two steps:

1. **Review specs 000 to 003.** Read each spec's requirements, design, ADRs and `SOLUTION.md` section, and list what was assumed or traded away. Known candidates from those artifacts: mocks are deterministic and share one catalogue window; the common model is deliberately minimal; adapters read whole bodies into memory (no streaming until spec 015); a single bad offer fails the whole provider payload; no retries; one shared provider deadline; virtual threads chosen over a bounded pool. These are starting points, to be confirmed against the documents and not copied blindly.
2. **Add spec 004 entries.** The Euro_Assumption (no conversion, mocks emit `EUR`); provider statuses in the response before spec 010; equal origin and destination rejected with 400; no pagination or filters (specs 013 and 014); hand-written validation instead of Bean Validation; the response is not versioned by path.

`ROADMAP.md` delivery conventions get one line telling every later spec to add its own entries. This is a documentation check done by review, so it has no automated test.

## Testing Strategy

Property-based testing fits the request validation, the mapping and the rendering rules. It does not fit routing, status codes for single cases, wiring, logging or documentation, which use example, integration and smoke tests. The project's existing convention is a seeded `java.util.Random` driving a JUnit `@ParameterizedTest` with at least 100 cases (see `SearchFlightsInvocationPropertyTest`). This spec follows it and adds no property-testing dependency. Each property test is titled `Feature: 004_basic_search_api, Property N: ...` and prints its seed on failure.

- **Property tests** (150 seeded cases each): Properties 1 to 5 below.
- **Controller example tests** (Spring MVC test with a stubbed `SearchFlights`, no HTTP provider calls): a full success body with field names, a partial failure, an empty result, `origin=mad` lower case, unknown parameters ignored, POST/PUT/DELETE give 405, HEAD works, the 500 path logs query and cause, the interrupted path gives 503.
- **Parser unit tests**: boundary and impossible dates (`2026-02-30`, `2026-13-01`, `+12345-01-01`, `2026-6-1`), blank values, repeated parameters, equal origin and destination in different case.
- **Architecture tests**: the existing ArchUnit rules stay green, plus a rule that public controller methods in `infrastructure.web` do not return domain types.
- **Wiring test**: the Spring context starts and contains the controller wired with the `SearchFlights` bean.
- **End-to-end test**: calls the running compose stack for a known route and asserts offers from `ALPHA`, `BETA` and `GAMMA` and `SUCCESS` for all three. It uses the same skip mechanism as `LiveSearchFlightsTest` (assumption on reachable mocks and backend), so it is skipped in the default run.
- **Regression**: the full existing suite is run (`mvn test`).
- **Documentation review** (manual): the API section, the Assumptions and trade-offs section, the ADR index and the AI workflow entry are checked against Requirements 9 and 10, and all markdown links resolve.

## Correctness Properties

A property is a statement that must hold for every valid input. Each property below is implemented by one property test.


### Property 1: Valid requests are forwarded once and normalised

*For any* syntactically valid origin, destination (any mix of letter case, different after normalisation) and real calendar date, a request to the endpoint SHALL invoke `SearchFlights` exactly once with a `FlightSearch` whose codes are the upper-case forms and whose date equals the requested date, and SHALL answer 200.

**Validates: Requirements 1.2, 1.3, 1.4**

### Property 2: The response mirrors the aggregated result

*For any* `AggregatedResult`, the `SearchResponse` SHALL contain one offer per `ProviderOffer` in the same order, each with the same provider, offer id, price amount and currency and the same ordered segments with equal field values, and SHALL contain one provider status per `ProviderOutcome` in the same order with the same provider, status and `elapsedMs` equal to the outcome's duration in milliseconds.

**Validates: Requirements 2.2, 2.3, 2.4, 2.7, 2.8, 2.9**

### Property 3: Times and prices survive JSON rendering

*For any* `Instant` and any `Money`, serialising the response SHALL render the instant as an ISO-8601 string ending in `Z` that parses back to the same instant, and SHALL render the amount as a JSON number whose text equals `amount.toPlainString()` (two decimals) and parses back to an equal `BigDecimal`.

**Validates: Requirements 2.5, 2.6**

### Property 4: Invalid requests are rejected completely and never reach the use case

*For any* combination of origin, destination and date values in which at least one is invalid (missing, blank, malformed, not a real calendar date, or origin equal to destination ignoring case), the endpoint SHALL answer 400, SHALL list exactly the set of invalid parameters in `errors`, each with a non-empty code and message, and SHALL NOT invoke `SearchFlights`.

**Validates: Requirements 5.1, 5.2, 5.3, 5.5, 5.6, 5.7, 5.8**

### Property 5: Error responses never leak internals

*For any* exception thrown by `SearchFlights` (with a generated message and cause) and for any invalid request, the response body SHALL NOT contain the exception message, the exception class name or a stack trace marker, and the status SHALL be 500 for unexpected exceptions, 503 for `SearchInterruptedException` and 400 for invalid requests.

**Validates: Requirements 2.10, 5.9, 6.1, 6.3**
