# Requirements Document

## Introduction

Spec 004 exposes the aggregated search from spec 003 over HTTP. A client calls one `GET` endpoint with an origin, destination and departure date and receives the combined offers of the three mock providers as JSON, each offer labelled with the provider that supplied it.

The endpoint is a thin delivery mechanism in the infrastructure layer. It validates the request, calls the `SearchFlights` use case and maps the domain result to API DTOs. The domain model is never serialised directly, so the API contract can evolve independently of it.

Because the use case already tolerates failing or slow providers (spec 003), the response also reports one status per provider. Without it, a search where every provider failed would look identical to a route that has no flights. Richer failure handling, such as an HTTP 503 when all providers fail, belongs to spec 010.

The response is a JSON object rather than a bare array and lives under a stable path, so later specs can add fields (provider statuses, filters, pagination, result set ids) without breaking clients.

Out of scope: price and carrier filters, sorting and pagination (specs 013 and 014), deduplication, cheapest selection and markup (specs 006 and 007), itinerary validation (spec 008), the HTTP 503 policy for total provider failure (spec 010), caching and persistence, the frontend (spec 005) and API versioning prefixes.

## Glossary

- **OTA**: Online Travel Agency, the system being built.
- **Search_API**: The REST endpoint `GET /api/itineraries` exposed by the backend.
- **Aggregation_Service**: The domain use case (`SearchFlights`) from spec 003 that queries all providers concurrently.
- **FlightSearch**: The domain record with origin, destination and departure date.
- **AggregatedResult**: The domain value returned by the Aggregation_Service: offers plus one ProviderOutcome per provider.
- **ProviderOffer**: The domain record of one itinerary offered by one provider.
- **ProviderOutcome**: The domain record with the status and elapsed time of one provider call.
- **Search_Response**: The JSON body returned by the Search_API on success.
- **Offer_DTO**: The JSON representation of one ProviderOffer inside the Search_Response.
- **Segment_DTO**: The JSON representation of one FlightSegment inside an Offer_DTO.
- **Provider_Status_DTO**: The JSON representation of one ProviderOutcome inside the Search_Response.
- **Error_Response**: The JSON body returned by the Search_API for an invalid request.
- **Search_Controller**: The infrastructure web component that handles the Search_API request.
- **Airport_Code**: A three-letter IATA airport code, accepted in any letter case.
- **Departure_Date**: A calendar date in ISO-8601 `yyyy-MM-dd` format.
- **Euro_Assumption**: The project assumption that all prices are in euros. No currency conversion exists, and the mock providers all return `EUR`.
- **Assumptions_Section**: The section of `SOLUTION.md` that gathers every assumption and trade-off made by the specs.
- **Composition_Root**: The place in infrastructure where concrete implementations are wired.
- **Compose_Stack**: The full system started with `docker compose up --build`, including the three mock providers.

## Requirements

### Requirement 1: Search endpoint

**User Story:** As a client application, I want one HTTP endpoint that runs the aggregated search, so that I can show itineraries from all providers.

#### Acceptance Criteria

1. THE Search_API SHALL accept HTTP `GET` requests on the path `/api/itineraries` with the query parameters `origin`, `destination` and `date`.
2. WHEN a request with a valid origin, destination and date is received, THE Search_Controller SHALL invoke the Aggregation_Service exactly once with the corresponding FlightSearch.
3. WHEN the Aggregation_Service returns an AggregatedResult, THE Search_API SHALL respond with HTTP 200 and a Search_Response with content type `application/json`.
4. WHEN the origin or destination is supplied in lower or mixed case, THE Search_Controller SHALL search with the upper-case Airport_Code.
5. THE Search_API SHALL reject HTTP methods other than `GET` and `HEAD` on the path `/api/itineraries` with HTTP 405.

### Requirement 2: Response contents

**User Story:** As a client application, I want every offer to carry its provider, segments and price, so that I can render the results without further calls.

#### Acceptance Criteria

