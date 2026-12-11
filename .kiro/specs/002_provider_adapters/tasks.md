# Implementation Plan: 002_provider_adapters

## Overview

Build the provider boundary in the `backend/` module bottom-up: the domain model and port, the shared parsing support and test generators, the three parsers (each with fixture tests and its round-trip property), the cross-format and malformed-payload properties, the `@HttpExchange` HTTP layer, configuration and Compose wiring, then documentation. The implementation language is Java 25. Work directly on `main`. Commits, if requested, use the prefix `002`. Property tests are JUnit `@ParameterizedTest` methods over at least 100 seeded cases, each tagged `Feature: 002_provider_adapters, Property N: <title>` and printing its seed on failure.

## Tasks

- [x] 1. Implement the domain model and the provider port
  - [x] 1.1 Create `ProviderId`, `Money` (scale 2 `BigDecimal`, 3-letter currency), `FlightSegment` (validation, upper-casing of carrier and airport codes, flight number must start with the carrier code), `ProviderOffer` (non-empty immutable segments, error messages naming the offer id and field) and `FlightSearch` (upper-cases codes, validates `[A-Za-z]{3}`) in `com.ota.domain`
    - _Requirements: 1.1, 1.2, 1.3, 1.4, 1.5, 1.6, 6.3, 6.4_
  - [x] 1.2 Create the `FlightProvider` port (`id()`, `search(FlightSearch)`), `ProviderParsingException` (provider id, optional location) and `ProviderCommunicationException` (provider id, optional HTTP status, cause) in `com.ota.domain`
    - _Requirements: 2.1, 2.2, 2.3, 2.5, 7.5, 8.1, 8.2_
  - [x] 1.3 Write domain unit tests: offer with no segments, blank segment fields, missing instants, lower-case code normalisation, flight number without carrier prefix, money scale and lost-cents rejection
    - _Requirements: 1.3, 1.4, 1.5, 6.3_
  - [x] 1.4 Extend `ArchitectureTest`: remove `allowEmptyShould` from the existing rules, forbid `com.ota.domain..` from depending on `tools.jackson..`, `com.fasterxml..`, `javax.xml..`, `jakarta.xml..` and `org.springframework.web..`, and require those types and `org.springframework.web.client..` / `org.springframework.web.service..` to be used only from `com.ota.infrastructure..`
    - _Requirements: 1.6, 2.4, 10.1, 10.2, 10.3_

- [x] 2. Create parsing support and test infrastructure
  - [x] 2.1 Create `ProviderPayloadParser` and the package-private `ParsingSupport` helper that wraps `IllegalArgumentException`, `DateTimeParseException`, `NumberFormatException` and missing items into `ProviderParsingException` with provider id, location, field and offending value
    - _Requirements: 7.1, 7.2, 7.3, 7.5, 7.6_
  - [x] 2.2 Create test-only support in `src/test`: `OfferGenerator` (seeded; one to three segments, random carriers and airports, minute-precision UTC instants, prices with cents, hostile carrier names) and the independent writers `AlphaJsonTestWriter`, `BetaXmlTestWriter` and `GammaCsvTestWriter` that follow the wire formats of spec 001
    - _Requirements: 11.1, 11.4_

- [x] 3. Implement the Alpha parser (JSON)
  - [x] 3.1 Create `AlphaJsonParser` using Jackson: array root, `id`, `price.amount` (as `BigDecimal`), `price.currency`, `legs[]` with `carrier`, `carrierName`, `flightNo`, `from`, `to`, `departs`, `arrives`
    - _Requirements: 3.2, 3.3, 3.4, 3.5, 3.6, 6.2_
  - [x] 3.2 Write fixture tests in `src/test/resources/providers/alpha/`: valid single flight, connection, empty list, and one malformed fixture per rule of Requirement 7 (invalid JSON, wrong root, missing field, bad instant, bad price, one bad offer among valid ones)
    - _Requirements: 3.6, 7.1, 7.2, 7.3, 7.4, 11.1, 11.2_
  - [x] 3.3 Write property test for the Alpha round trip
    - **Property 1: Alpha parsing round trip**
    - **Validates: Requirements 3.2, 3.3, 3.4, 3.5, 3.6, 6.2**

