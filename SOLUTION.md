# Solution Report

This is the implementation report for the OTA Flight Aggregation & Cache Optimisation System. It describes what is built, not what is proposed. For the intended direction see [PROPOSED_SOLUTION.md](PROPOSED_SOLUTION.md). For the delivery plan see [ROADMAP.md](ROADMAP.md).

Each spec extends the section it owns. A section marked `Pending: spec NNN` has not been implemented yet and names the spec that fills it. The report is completed and reviewed in spec 022.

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

Dependency rule: dependencies point toward the domain.

```mermaid
flowchart TD
  App["com.ota (composition root)"] --> Infra["com.ota.infrastructure"]
  Infra --> Domain["com.ota.domain"]
```

- `domain` must not depend on `com.ota.infrastructure..` or on `org.springframework..`.
- `infrastructure` may depend on `domain`.
- Ports are interfaces in `domain`, expressed in domain terms. Implementations live in `infrastructure` and are wired in the composition root.
- The framework choice (Spring Boot) is recorded in [ADR 0001](docs/adr/0001-backend-framework.md). It is confined to `infrastructure` and the composition root.

Enforcement: `ArchitectureTest` (ArchUnit, test scope) checks both domain rules and that the `com.ota.domain` package exists. The domain has no classes yet, so the dependency rules start guarding once spec 002 adds code. Ports and adapters are described in spec 002.

## 3. Domain and data model