1. THE Search_Response SHALL be a JSON object containing an `offers` array and a `providers` array.
2. THE Search_Response SHALL contain one Offer_DTO for each ProviderOffer in the AggregatedResult.
3. THE Offer_DTO SHALL contain the provider identifier, the provider offer identifier, the price amount, the price currency and an ordered `segments` array.
4. THE Segment_DTO SHALL contain the carrier code, carrier name, flight number, origin, destination, departure time and arrival time.
5. THE Search_API SHALL render departure and arrival times as ISO-8601 UTC instants.
6. THE Search_API SHALL render the price amount as a JSON number with exactly two decimals preserved, and without floating-point rounding error.
7. THE Search_Response SHALL preserve the order of the offers in the AggregatedResult.
8. THE Search_Response SHALL contain one Provider_Status_DTO for each ProviderOutcome in the AggregatedResult.
9. THE Provider_Status_DTO SHALL contain the provider identifier, the status (`SUCCESS`, `FAILED` or `TIMED_OUT`) and the elapsed time in milliseconds.
10. THE Search_Response SHALL NOT contain exception messages, stack traces or internal class names.
11. THE Search_API SHALL render the price currency of each ProviderOffer unchanged and SHALL NOT convert or validate currencies, because the OTA operates in euros only (the Euro_Assumption).

### Requirement 3: Offers from all providers

**User Story:** As a traveller, I want the response to list the offers of all three providers, so that I can see the full aggregated result.

#### Acceptance Criteria

1. WHEN the Compose_Stack is running and a search is made for a route known to the mock providers, THE Search_API SHALL return offers labelled with each of the three provider identifiers.
2. WHEN every provider answers successfully, THE Search_Response SHALL report `SUCCESS` for each of the three providers.
3. WHEN a provider fails or times out, THE Search_API SHALL respond with HTTP 200, the offers of the other providers, and the status of that provider as `FAILED` or `TIMED_OUT`.

### Requirement 4: Empty results

**User Story:** As a client application, I want a route without flights to be an ordinary answer, so that I can show "no results" instead of an error.

#### Acceptance Criteria

1. WHEN the Aggregation_Service returns no offers and every provider reports `SUCCESS`, THE Search_API SHALL respond with HTTP 200 and an empty `offers` array.
2. WHEN the Aggregation_Service returns no offers, THE Search_Response SHALL still contain the `providers` array with one entry per provider.

### Requirement 5: Request validation

**User Story:** As a client developer, I want clear errors for invalid input, so that I can correct the request without reading server logs.

#### Acceptance Criteria

1. IF the `origin` parameter is missing, blank or not a three-letter Airport_Code, THEN THE Search_API SHALL respond with HTTP 400 and an Error_Response that names the `origin` parameter.
2. IF the `destination` parameter is missing, blank or not a three-letter Airport_Code, THEN THE Search_API SHALL respond with HTTP 400 and an Error_Response that names the `destination` parameter.
3. IF the `date` parameter is missing, blank or not a valid Departure_Date, THEN THE Search_API SHALL respond with HTTP 400 and an Error_Response that names the `date` parameter.
4. IF the `date` parameter has the form `yyyy-MM-dd` but is not a real calendar date, such as `2026-02-30`, THEN THE Search_API SHALL respond with HTTP 400 and an Error_Response that names the `date` parameter.
5. IF the `origin` and `destination` parameters are equal after case normalisation, THEN THE Search_API SHALL respond with HTTP 400 and an Error_Response that states that origin and destination must differ.
6. IF more than one request parameter is invalid, THEN THE Search_API SHALL report every invalid parameter in a single Error_Response.
7. WHEN a request is invalid, THE Search_Controller SHALL NOT invoke the Aggregation_Service.
8. THE Error_Response SHALL contain a machine-readable error code and a human-readable message for each invalid parameter.
9. THE Error_Response SHALL NOT contain stack traces or internal class names.
10. WHERE an unrecognised query parameter is supplied, THE Search_API SHALL ignore it.

### Requirement 6: Unexpected failures

**User Story:** As an operator, I want unexpected errors to produce a safe, uniform response and a log entry, so that internals never leak and problems can be diagnosed.

#### Acceptance Criteria

