# Design Document

## Overview

Specs 003 and 004 already deliver the core of provider resilience: one shared deadline per search, partial results, a `ProviderOutcome` per provider and failure logging. This design adds the three missing pieces without touching that logic.

1. A clear response for a Total_Failure: HTTP 503 with an RFC 9457 problem body that carries the provider statuses.
2. Integration tests that run the real backend against real, faulty Mock_Providers.
3. An ADR that records the retry, circuit breaker and metrics decisions, and the 503 decision.

Key decisions:

- **The 503 decision lives in the web adapter, the rule lives in the domain.** `AggregatedResult` gains one pure method, `isTotalFailure()` (no outcome has the status `SUCCESS`). The controller throws a web-layer `AllProvidersUnavailableException` carrying the outcomes. `ItinerariesExceptionHandler` maps it to a Problem_Body. `SearchFlights` is not changed, so the spec 003 use case tests and its "never throws because of a provider" guarantee stay intact (Requirement 2.7).
- **A throw, not a branch in the controller.** The existing handler already owns every non-200 shape of this endpoint (ADR 0005). Throwing keeps the controller a single happy path and puts the error body next to the other error bodies.
- **The decision uses the outcomes, not the offers.** A search where a provider answered `SUCCESS` but nothing survived validation or deduplication stays 200 with an empty list (Requirements 2.2, 2.3). That is the "no flights" case the 503 must stay distinguishable from.
- **No change to the 200 contract.** The `providers` array of the Search_Response and the `providers` member of the Unavailable_Response are built by the same mapper (`ProviderStatusDto`), so they cannot drift apart (Requirement 1.4).
- **Retries, circuit breaker and metrics are decided in ADR 0008 and not implemented.** The reasoning is in the ADR section below. This keeps the time bound of Requirement 3 simple: one shared deadline, no retry budget.
- **Integration tests start the real mock jars as child processes.** No new dependency, no Docker needed for the test run, and the tests exercise the real HTTP, parsing and timeout code. They are skipped with a clear reason when the mock jar is not built.

## Architecture

```mermaid
flowchart LR
  Client -->|GET /api/itineraries| C[ItinerariesController]
  C -->|search| S[SearchFlights<br/>domain, unchanged]
  S --> R[AggregatedResult]
  R -->|isTotalFailure?| C
  C -->|no| OK[200 SearchResponse]
  C -->|yes: throw| X[AllProvidersUnavailableException]
  X --> H[ItinerariesExceptionHandler]
  H --> P[503 problem+json<br/>code ALL_PROVIDERS_UNAVAILABLE<br/>providers]
```

The layering follows [the architecture steering](../../steering/architecture.md): the rule that defines a total failure is a business fact about provider outcomes, so it sits in `com.ota.domain`. The HTTP status, media type, title and body shape are delivery concerns and stay in `com.ota.infrastructure.web`. No new port is needed because nothing new crosses the domain boundary.

### Integration test architecture

```mermaid
flowchart TD
  T[ResilienceScenariosIT] --> F[MockFleet<br/>9 child processes, started once]
  F --> A1[alpha-healthy] & A2[alpha-failing] & A3[alpha-slow]
  F --> B1[beta-healthy] & B2[beta-failing] & B3[beta-slow]
  F --> G1[gamma-healthy] & G2[gamma-failing] & G3[gamma-slow]
  T --> BE[ScenarioBackend<br/>real Spring Boot app, random port]
  BE -->|providers.*-base-url| F
  T -->|HTTP GET| BE
```

Each Mock_Provider has a fixed wire format (Alpha JSON, Beta XML, Gamma CSV), so a scenario cannot swap one mock for another. The fleet therefore starts one mock per provider and per behaviour (healthy, always failing, slow), nine processes in total, once per test class and in parallel. A scenario is a choice of one behaviour per provider. The backend for a scenario is a real Spring Boot application started with `SpringApplicationBuilder(OtaApplication.class)` on a random port, with `providers.*-base-url` pointing at the chosen mocks and a short `search.provider-timeout`.

## Components and Interfaces

### Domain: `AggregatedResult`

```java
public record AggregatedResult(List<PricedItinerary> itineraries, List<ProviderOutcome> outcomes) {
    /** True when no provider answered: every outcome is FAILED or TIMED_OUT. */
    public boolean isTotalFailure() {
        return outcomes.stream().noneMatch(o -> o.status() == ProviderOutcome.Status.SUCCESS);
    }
}
```

An `AggregatedResult` always has one outcome per configured provider and `SearchFlights` requires at least one provider, so an empty outcome list cannot occur in production. For an empty list the method returns `true`, which is the vacuous reading of "no provider answered". The tests do not rely on it.

### Web: `AllProvidersUnavailableException`

A package-private runtime exception in `com.ota.infrastructure.web` that holds the `List<ProviderOutcome>`. It carries no message built from provider data.

