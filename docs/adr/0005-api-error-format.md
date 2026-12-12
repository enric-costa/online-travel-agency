# 0005. API error format

- Status: Accepted
- Date: 2026-12-11
- Spec: 004_basic_search_api

## Context

Spec 004 adds `GET /api/itineraries`. The endpoint rejects invalid requests and can fail in other ways, so it needs one error format that clients can rely on. The needs are:

- A request with several invalid parameters reports all of them in one response, each with a stable machine-readable code and a human-readable message (Requirements 5.2, 5.6).
- A client can tell the kinds of failure apart by status and by code, without parsing message text.
- 500 and 503 responses never expose exception messages, class names or stack traces (Requirements 2.10, 5.9, 6.1, 6.3).
- The format is reusable by later specs (filters and paging in 013 and 014, the total-failure response of spec 010, decided in [ADR 0008](0008-provider-resilience-policy.md)) without a breaking change.
- The domain stays free of frameworks ([ADR 0001](0001-backend-framework.md)). The error format is a delivery concern in `com.ota.infrastructure.web`.
- Spring Boot is already the framework in use, and Spring 6 ships `ProblemDetail`, an implementation of RFC 9457 (which obsoletes RFC 7807), with the media type `application/problem+json`.

## Options

### Option A: RFC 9457 problem details through Spring `ProblemDetail`

- Description: Errors are `application/problem+json` bodies with the standard members `type`, `title`, `status`, `detail` and `instance`. Two extension members are added: `code`, a stable string for the overall error (for example `INVALID_REQUEST`), and `errors`, a list of `{parameter, code, message}` entries, one per invalid parameter. A `@RestControllerAdvice` restricted to the itineraries controller maps exceptions to `ProblemDetail`.
- Benefits: A published standard that clients and tooling already know. Built into Spring, so no new dependency and no custom serialiser. Extension members are explicitly allowed by the RFC, so `code` and `errors` do not break compliance. Spring's own errors (for example 405) can use the same media type later without changing the shape.
- Costs: The standard has no field for per-parameter errors, so `errors` is our own extension and needs documenting. `ProblemDetail` is a Spring type, so it must stay in the web adapter. Unknown extension members are ignored by generic clients, so they only help clients that read this API's documentation.

### Option B: custom error record

- Description: A project-specific record such as `ApiError(code, message, errors)` returned as `application/json`.
- Benefits: Exactly the fields the API needs and nothing else. Simple to write and test. No dependency on the Spring type.
- Costs: A format that only this project knows. Clients and gateways cannot reuse generic handling. Every later spec must keep it consistent by hand, and it duplicates what `ProblemDetail` already provides (status, title, detail).

### Option C: plain error string

- Description: A text or `{"error": "..."}` body with the message only.
- Benefits: The least code. Readable by a person in a terminal.
- Costs: Cannot report several invalid parameters in a structured way. Clients must parse text to react, which breaks when messages change. No stable code, so error handling by clients becomes fragile. It also makes it easy to leak internal messages by passing exception text through.

## Decision

We choose **Option A, RFC 9457 problem details through Spring `ProblemDetail`**, with two extension members: `code` for the overall error and `errors` for per-parameter entries (`parameter`, `code`, `message`).

A `@RestControllerAdvice(assignableTypes = ItinerariesController.class)` maps `InvalidSearchRequestException` to 400, `SearchInterruptedException` to 503 and any other `RuntimeException` to a generic 500. The advice is scoped to this controller on purpose: it does not change the behaviour of other endpoints or of Spring's own handling of framework errors such as 405. The 500 and 503 bodies use fixed generic `detail` text and no `errors` entry. Details are logged on the server instead, with control characters stripped from the query string before logging.

The reasons are that it is a standard, it needs no dependency, it carries a status, title and detail that a custom record would have to reimplement, and the extensions give exactly the structure that multi-error validation needs. Option C cannot meet Requirement 5.6, and Option B offers nothing that A does not, at the cost of a private format.

## Consequences

- Positive: Clients get one predictable shape for every error of this endpoint, with stable `code` values to branch on.
- Positive: Later specs add new codes or new extensions without changing the existing fields.
- Positive: No new dependency and no custom serialisation.
- Negative: `code` and `errors` are project extensions, so they must be documented in the API section of `SOLUTION.md`, and their names are now part of the contract.
- Negative: Because the advice is scoped to one controller, each new controller must opt in or the project must widen the scope deliberately. Until then, other endpoints and framework-level errors (405, unmatched routes) keep Spring's default body, so error shapes are not yet uniform across the whole API.
- Risk: `ProblemDetail` is a Spring type used in the web adapter. Mitigation: it stays in `infrastructure.web`, and the existing ArchUnit rules keep Spring out of the domain.
- Risk: A generic 500 body hides the cause from the caller. Mitigation: the server logs the cause and the sanitised query string.

### Revisit when

- A second controller or a global error policy is added and a uniform format is needed. Then widen or replace the scoped advice, for example with a global advice or by enabling Spring's problem-details support for framework exceptions.
- Clients need localisation or links to documentation per error. Then use `type` URIs and a message catalogue.
- Clients or gateways need a different format (for example a public API standard), or the `code` and `errors` extensions prove insufficient.
- The project drops Spring or `ProblemDetail`, or moves to a framework with a different error model.
- Further error codes are needed beyond the current set. Spec 010 already added `ALL_PROVIDERS_UNAVAILABLE`, a 503 with a `providers` extension member, as recorded in [ADR 0008](0008-provider-resilience-policy.md).

## Rejected alternatives

- Option B (custom error record): rejected. It works, but it invents a private format that clients and tooling cannot reuse and that duplicates the status, title and detail fields of `ProblemDetail`. It offers no benefit over RFC 9457 with extensions.
- Option C (plain error string): rejected. It cannot report several invalid parameters in a structured way (Requirement 5.6), gives clients no stable code, and invites leaking internal exception messages.
