# Requirements Document

## Introduction

This spec (roadmap item `002_provider_adapters`) lets the Backend fetch and parse the response of each Mock Provider (Alpha, Beta, Gamma) into one common internal representation, the Provider Offer. It delivers the domain model, a Provider Port expressed in domain terms, three Provider Adapters (HTTP client plus parser for JSON, nested XML and CSV-like data), and configuration of the Provider Base URLs at the Composition Root.

The Mock Providers return itineraries, each with one or more flight segments and one total price, through `GET /itineraries?origin=&destination=&date=` (spec 001). Alpha answers in JSON with ISO-8601 instants, Beta in deeply nested XML with compact date-times and integer minor-unit prices, and Gamma in a CSV-like stream with epoch seconds and percent-encoded segment fields. All times are UTC.

Out of scope: concurrent orchestration (003), HTTP API for search (004), deduplication, itinerary identity keys, markup and validation (006 to 008), timeouts, retries and partial-failure handling (010), persistence and caching. The common model is the first domain decision and is kept minimal.

## Glossary

- **Backend**: The Java 25 and Spring Boot application in `backend/`.
- **Mock Provider**: One of the three containers (Alpha, Beta, Gamma) built from the mock service image in `mock/`.
- **Provider Id**: The identifier of a provider: `ALPHA`, `BETA` or `GAMMA`.
- **Provider Offer**: The common domain representation of one itinerary offered by one provider: Provider Id, offer id, ordered Flight Segments and total price.
- **Flight Segment**: One flight within a Provider Offer: carrier code, carrier name, flight number, origin, destination, departure instant and arrival instant.
- **Flight Number**: The carrier code followed by the digits, for example `IB3201`.
- **Money**: A price made of a decimal amount with scale 2 and an ISO-4217 currency code.
- **Flight Search**: The domain request made of an origin, a destination and a departure date.
- **Provider Port**: The domain interface through which the domain asks a provider for the Provider Offers matching a Flight Search.
- **Provider Adapter**: An infrastructure implementation of the Provider Port for one Mock Provider. There are three: Alpha Adapter, Beta Adapter and Gamma Adapter.
- **Provider Parser**: The component of a Provider Adapter that converts a raw provider payload into Provider Offers.
- **Provider Parsing Exception**: The error raised when a provider payload cannot be converted into valid Provider Offers.
- **Provider Communication Exception**: The error raised when a provider cannot be reached or answers with a non-successful HTTP status.
- **Provider Base URL**: The configured base URL of one Mock Provider, for example `http://mock-alpha:8080`.
- **Composition Root**: The place in the Backend where concrete adapters are created and wired to the ports they implement.
- **Fixture Payload**: A stored raw provider response used by tests.
- **Compose File**: The `docker-compose.yml` at the repository root.
- **Domain Package**: The `com.ota.domain` Java package tree.
- **Infrastructure Package**: The `com.ota.infrastructure` Java package tree.

## Requirements

### Requirement 1: Common provider offer model

**User Story:** As a developer building later aggregation rules, I want one minimal domain model for a provider's offer, so that every provider can be handled the same way.

#### Acceptance Criteria

1. THE Domain Package SHALL define a Provider Offer containing a Provider Id, an offer id, an ordered list of one or more Flight Segments and a price expressed as Money.
2. THE Domain Package SHALL define a Flight Segment containing a carrier code, a carrier name, a Flight Number, an origin airport code, a destination airport code, a departure instant and an arrival instant.
3. THE Domain Package SHALL represent Money amounts with `BigDecimal` and never with binary floating point.
4. IF a Provider Offer is created with no Flight Segments, THEN THE Domain Package SHALL reject the creation with an error that names the offer.
5. IF a Flight Segment is created with a blank required field or a missing instant, THEN THE Domain Package SHALL reject the creation with an error that names the field.
6. THE Domain Package SHALL contain no type from a framework, an HTTP client or a parser library.

### Requirement 2: Provider port

**User Story:** As a developer of the domain, I want a provider port expressed in domain terms, so that the domain does not depend on how a provider is reached or parsed.

#### Acceptance Criteria

1. THE Domain Package SHALL define a Provider Port as a Java interface.
2. THE Provider Port SHALL accept a Flight Search and return a list of Provider Offers.
3. THE Provider Port SHALL expose the Provider Id of the provider it represents.
4. THE Provider Port SHALL declare no type from the Infrastructure Package, a framework, an HTTP client or a parser library.
5. WHEN a Provider Port implementation finds no matching flights, THE Provider Port implementation SHALL return an empty list.