- [x] 4. Implement the Beta parser (nested XML)
  - [x] 4.1 Create `BetaXmlParser` using StAX with DTD and external entities disabled: `Result/@ref`, `Fare/Total` (`@currency`, `@minor` via `BigDecimal.valueOf(minor, 2)`), `Journey/Slice/@seq` ordering, `Flight` with `Airline/@code`, `Number`, `Route`, `Times` in `yyyyMMdd'T'HHmm'Z'`
    - _Requirements: 4.2, 4.3, 4.4, 4.5, 4.6, 4.7, 4.9, 6.2_
  - [x] 4.2 Write fixture tests in `src/test/resources/providers/beta/`: valid single flight, connection, empty `Results`, a DOCTYPE with external entity payload, and one malformed fixture per rule of Requirement 7 (ill-formed XML, wrong root, missing element, missing or duplicate `seq`, bad date-time, bad minor units)
    - _Requirements: 4.8, 4.9, 7.1, 7.2, 7.3, 7.4, 11.1, 11.2_
  - [x] 4.3 Write property test for the Beta round trip
    - **Property 2: Beta parsing round trip**
    - **Validates: Requirements 4.2, 4.3, 4.4, 4.5, 4.7, 6.2**
  - [x] 4.4 Write property test for Beta segment order following `seq`
    - **Property 3: Beta segment order follows seq, not document order**
    - **Validates: Requirements 4.6**

- [x] 5. Implement the Gamma parser (CSV-like)
  - [x] 5.1 Create `GammaCsvParser`: RFC 4180 record reader, header check `ref,total,ccy,segments`, split segments on `|` and parts on `:`, percent-decode each part, epoch seconds to `Instant`, `new BigDecimal(String)` price, carrier code from the first two characters of the flight number, line number as error location
    - _Requirements: 5.2, 5.3, 5.4, 5.5, 5.6, 5.7, 5.9, 6.2_
  - [x] 5.2 Write fixture tests in `src/test/resources/providers/gamma/`: valid single flight, connection, header only, quoted fields, and one malformed fixture per rule of Requirement 7 (empty body, wrong header, wrong field count, unterminated quote, bad percent escape, bad epoch, bad price, short flight number)
    - _Requirements: 5.8, 7.1, 7.2, 7.3, 7.4, 11.1, 11.2_
  - [x] 5.3 Write property test for the Gamma round trip
    - **Property 4: Gamma parsing round trip**
    - **Validates: Requirements 5.2, 5.3, 5.4, 5.5, 5.6, 5.7, 5.9, 6.2**

- [x] 6. Checkpoint: parsers pass
  - Run `mvn test` in `backend/`. Ensure all tests pass. Ask the user if questions arise.

- [x] 7. Write the cross-format and malformed-payload properties
  - [x] 7.1 Write property test for agreement of the three formats on the same flights
    - **Property 5: The three formats agree on the same flights**
    - **Validates: Requirements 6.1**
  - [x] 7.2 Write property test for upper-case normalisation of carrier and airport codes in each format
    - **Property 6: Codes are normalised to upper case**
    - **Validates: Requirements 6.3**
  - [x] 7.3 Write property test that removing any one required item fails the whole payload, naming the item and the provider, in each format
    - **Property 7: A missing required item fails the whole payload**
    - **Validates: Requirements 7.2, 7.4, 7.5, 7.6**
  - [x] 7.4 Write property test that replacing any one typed value with an unconvertible value fails the whole payload, naming the field and the value, in each format
    - **Property 8: An unconvertible value fails the whole payload**
    - **Validates: Requirements 7.3, 7.4, 7.5, 7.6**

- [x] 8. Implement the HTTP layer with `@HttpExchange`
  - [x] 8.1 Create `ProviderHttpApi` (`@GetExchange("/itineraries")` with `origin`, `destination` and `date` request parameters, returning `String`) and `HttpFlightProvider` (calls the API with `search.date().toString()`, delegates to the parser, maps `RestClientResponseException` and `ResourceAccessException` to `ProviderCommunicationException`, no retry, never returns an empty list on failure)
    - _Requirements: 2.2, 2.3, 3.1, 4.1, 5.1, 8.1, 8.2, 8.3, 8.4_
  - [x] 8.2 Write integration tests with the real generated proxy against a JDK `HttpServer` stub, for each adapter: request path and query including the ISO date, successful payload, empty payload, HTTP 404 and 500, a closed port, an empty body, and a request counter proving that no retry happens
    - _Requirements: 3.1, 3.6, 4.1, 4.8, 5.1, 5.8, 8.1, 8.2, 8.3, 8.4, 11.3_