### Web: `ItinerariesController`

```java
SearchResponse search(...) {
    FlightSearch search = SearchRequestParser.parse(origin, destination, date);
    AggregatedResult result = searchFlights.search(search);
    if (result.isTotalFailure()) {
        throw new AllProvidersUnavailableException(search, result.outcomes());
    }
    return SearchResponse.from(result);
}
```

### Web: `ItinerariesExceptionHandler`

A new handler method maps `AllProvidersUnavailableException` to a `ProblemDetail`:

| Member | Value |
|---|---|
| `status` | 503 |
| `title` | `All providers unavailable` |
| `detail` | `No provider could be searched. Please try again.` |
| `code` | `ALL_PROVIDERS_UNAVAILABLE` |
| `providers` | `[{provider, status, elapsedMs}]`, built with `ProviderStatusDto.from` in outcome order |

The handler logs one WARNING entry with the search parameters (rendered by `FlightSearch.toString`, which the use case already logs at DEBUG) and the provider statuses. It does not log a stack trace because the per-provider causes were already logged by `SearchFlights`.

Spring serialises `ProblemDetail` with the media type `application/problem+json` and puts custom properties at the top level, so no `offers` member exists (Requirement 1.6). The existing `SearchInterruptedException` handler keeps the code `SEARCH_UNAVAILABLE` and has no `providers` member, so clients can tell the two 503 causes apart by `code` (Requirement 2.5).

Handler ordering needs no change: `AllProvidersUnavailableException` extends `RuntimeException`, and Spring picks the most specific `@ExceptionHandler`, so it wins over the generic `RuntimeException` handler.

### Test components (backend, `src/test`)

- `MockFleet`: locates the mock jar, starts the processes, waits until each `/health` answers, and stops them when the class ends. The jar is found through the system property `mock.jar`, defaulting to the single `mock/target/*.jar` that is not `*.original`. If the jar is missing or a process does not become healthy within a startup limit, the class is skipped through a JUnit assumption with the reason as message (Requirement 4.9).
- `MockBehaviour`: `HEALTHY` (no latency, 0% failures), `FAILING` (no latency, 100% failures), `SLOW` (fixed latency above the test timeout, 0% failures). Only 0 and 100 percent and fixed latencies are used (Requirement 4.2).
- `ScenarioBackend`: starts and closes the real application for one scenario and exposes a `get(query)` call that returns status, headers, body and the measured elapsed time.
- `ResilienceScenariosTest`: one test per scenario of Requirements 4.3 to 4.8.

Fixture values: `MOCK_SEED=42`, equal in all nine mocks as spec 009 requires; a start date and day count that cover the search date; daily volume settings small enough for a fast start; `search.provider-timeout=PT1S`; `SLOW` latency 3,000 ms. The Timing_Margin is 1,000 ms, so the bound is 2,000 ms. A slow mock keeps one thread busy for 3 s after the backend gave up, which does not affect the next scenario because each scenario uses its own backend and requests are independent.

The route and date are taken from the mock catalogue and confirmed by the healthy baseline test: if the route has no offers, the baseline fails and shows that the fixture is wrong, not the code.

## Data Models

No persistent data. The new wire shape is the Unavailable_Response:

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

`elapsedMs` for a timed-out provider is the time until the shared deadline, as in the 200 response today.

## Error Handling

| Situation | Status | `code` | Has `providers` |
|---|---|---|---|
| Invalid parameters | 400 | `INVALID_REQUEST` | no (has `errors`) |
| Every provider `FAILED` or `TIMED_OUT` | 503 | `ALL_PROVIDERS_UNAVAILABLE` | yes |
| Thread interrupted while waiting | 503 | `SEARCH_UNAVAILABLE` | no |
| Unexpected exception | 500 | `INTERNAL_ERROR` | no |
| At least one provider `SUCCESS` | 200 | none | yes (in the Search_Response) |

The 503 body is built only from the provider identifier, the status name and the elapsed milliseconds, so exception messages, class names, stack traces, URLs and provider payloads cannot reach the client by construction (Requirement 1.5). The 400, 500 and `SEARCH_UNAVAILABLE` handlers are unchanged.

If the handler itself fails while building the body, the generic `RuntimeException` path of Spring answers with its default error. That path is not expected, because the body contains only enum names and numbers.

## ADR 0008: provider resilience policy (planned content)

The ADR is written in the implementation and follows the template. The decisions it is expected to record, with the reasons that justify them, are below. If the Integration_Tests or the implementation show otherwise, the ADR records the evidence-based outcome and the requirements are revisited with the author.