### Requirement 3: Alpha adapter (JSON)

**User Story:** As a developer, I want the Backend to call the Alpha provider and parse its JSON list, so that Alpha offers are available in the common model.

#### Acceptance Criteria

1. WHEN the Alpha Adapter receives a Flight Search, THE Alpha Adapter SHALL send `GET /itineraries` to the Alpha Provider Base URL with the origin, destination and date as query parameters, the date in ISO-8601 format.
2. WHEN Alpha answers with HTTP 200 and a valid JSON list, THE Alpha Adapter SHALL return one Provider Offer per list element, in payload order.
3. THE Alpha Adapter SHALL convert each ISO-8601 instant into a departure or arrival instant of a Flight Segment.
4. THE Alpha Adapter SHALL convert each JSON price number into Money with scale 2 without losing cents.
5. THE Alpha Adapter SHALL set the Provider Id of every returned Provider Offer to `ALPHA`.
6. WHEN Alpha answers with an empty JSON list, THE Alpha Adapter SHALL return an empty list.

### Requirement 4: Beta adapter (nested XML)

**User Story:** As a developer, I want the Backend to call the Beta provider and parse its nested XML, so that Beta offers are available in the common model.

#### Acceptance Criteria

1. WHEN the Beta Adapter receives a Flight Search, THE Beta Adapter SHALL send `GET /itineraries` to the Beta Provider Base URL with the origin, destination and date as query parameters, the date in ISO-8601 format.
2. WHEN Beta answers with HTTP 200 and a valid XML document, THE Beta Adapter SHALL return one Provider Offer per `Result` element, in document order.
3. THE Beta Adapter SHALL build each Flight Number by concatenating the `Airline` `code` attribute and the `Number` element text.
4. THE Beta Adapter SHALL convert each compact `yyyyMMdd'T'HHmm'Z'` date-time into a departure or arrival instant of a Flight Segment.
5. THE Beta Adapter SHALL convert each integer minor-unit price into Money with scale 2.
6. THE Beta Adapter SHALL return Flight Segments in the order given by the `seq` attribute of their `Slice` elements.
7. THE Beta Adapter SHALL set the Provider Id of every returned Provider Offer to `BETA`.
8. WHEN Beta answers with an XML document that has no `Result` elements, THE Beta Adapter SHALL return an empty list.
9. THE Beta Adapter SHALL refuse to resolve external entities and DTD declarations when parsing XML.

### Requirement 5: Gamma adapter (CSV-like)

**User Story:** As a developer, I want the Backend to call the Gamma provider and parse its comma-separated stream, so that Gamma offers are available in the common model.

#### Acceptance Criteria

1. WHEN the Gamma Adapter receives a Flight Search, THE Gamma Adapter SHALL send `GET /itineraries` to the Gamma Provider Base URL with the origin, destination and date as query parameters, the date in ISO-8601 format.
2. WHEN Gamma answers with HTTP 200 and a valid payload, THE Gamma Adapter SHALL return one Provider Offer per data line after the header line, in line order.
3. THE Gamma Adapter SHALL split each `segments` field on `|` into Flight Segments and each Flight Segment on `:` into its parts.
4. THE Gamma Adapter SHALL percent-decode each part of a Flight Segment after splitting.
5. THE Gamma Adapter SHALL apply RFC 4180 quoting rules when reading fields that contain a comma, a quotation mark or a line break.
6. THE Gamma Adapter SHALL convert epoch seconds into departure and arrival instants and a two-decimal price string into Money.
7. THE Gamma Adapter SHALL set the Provider Id of every returned Provider Offer to `GAMMA`.
8. WHEN Gamma answers with a header line only, THE Gamma Adapter SHALL return an empty list.
9. THE Gamma Adapter SHALL derive the carrier code of a Flight Segment from the first two characters of its Flight Number, because the Gamma payload has no separate carrier code field.

### Requirement 6: Consistent flight identity across providers

**User Story:** As a developer preparing deduplication, I want the same underlying flight to look identical after parsing, whichever provider supplied it, so that later specs can match offers.

#### Acceptance Criteria

1. WHEN Alpha, Beta and Gamma describe the same flight for the same Flight Search, THE Provider Adapters SHALL produce Flight Segments that are equal in carrier code, carrier name, Flight Number, origin, destination, departure instant and arrival instant.
2. WHEN a provider describes a connecting itinerary, THE Provider Adapter SHALL return its Flight Segments in travel order.
3. THE Provider Adapters SHALL normalise airport codes and carrier codes to upper case.
4. THE Provider Adapters SHALL express every instant in UTC.