- [x] 9. Configure and wire the adapters
  - [x] 9.1 Create `ProvidersProperties` (`providers.alpha-base-url`, `providers.beta-base-url`, `providers.gamma-base-url`) and `ProvidersConfiguration`: validate each URL (absolute, `http` or `https`, host present) with a startup message naming the setting, build one `RestClient` and `HttpServiceProxyFactory` proxy per provider, and expose three `FlightProvider` beans. Add defaults (`http://localhost:8081`, `:8082`, `:8083`) and the `PROVIDERS_*_BASE_URL` overrides to `application.yml`
    - _Requirements: 9.1, 9.2, 9.3_
  - [x] 9.2 Write `@SpringBootTest` wiring tests: three `FlightProvider` beans with ids `ALPHA`, `BETA`, `GAMMA`, property overrides reaching the right adapter, and startup failure for a missing, relative and non-HTTP URL
    - _Requirements: 9.1, 9.2, 9.3_
  - [x] 9.3 Update the `backend` service in `docker-compose.yml`: set `PROVIDERS_ALPHA_BASE_URL`, `PROVIDERS_BETA_BASE_URL` and `PROVIDERS_GAMMA_BASE_URL` to `http://mock-alpha:8080`, `http://mock-beta:8080` and `http://mock-gamma:8080`, and make the backend depend on the three mocks with `condition: service_healthy`
    - _Requirements: 9.4, 9.5_

- [x] 10. Checkpoint: backend passes and the stack boots
  - Run `mvn test` in `backend/`. Run `docker compose up --build` and confirm that all services become healthy. Ask the user if questions arise.

- [x] 11. Verify against the real mocks and write the documentation
  - [x] 11.1 Write the optional live check, enabled by an environment variable, that calls each real mock through its adapter with the same route and date, asserts that offers parse, and asserts that shared flights have equal Flight Segments across the three providers. Run it against the Compose stack and record the result
    - _Requirements: 6.1, 11.5_
  - [x] 11.2 Write ADR `docs/adr/0003-provider-http-client.md` comparing `@HttpExchange` over `RestClient`, hand-written `java.net.http.HttpClient` and Spring Cloud OpenFeign, and add it to `docs/adr/README.md`
    - _Requirements: 11.8_
  - [x] 11.3 Add the `SOLUTION.md` section for ports, adapters and the common model: the model, the port, the adapter and parser structure, the error contract, the configuration variables and a note on the deferred timeouts, retries and streaming
    - _Requirements: 11.6_
  - [x] 11.4 Write the `docs/AI_WORKFLOW.md` entry for spec 002 with the prompts used, the agents and steering involved, what the AI got wrong and how it was corrected (including the switch to `@HttpExchange`), and how the output was verified
    - _Requirements: 11.7_

- [x] 12. Final checkpoint
  - Re-run `mvn test` in `backend/` and `mock/`, and the compose smoke check. Report what was checked and what was not. Ask the user if questions arise.

## Notes

- Property tests do not use jqwik, because Spring Boot 4 ships JUnit 6. Each failing case must print its seed.
- The test-only writers duplicate knowledge of the mock wire formats. Task 11.1 guards against drift between them and the real mocks.
- Verify the Jackson major version and the `HttpServiceProxyFactory` and `RestClientAdapter` packages in Spring Framework 7 before writing the code.
- Timeouts, retries, partial failures and streaming are out of scope here (specs 010 and 019).

## Task Dependency Graph

```json
{
  "waves": [
    { "id": 0, "tasks": ["1.1"] },
    { "id": 1, "tasks": ["1.2", "1.3"] },
    { "id": 2, "tasks": ["1.4", "2.1", "2.2"] },
    { "id": 3, "tasks": ["3.1", "4.1", "5.1"] },
    { "id": 4, "tasks": ["3.2", "3.3", "4.2", "4.3", "4.4", "5.2", "5.3"] },
    { "id": 5, "tasks": ["6"] },
    { "id": 6, "tasks": ["7.1", "7.2", "7.3", "7.4", "8.1"] },
    { "id": 7, "tasks": ["8.2", "9.1"] },
    { "id": 8, "tasks": ["9.2", "9.3"] },
    { "id": 9, "tasks": ["10"] },
    { "id": 10, "tasks": ["11.1", "11.2", "11.3"] },
    { "id": 11, "tasks": ["11.4"] },
    { "id": 12, "tasks": ["12"] }
  ]
}
```