- **Baseline:** one shared deadline per search, no per-provider extension. Search time is bounded by the Provider_Timeout plus the time to build the response.
- **Retries:** options are no retry and one bounded retry. Expected decision: no retry. A retry must fit inside the same deadline to keep the time bound, so it only helps fast failures such as an immediate HTTP 500, and the 009 mocks fail independently of the request, so a retry would often succeed in the mocks but real providers fail in correlated ways. A retry also multiplies the load on a provider that is already failing. Revisit when real providers show transient failures that a second attempt within the deadline would fix, and the provider contract allows idempotent searches.
- **Circuit breaker:** options are no breaker and a per-provider breaker. Expected decision: none. The system is stateless per search, holds no cached results and has three providers, so each search already pays at most the Provider_Timeout and a broken provider costs the other providers nothing, because calls run in parallel. A breaker adds shared mutable state, tuning and half-open behaviour for a small gain. Revisit when slow providers saturate threads or connections across concurrent searches, or when the search time budget shrinks below the timeout.
- **Metrics:** options are logs only and per-provider counters and latency. Expected decision: logs only for now, because no monitoring stack exists and each failure already logs provider, outcome, elapsed time and cause. Revisit when a metrics backend is added or when failure rates have to be tracked over time.
- **All-providers-failed response:** options are 200 with statuses, 503 with a problem body, and 502 with a problem body. Expected decision: 503. It separates "could not search" from "no flights" at the HTTP level, uses the existing ADR 0005 format and tells clients and intermediaries that retrying later is reasonable. 502 describes an invalid upstream response, which is not the case for timeouts. Keeping 200 forces every client to inspect the array. The cost is a contract change for clients that expected 200 on total failure, which is acceptable because the contract has had no external consumers beyond the frontend, whose generic error handling already covers a non-2xx status.

ADR 0005 is updated: its "spec 010 defines total-failure behaviour" notes point to ADR 0008.

## Correctness Properties

A property is a statement that holds for all valid inputs. Each property is implemented by one parameterised test with 150 seeded random cases, following the existing property tests of this project (seeded `java.util.Random` with `@ParameterizedTest`, display name `Feature: 010_provider_resilience_gaps, Property N: ...`). No new library is added.

### Property 1: A search is a total failure exactly when no provider succeeded

*For any* `AggregatedResult` built from any non-empty list of outcomes with any combination of `SUCCESS`, `FAILED` and `TIMED_OUT`, any elapsed times and any itineraries (including none), `isTotalFailure()` is true if and only if no outcome has the status `SUCCESS`. The itineraries do not change the result.

**Validates: Requirements 1.1, 2.1, 2.2, 2.3**

### Property 2: The Unavailable_Response is fixed in shape and mirrors the outcomes

*For any* non-empty list of outcomes without a `SUCCESS`, the Problem_Body produced for it has `status` 503, the code `ALL_PROVIDERS_UNAVAILABLE`, the fixed title and the fixed detail, has no `offers` member, and has a `providers` member whose entries equal `ProviderStatusDto.from` of each outcome in the same order. The body does not contain any text that is not derived from provider identifiers, status names or numbers.

**Validates: Requirements 1.3, 1.4, 1.5, 1.6**

## Testing Strategy

Property-based testing fits the two pure mappings above. Everything else is an example test, an integration test or a documentation check, as classified in the prework.

| Level | What | Requirements |
|---|---|---|
| Property | Properties 1 and 2 | 1.1, 1.3 to 1.6, 2.1 to 2.3 |
| Example, web layer (MockMvc) | 503 status and `application/problem+json`; `SEARCH_UNAVAILABLE` stays distinct and has no `providers`; 400 and 500 shapes unchanged; WARNING log entry on total failure | 1.2, 1.7, 2.4 to 2.6 |
| Regression | Spec 003 use case tests unchanged; spec 004 API tests that assert 200 on a total failure are changed to expect the Unavailable_Response | 2.7, 4.11 |
| Integration | Scenarios: healthy baseline, Beta failing, Gamma slow, all failing, all slow, mixed failing and slow, each with status, body and timing assertions | 3.1 to 3.4, 4.1 to 4.8 |
| Harness checks | Skip with a reason when the mock jar is absent; fixture uses only 0 and 100 percent and fixed latencies; scenario set runs well under a minute | 4.2, 4.9, 4.10 |
| Documentation review | ADR 0008, ADR 0005 update, `SOLUTION.md`, `README.md`, `docs/AI_WORKFLOW.md` | 5.1 to 5.9, 6.1 to 6.5 |

The existing `ArchitectureTest` keeps checking that the domain stays free of Spring and of infrastructure types. `isTotalFailure()` uses only domain types.

Timing assertions in the integration tests use the 1,000 ms Timing_Margin and measure from just before the request is sent to just after the response is read. They assert an upper bound only, and for the healthy and failing scenarios they assert nothing about time, so a slow CI machine cannot fail a test that is not about timing.

Running the integration tests:

```
mvn -f mock/pom.xml package -DskipTests
mvn -f backend/pom.xml test
```

Without the first command the scenario class is skipped, with the reason in the report.