### Requirement 7: Malformed payload handling

**User Story:** As an operator, I want a clear error when a provider payload is malformed, so that bad data is never silently dropped or guessed.

#### Acceptance Criteria

1. IF a provider payload is not syntactically valid for its format, THEN THE Provider Parser SHALL raise a Provider Parsing Exception.
2. IF a required element, field or attribute is missing from a provider payload, THEN THE Provider Parser SHALL raise a Provider Parsing Exception that names the missing item.
3. IF a value cannot be converted to its target type, THEN THE Provider Parser SHALL raise a Provider Parsing Exception that names the offending value and the field.
4. IF one offer in a payload is malformed, THEN THE Provider Parser SHALL raise a Provider Parsing Exception for the whole payload and SHALL NOT return the other offers.
5. THE Provider Parsing Exception SHALL carry the Provider Id and a location in the payload (the offer reference, line number or element path) when one is available.
6. THE Provider Parser SHALL NOT skip, default or repair any invalid element silently.

### Requirement 8: Provider communication failures

**User Story:** As an operator, I want transport problems to be reported distinctly from parsing problems, so that I can tell what went wrong with a provider.

#### Acceptance Criteria

1. IF a provider answers with an HTTP status outside the 2xx range, THEN THE Provider Adapter SHALL raise a Provider Communication Exception that carries the Provider Id and the HTTP status.
2. IF a provider cannot be reached, THEN THE Provider Adapter SHALL raise a Provider Communication Exception that carries the Provider Id and the cause.
3. THE Provider Adapter SHALL NOT retry a failed request.
4. THE Provider Adapter SHALL NOT swallow a failure by returning an empty list.

### Requirement 9: Configuration and wiring

**User Story:** As a developer deploying the stack, I want the Provider Base URLs to come from configuration and the adapters to be wired in one place, so that the same code runs locally and in containers.

#### Acceptance Criteria

1. THE Backend SHALL read one Provider Base URL per provider from configuration, overridable by environment variables.
2. THE Composition Root SHALL create the three Provider Adapters from the Provider Base URLs and expose them as Provider Port implementations.
3. IF a Provider Base URL is missing or is not a valid absolute HTTP or HTTPS URL, THEN THE Backend SHALL fail at startup with a message that names the setting.
4. WHERE the Backend runs under the Compose File, THE Compose File SHALL configure the Provider Base URLs to the three Mock Provider services.
5. WHERE the Backend runs under the Compose File, THE Compose File SHALL start the Backend after the three Mock Providers report healthy.

### Requirement 10: Architectural boundaries

**User Story:** As the author of the architecture, I want the provider boundary enforced automatically, so that domain code never depends on adapters or parser types.

#### Acceptance Criteria

1. THE Backend build SHALL fail IF a class in the Domain Package depends on a class in the Infrastructure Package.
2. THE Backend build SHALL fail IF a class in the Domain Package depends on `org.springframework`, `tools.jackson`, `com.fasterxml`, `javax.xml` or `jakarta.xml` types.
3. THE Backend SHALL keep HTTP client, JSON, XML and CSV parsing code in the Infrastructure Package.

### Requirement 11: Verification and documentation

**User Story:** As an evaluator of the delivery, I want the adapters tested at the right levels and the decisions documented, so that the work is reviewable.

#### Acceptance Criteria

1. THE Backend test suite SHALL include parser unit tests that use Fixture Payloads for each of Alpha, Beta and Gamma, covering valid payloads, empty payloads and connecting itineraries.
2. THE Backend test suite SHALL include a Fixture Payload test for each malformed case in Requirement 7 for each format.
3. THE Backend test suite SHALL include an adapter integration test per Provider Adapter against a stubbed HTTP server, covering a successful response, an empty response, a non-2xx status and an unreachable provider.
4. THE Backend test suite SHALL include a test that parses the same flight from the Alpha, Beta and Gamma Fixture Payloads and asserts equal Flight Segments.
5. WHERE the Mock Providers are running, THE Backend test suite SHALL include an optional check of each Provider Adapter against the real Mock Provider.
6. WHEN the spec is complete, THE repository SHALL contain a `SOLUTION.md` section describing the ports, adapters and the common model.
7. WHEN the spec is complete, THE repository SHALL contain an entry for this spec in `docs/AI_WORKFLOW.md` with the prompts used, the agents and steering involved, what the AI got wrong and how it was corrected, and how the output was verified.
8. WHERE the choice of HTTP client or parser libraries is material, THE repository SHALL record it in an ADR in `docs/adr/` that lists the alternatives considered.