The common provider offer model (`ProviderOffer`, `FlightSegment`, `Money`, `FlightSearch`) is delivered by spec 002 and described in [section 4.2](#42-ports-and-adapters). It is extended by spec 006 (itinerary identity and deduplication), spec 007 (pricing rules) and spec 008 (validation rules).

## 4. Provider integration and aggregation flow

### 4.1 Mock providers

Delivered by spec 001. The `mock/` Maven module (Java 25, Spring Boot 4.2.0, no dependency on `backend/`) is built into one image and started three times in `docker-compose.yml`: Alpha, Beta and Gamma. Each container serves the same deterministic Flight Catalogue and differs only in provider identity and wire format. The runtime choice is recorded in [ADR 0002](docs/adr/0002-mock-provider-runtime.md). Spec 009 adds latency and failure configuration and spec 019 adds large dataset profiles.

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

The catalogue is dated, not a daily schedule repeated every day. It covers a Catalogue Window of `MOCK_DAYS` consecutive days starting at `MOCK_START_DATE` (default 2026-01-01 for 7 days, so 2026-01-01 to 2026-01-07). Each day has its own 200 to 999 flights, generated from the seed and the date with `java.util.SplittableRandom`, so the same seed, start date and number of days give the same catalogue and a given day does not depend on the rest of the window. Set the same window in all three mocks so they share one catalogue. The window is at most 31 days. Volumes of 100k to 1M flights per day arrive in spec 019. The catalogue has 5 to 10 airports. Every day includes direct and connecting itineraries, itineraries offered by one, two or all three providers, and deliberately invalid itineraries (second segment departs before the first arrives, layover under 30 minutes, airport mismatch) for the validation work in spec 008. Itineraries shared by several providers have identical segment data and differ only by price (factor 0.90 to 1.15 of a base price), so specs 006 and 007 can group and compare them. The offer id is `<PROVIDER>-<itineraryId>` and is stable.

#### Output formats

Each format uses its own field names, date-time notation and price notation. The examples below come from a live `docker compose` run of `curl -i 'http://localhost:808{1,2,3}/itineraries?origin=ZRH&destination=DUB&date=2026-01-01'` (ports 8081, 8082 and 8083) and are trimmed. Itinerary `I0036` is offered by both Alpha and Beta at different prices (86.94 in Alpha, 88.11 in Beta), because each provider applies its own price factor to one shared itinerary.

**Alpha, JSON** (`application/json`): a list of itineraries, ISO-8601 instants, price as a JSON number. Trimmed to the first itinerary.

```json
[{"id":"ALPHA-D20260101-I0036","price":{"amount":86.94,"currency":"EUR"},
  "legs":[{"carrier":"VY","carrierName":"Vueling","flightNo":"VY1035",
           "from":"ZRH","to":"DUB","departs":"2026-01-01T05:05:00Z","arrives":"2026-01-01T10:20:00Z"}]},
 ...]
```

Empty payload: `[]`.

**Beta, XML** (`application/xml`): deeply nested, with a compact date-time `yyyyMMdd'T'HHmm'Z'` and the price in integer minor units. A segment sits at `FlightSearchResponse/Results/Result/Journey/Slice/Flight`. `Number` holds only the digits, so a reader joins `Airline/@code` and `Number` to get `VY1035`.

```xml
<!-- trimmed: first Result only, and the Flight element shown in the same shape the writer emits -->
<FlightSearchResponse>
  <Results>
    <Result ref="BETA-D20260101-I0036">
      <Fare><Total currency="EUR" minor="8811"/></Fare>
      <Journey>
        <Slice seq="1">
          <Flight>
            <Airline code="VY">Vueling</Airline>
            <Number>1035</Number>
            <Route><Origin>ZRH</Origin><Destination>DUB</Destination></Route>
            <Times><Departure>20260101T0505Z</Departure><Arrival>20260101T1020Z</Arrival></Times>
          </Flight>
        </Slice>
      </Journey>
    </Result>
    ...
  </Results>
</FlightSearchResponse>
```

Empty payload: `<FlightSearchResponse><Results/></FlightSearchResponse>`. Text and attributes are escaped by the JDK StAX writer.

**Gamma, CSV** (`text/csv`): one line per itinerary after a header, epoch seconds, price as a two-decimal string. Segments in the `segments` field are separated by `|` and their parts by `:`. Reserved characters inside a part (`%`, `|`, `:`, `,`, CR, LF) are percent-encoded, and RFC 4180 quoting applies to any field with a comma, quote or line break. Lines end with `\n`.

This response is complete, not trimmed. It has one connecting itinerary (ZRH to FCO to DUB):

```
ref,total,ccy,segments
GAMMA-D20260101-I0214,472.72,EUR,VY1011:Vueling:ZRH:FCO:1767272400:1767279000|KL1094:KLM:FCO:DUB:1767293100:1767311400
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
| `SERVER_PORT` | no | `8080` | Port inside the container. |

`docker-compose.yml` sets `MOCK_SEED=42`, `MOCK_START_DATE=2026-01-01` and `MOCK_DAYS=7` identically in the three mock services.

If a setting is missing or invalid, startup fails with a message naming the variable, and the container exits. Examples:

- `MOCK_FORMAT must be one of JSON, XML, CSV but was 'X'`
- `MOCK_START_DATE must be an ISO-8601 date but was 'tomorrow'`
- `MOCK_DAYS must be an integer between 1 and 31 but was '32'`

#### Not yet available

Latency and failure variables (delays, error rates, timeouts) are not defined in this spec. They arrive in spec 009.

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
    API["ProviderHttpApi (@HttpExchange)"]
    PP[ProviderPayloadParser]
    AJ[AlphaJsonParser]
    BX[BetaXmlParser]
    GC[GammaCsvParser]
  end
  H -. implements .-> FP
  H --> API
  H --> PP
  AJ -. implements .-> PP
  BX -. implements .-> PP
  GC -. implements .-> PP
  API -->|"GET /itineraries"| M[(mock-alpha / beta / gamma)]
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

The model is minimal on purpose. Itinerary identity, deduplication, pricing and validation rules arrive in specs 006 to 008. The domain imports no JSON, XML or HTTP types, which `ArchitectureTest` now enforces: `com.ota.domain` must not depend on `tools.jackson`, `com.fasterxml`, `javax.xml`, `jakarta.xml` or `org.springframework.web`, and those types may only be used from `com.ota.infrastructure`.

#### Adapter and parser structure (`com.ota.infrastructure.provider`)

The three providers differ only in payload format, so there is one adapter class and three parsers instead of three copies of the transport code.

- `HttpFlightProvider` implements `FlightProvider`. It calls `ProviderHttpApi`, passes the body to a `ProviderPayloadParser` and translates HTTP failures (see the error contract). The "Alpha, Beta and Gamma adapters" are this class built with the matching parser. An empty body is passed to the parser as an empty string and is rejected there.
- `ProviderHttpApi` is a declarative `@HttpExchange` interface with one method, `@GetExchange("/itineraries")`, taking `origin`, `destination` and `date` (ISO-8601 text, for example `2026-01-03`) and returning the raw body as a `String`. There is no hand-written HTTP code: Spring's `HttpServiceProxyFactory`, backed by a `RestClient`, generates one proxy per provider with its own base URL. It is part of `spring-web`, so it adds no dependency.
- `ProviderPayloadParser` turns a payload `String` into `List<ProviderOffer>`, or throws. Each parser is a pure function that can be tested on a fixture string.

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
- `ProvidersProperties` binds the three values. `ProvidersConfiguration` validates each one (absolute, scheme `http` or `https`, host present), then builds one `RestClient`, one `ProviderHttpApi` proxy and one `HttpFlightProvider` per provider, and exposes three `FlightProvider` beans.
- A missing or invalid URL stops startup with a message that names the setting, for example `providers.alpha-base-url must be an absolute http(s) URL but was 'localhost:8081'`.
- In `docker-compose.yml` the `backend` service now depends on the three mocks with `condition: service_healthy`.

#### Deferred

The adapters are deliberately plain. These are not implemented here:

- Per-provider timeout policy. The `RestClient` is built on a `JdkClientHttpRequestFactory` whose connect and read timeouts both equal `search.provider-timeout` (see `ProvidersConfiguration`), so a hanging provider ends its own call instead of blocking the thread indefinitely. There is one value for everything: no separate connect and read settings, and no per-provider values. Spec 010 decides whether to tune them and adds partial results.
- Retries and circuit breaking. There is no retry: one failed call is one `ProviderCommunicationException`. Spec 010 decides the policy.
- Streaming. The whole body is read into a `String` and parsed in memory. This is fine at the current catalogue size and will not hold for the large profiles of spec 019, which needs incremental parsing.

### 4.3 Real-time aggregation flow

Delivered by spec 003. `SearchFlights` (in `com.ota.domain`) queries all configured providers at the same time and returns the offers of those that answered, plus one outcome per provider. Nothing calls it yet: spec 004 exposes it through the Search API. The concurrency model is recorded in [ADR 0004](docs/adr/0004-concurrency-model.md).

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

#### Behaviour

- One call per provider is submitted to an injected `ExecutorService`, then the caller collects the results in configured provider order. Because all calls run at once, the total time is bounded by the slowest answering provider or the deadline, not by the sum of the calls.
- There is one shared deadline for the whole search, `start + providerTimeout`, not one timeout per provider. Each wait uses the time left until that deadline (never below zero), so a provider that is already finished is still collected after the deadline has passed.
- Each provider ends in exactly one `ProviderOutcome` (`provider`, `status`, `elapsed`):

| Status | When | Offers |
|---|---|---|
| `SUCCESS` | The provider returned a list, including an empty one. | Included. |
| `FAILED` | The provider threw a `RuntimeException` (for example `ProviderCommunicationException` or `ProviderParsingException`), or the call failed with another exception. | Left out. |
| `TIMED_OUT` | The provider had not answered when the shared deadline passed. Its `elapsed` is the configured timeout. | Left out. |

- Graceful degradation: a failed or slow provider never fails the search. Its offers are left out, the cause is logged at `WARNING` with the provider id and elapsed time, and the outcome tells the caller what happened. If every provider fails, the result has no offers and three non-`SUCCESS` outcomes. Spec 010 builds the partial-result response and retry policy on top of this.
- The offers keep the configured provider order (`ALPHA`, `BETA`, `GAMMA`, sorted by id in the composition point), and the offers of one provider keep the order it returned. The result is the same for the same answers however the calls interleave.
- Interruption: if the calling thread is interrupted while it waits, all pending calls are cancelled, the interrupt flag is restored and `SearchInterruptedException` is thrown. This is the only way `search` fails.
- Cancelling a call after the deadline interrupts its thread, so the thread is released when the provider code reacts to the interrupt. The HTTP adapters also have connect and read timeouts equal to `search.provider-timeout` (see section 4.2), so a call blocked in non-interruptible I/O keeps its virtual thread for about one timeout at most. This does not delay the response, because the search stops waiting at the deadline.

#### Executor

- `SearchConfiguration` (`com.ota.infrastructure.search`) creates the executor with `Executors.newThreadPerTaskExecutor` over a virtual-thread factory, named `provider-call-0`, `provider-call-1` and so on. Provider calls are blocking I/O, so a virtual thread per call needs no pool sizing or queue.
- The executor is injected into `SearchFlights`, which does not close it. The Spring context closes it on shutdown (`destroyMethod = "close"`).
- `SearchFlights` is framework-free and depends only on the `FlightProvider` port, so `ArchitectureTest` keeps passing. The wiring (providers sorted by id, executor, timeout) happens in `SearchConfiguration`.

#### Configuration

| Property | Environment variable | Default | Meaning |
|---|---|---|---|
| `search.provider-timeout` | `SEARCH_PROVIDER_TIMEOUT` | `PT6S` | Shared deadline for one search, an ISO-8601 duration. |

A missing, zero or negative value stops startup with a message that names the setting, for example `search.provider-timeout must be a positive duration but was 'PT0S'`. `SearchFlights` itself also rejects a null, empty or duplicated provider list, a null executor and a non-positive timeout.

#### Not yet available

- Retries, a circuit breaker, separate or per-provider timeout settings and the partial-result API response: spec 010. (HTTP connect and read timeouts already exist, set from `search.provider-timeout`.)
- Merging offers into itineraries, deduplication, pricing and validation: specs 006 to 008.

### 4.4 Search API

Pending: spec 004 (endpoints and examples), extended by spec 013 (filters).

### 4.5 Frontend

Pending: spec 005 (minimal search page), updated by spec 015.

## 5. Resilience and failure handling

Pending: spec 010 (timeouts, partial results, retries and circuit breaker decision).

## 6. Persistence

Pending: spec 011 (technology decision) and spec 012 (schema, ER diagram and provenance). Query and write tuning is added by spec 020.

## 7. Caching

Pending: spec 016 (technology decision and port), spec 017 (strategy, key design, TTL and invalidation) and spec 018 (stampede and stale policy).

## 8. Pagination

Pending: spec 014 (sorting and keyset pagination).

## 9. Performance and scalability

Pending: spec 019 (large volume handling), spec 020 (indexing, query plans and tuning results) and spec 021 (performance validation).

## 10. Limitations and trade-offs

Pending: spec 018 (multi-instance behaviour) and spec 021 (measured limits), consolidated in spec 022.

## 11. AI tools and workflows

Pending: spec 022 (summary). The running log is [docs/AI_WORKFLOW.md](docs/AI_WORKFLOW.md), and each spec adds an entry as part of its definition of done.