1. IF the Aggregation_Service throws an unexpected exception, THEN THE Search_API SHALL respond with HTTP 500 and an Error_Response with a generic message.
2. IF the Aggregation_Service throws an unexpected exception, THEN THE Search_Controller SHALL write a log entry containing the request parameters and the cause.
3. IF the calling thread is interrupted during the search, THEN THE Search_API SHALL respond with HTTP 503 and an Error_Response with a generic message.

### Requirement 7: Separation of API and domain

**User Story:** As a developer, I want API DTOs separate from domain objects and the domain free of web concerns, so that the architecture rules hold and the contract can change on its own.

#### Acceptance Criteria

1. THE Search_Controller, the Search_Response, the Offer_DTO, the Segment_DTO, the Provider_Status_DTO and the Error_Response SHALL reside in the infrastructure layer.
2. THE domain layer SHALL NOT import any class from the infrastructure layer or from the Spring web packages.
3. THE Search_API SHALL NOT serialise a domain record directly.
4. THE Composition_Root SHALL provide the Search_Controller with the Aggregation_Service bean.
5. THE architecture test SHALL fail IF a class in the domain package depends on a class in the infrastructure package.
6. THE domain layer SHALL NOT be changed to add validation messages or serialisation annotations for the Search_API.

### Requirement 8: Testing

**User Story:** As the author, I want the API proven by tests at the right levels, so that the contract and the end-to-end flow are verifiable.

#### Acceptance Criteria

1. WHEN the controller tests run, THE tests SHALL exercise the Search_API through Spring MVC with a fake Aggregation_Service result and without HTTP provider calls.
2. THE controller tests SHALL cover a successful search, an empty search, a partial provider failure, each invalid-parameter case, equal origin and destination, multiple invalid parameters and an unexpected exception.
3. THE controller tests SHALL assert the JSON field names, the ISO-8601 time format, the two-decimal price and the order of offers.
4. WHEN the Compose_Stack is not running, THE end-to-end test SHALL be skipped or excluded from the default test run and SHALL be runnable on demand.
5. WHEN the Compose_Stack is running, THE end-to-end test SHALL call the Search_API for a known route and assert offers from all three provider identifiers.
6. WHEN the default test run completes, THE existing backend tests SHALL continue to pass.

### Requirement 9: Documentation

**User Story:** As the author, I want the API documented as the work is done, so that the deliverable and the AI usage log are never reconstructed at the end.

#### Acceptance Criteria

1. WHEN the spec is complete, THE `SOLUTION.md` SHALL contain an API section with the endpoint, parameters, response fields, error format and at least one request and response example.
2. WHEN the spec is complete, THE `SOLUTION.md` SHALL state that the response includes provider statuses ahead of spec 010 and why.
3. WHEN the spec is complete, THE `docs/AI_WORKFLOW.md` SHALL contain an entry for this spec recording prompts, agents and steering used, AI mistakes and corrections, and verification.
4. WHERE a material decision is taken, such as the error response format, THE `docs/adr/` index SHALL list an ADR that records the alternatives considered.

### Requirement 10: Assumptions and trade-offs register

**User Story:** As the author, I want every assumption and trade-off gathered in one place in `SOLUTION.md`, so that the final report states its limits honestly and nothing has to be reconstructed at the end.

#### Acceptance Criteria

1. WHEN the spec is complete, THE `SOLUTION.md` SHALL contain an Assumptions_Section that lists each assumption and trade-off with a short statement, the reason, the consequence and the spec that introduced it.
2. WHEN the spec is complete, THE Assumptions_Section SHALL record the Euro_Assumption and state that currency conversion is out of scope.
3. WHEN the spec is complete, THE Assumptions_Section SHALL include the assumptions and trade-offs of specs 000 to 003, gathered by reviewing their requirements, designs, ADRs and `SOLUTION.md` sections.
4. WHEN the spec is complete, THE Assumptions_Section SHALL include the assumptions and trade-offs of this spec, including the provider statuses in the response, the equal origin and destination rejection and the absence of pagination.
5. WHERE a later spec adds an assumption or trade-off, THE `ROADMAP.md` delivery conventions SHALL require that spec to add it to the Assumptions_Section.
