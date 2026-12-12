# Requirements Document

## Introduction

Specs 003 and 004 already make the search tolerant of unreliable providers. The Aggregation_Service queries every provider concurrently under one shared deadline, leaves a failing or slow provider out of the result, logs it, and reports one Provider_Status per provider in the Search_Response. Spec 009 added mocks that can be slow and can fail. Spec 010 closes the remaining gaps and does not redo that work.

Three gaps remain:

1. When every provider fails or times out, the Search_API answers HTTP 200 with no offers. A client cannot tell that from a route with no flights without reading the `providers` array. Spec 004 deferred this decision to spec 010. This spec defines a clear error response, HTTP 503 with an RFC 9457 problem body that carries the provider statuses, and keeps HTTP 200 for every case where at least one provider answered.
2. The resilience behaviour has never been proven against the faulty mocks of spec 009. This spec adds integration tests of the real search against Mock_Providers configured for partial failure, timeout and total failure, including a check that the total search time stays bounded by the Provider_Timeout plus a small margin.
3. The retry and circuit breaker policy, and the need for outcome metrics, have not been decided. This spec records those decisions in an ADR with the alternatives considered. The expected outcome is that the baseline stays as it is: no retries, no circuit breaker and no metrics are implemented in this spec unless the ADR shows they are justified, and then only as a follow-up. The ADR may still reach a different conclusion, in which case the author decides how to schedule it.

The change to the response contract is a delivery concern. The Aggregation_Service keeps returning an AggregatedResult and keeps not throwing when providers fail, so the use case tests of spec 003 stay valid. The decision to answer 503 is taken in the web adapter.

Out of scope: any rewrite of the timeout or partial-result logic; retries, circuit breaking and metrics code (decided in the ADR only); caching of failures; stale fallback (spec 018); distributed resilience tooling; showing the all-providers-failed state on the search page (spec 015); changes to the mocks.

## Glossary

- **OTA**: Online Travel Agency, the system being built.
- **Search_API**: The REST endpoint `GET /api/itineraries` exposed by the backend.
- **Aggregation_Service**: The domain use case (`SearchFlights`) that queries all providers concurrently under one shared deadline and returns an AggregatedResult.
- **AggregatedResult**: The domain value returned by the Aggregation_Service: the priced itineraries and one Provider_Outcome per configured provider.
- **Provider_Outcome**: The domain record of what happened to one provider in one search: its identifier, a Provider_Status and the elapsed time.
- **Provider_Status**: One of `SUCCESS`, `FAILED` or `TIMED_OUT`.
- **Provider_Timeout**: The per-search deadline configured by `search.provider-timeout` (environment variable `SEARCH_PROVIDER_TIMEOUT`), measured from the start of the search and shared by all providers.
- **Search_Response**: The `application/json` body of a successful search: `offers` and `providers`.
- **Total_Failure**: A search in which every Provider_Outcome has the Provider_Status `FAILED` or `TIMED_OUT`.
- **Unavailable_Response**: The HTTP 503 response that the Search_API gives on a Total_Failure.
- **Problem_Body**: An `application/problem+json` body in the format of ADR 0005, with the members `type`, `title`, `status`, `detail`, `code` and, for validation errors, `errors`.
- **Mock_Provider**: One running instance of the mock provider service (Alpha, Beta or Gamma) from spec 001 and spec 009.
- **Fault_Settings**: The mock environment variables `MOCK_MIN_LATENCY_MS`, `MOCK_MAX_LATENCY_MS`, `MOCK_FAILURE_PERCENT` and `MOCK_FAULT_SEED` from spec 009.
- **Resilience_Scenario**: A set of Fault_Settings for the three Mock_Providers, chosen so that the expected Provider_Statuses are certain and not left to chance, for example a Failure_Percent of 100.
- **Timing_Margin**: The tolerance added to the Provider_Timeout when checking that a search returns in time, 1,000 ms.
- **Resilience_ADR**: The architecture decision record `docs/adr/0008-provider-resilience-policy.md` created by this spec.
- **Integration_Test**: A test that runs the real backend wiring (real `SearchFlights`, real HTTP provider adapters and the Search_API) against running Mock_Providers, not against stubs.

## Requirements

### Requirement 1: Response when every provider fails

**User Story:** As a client application, I want a clear error when no provider could be searched, so that I can tell a failed search from a route with no flights.

#### Acceptance Criteria

1. WHEN a search is a Total_Failure, THE Search_API SHALL respond with HTTP status 503.
2. WHEN a search is a Total_Failure, THE Search_API SHALL respond with the media type `application/problem+json`.
3. WHEN a search is a Total_Failure, THE Unavailable_Response SHALL be a Problem_Body with `status` 503, `code` `ALL_PROVIDERS_UNAVAILABLE`, a fixed `title` and a fixed `detail` text.
4. WHEN a search is a Total_Failure, THE Unavailable_Response SHALL contain a `providers` member with one entry per configured provider, in the same order and with the same `provider`, `status` and `elapsedMs` fields as the `providers` array of the Search_Response.
5. THE Unavailable_Response SHALL NOT contain exception messages, class names, stack traces, provider URLs or response bodies of providers.
6. WHEN a search is a Total_Failure, THE Search_API SHALL NOT include an `offers` member in the Unavailable_Response.
7. WHEN a search is a Total_Failure, THE Search_API SHALL write one log entry at WARNING level that contains the search parameters and the Provider_Status of every provider.

### Requirement 2: Responses that stay unchanged

**User Story:** As a client developer, I want the existing contract to stay valid whenever at least one provider answered, so that the new error does not break working clients.

#### Acceptance Criteria

1. WHEN at least one Provider_Outcome has the Provider_Status `SUCCESS` and at least one has `FAILED` or `TIMED_OUT`, THE Search_API SHALL respond with HTTP 200 and the Search_Response with the offers of the providers that answered.
2. WHEN every Provider_Outcome has the Provider_Status `SUCCESS` and no offers remain, THE Search_API SHALL respond with HTTP 200 and an empty `offers` array.
3. WHEN at least one Provider_Outcome has the Provider_Status `SUCCESS` and every offer was removed by validation or deduplication, THE Search_API SHALL respond with HTTP 200 and an empty `offers` array.
4. IF the request parameters are invalid, THEN THE Search_API SHALL respond with HTTP 400 and the existing `INVALID_REQUEST` Problem_Body, without querying any provider.
5. IF the calling thread is interrupted while the search waits for providers, THEN THE Search_API SHALL respond with HTTP 503 and the existing `SEARCH_UNAVAILABLE` Problem_Body, which has no `providers` member.
6. IF an unexpected exception other than those above occurs, THEN THE Search_API SHALL respond with HTTP 500 and the existing `INTERNAL_ERROR` Problem_Body.
7. THE Aggregation_Service SHALL continue to return an AggregatedResult with no offers and a non-`SUCCESS` Provider_Outcome for every provider on a Total_Failure, and SHALL NOT throw because of it.

### Requirement 3: Bounded search time

**User Story:** As a traveller, I want a search to answer in a bounded time even when providers are slow or down, so that I am never left waiting.

#### Acceptance Criteria

1. WHILE one or more providers answer slower than the Provider_Timeout, THE Search_API SHALL respond within the Provider_Timeout plus the Timing_Margin, counted from the moment the request is received.
2. WHEN a search is a Total_Failure in which every provider is slower than the Provider_Timeout, THE Search_API SHALL respond with the Unavailable_Response within the Provider_Timeout plus the Timing_Margin.
3. WHEN a provider exceeds the Provider_Timeout, THE Search_API SHALL report that provider as `TIMED_OUT`.
4. WHEN a provider answers with HTTP 500, THE Search_API SHALL report that provider as `FAILED`.

### Requirement 4: Integration tests against the faulty mocks

**User Story:** As the author, I want the resilience proven against real unreliable providers, so that the claims in the documentation rest on evidence and not on stubs.

#### Acceptance Criteria

1. THE Integration_Tests SHALL run the search against three running Mock_Providers whose Fault_Settings are set by a Resilience_Scenario.
2. THE Resilience_Scenarios SHALL NOT depend on a random failure rate: every scenario SHALL use a Failure_Percent of 0 or 100 and fixed latencies, so that the expected Provider_Statuses are certain.
3. WHEN Beta is configured with a Failure_Percent of 100 and Alpha and Gamma answer normally, THE Integration_Test SHALL verify that the Search_API responds with HTTP 200, returns offers from Alpha and Gamma and reports Beta as `FAILED`.
4. WHEN Gamma is configured with a latency above the Provider_Timeout and Alpha and Beta answer normally, THE Integration_Test SHALL verify that the Search_API responds with HTTP 200, returns offers from Alpha and Beta, reports Gamma as `TIMED_OUT` and responds within the Provider_Timeout plus the Timing_Margin.
5. WHEN all three Mock_Providers are configured with a Failure_Percent of 100, THE Integration_Test SHALL verify that the Search_API responds with the Unavailable_Response, with every provider reported as `FAILED`.
6. WHEN all three Mock_Providers are configured with a latency above the Provider_Timeout, THE Integration_Test SHALL verify that the Search_API responds with the Unavailable_Response, with every provider reported as `TIMED_OUT`, within the Provider_Timeout plus the Timing_Margin.
7. WHEN one Mock_Provider is configured with a Failure_Percent of 100 and the other two are configured with a latency above the Provider_Timeout, THE Integration_Test SHALL verify that the Search_API responds with the Unavailable_Response, with one provider reported as `FAILED` and two as `TIMED_OUT`.
8. WHEN every Mock_Provider answers normally, THE Integration_Test SHALL verify that the Search_API responds with HTTP 200 and `SUCCESS` for each provider, so that the scenarios have a healthy baseline.
9. IF the Mock_Providers cannot be started or reached, THEN THE Integration_Tests SHALL be skipped with a message that states the reason, and SHALL NOT fail the build.
10. THE Integration_Tests SHALL use a Provider_Timeout short enough that the whole set of scenarios finishes in well under one minute.
11. THE existing use case tests of the Aggregation_Service and the existing API tests SHALL continue to pass, except for tests that assert HTTP 200 on a Total_Failure, which SHALL be updated to the Unavailable_Response.

### Requirement 5: Resilience policy decision

**User Story:** As a reviewer, I want the retry, circuit breaker and metrics decisions recorded with their alternatives, so that I can see the policy was chosen on purpose.

#### Acceptance Criteria

1. THE Resilience_ADR SHALL follow the ADR template and be listed in the `docs/adr/README.md` index with the status and number.
2. THE Resilience_ADR SHALL describe the timeout model already in place, one shared deadline per search, as the baseline.
3. THE Resilience_ADR SHALL evaluate retries, listing at least the options of no retry and one bounded retry, and SHALL state the decision, the reason and the effect of retries on the load that providers receive and on the time bound of Requirement 3.
4. THE Resilience_ADR SHALL evaluate circuit breaking, listing at least the options of no circuit breaker and a per-provider circuit breaker, and SHALL state the decision and the reason.
5. THE Resilience_ADR SHALL evaluate whether per-provider outcome metrics are needed beyond the existing failure logs, and SHALL state the decision and the reason.
6. THE Resilience_ADR SHALL record the all-providers-failed response, HTTP 503 with the Problem_Body of Requirement 1, with the alternatives of keeping HTTP 200 and of using HTTP 502, and the reasons for the choice.
7. THE Resilience_ADR SHALL state for each decision the conditions under which it should be revisited.
8. THE Resilience_ADR SHALL state that the findings of the Integration_Tests support the decisions, and SHALL name the scenarios of Requirement 4 that provide the evidence.
9. THE Resilience_ADR SHALL be consistent with ADR 0005, and ADR 0005 SHALL be updated so that its text no longer says that spec 010 still has to define total-failure behaviour.

### Requirement 6: Documentation

**User Story:** As the author, I want the deliverable documentation to describe the final resilience behaviour, so that the submission stays accurate.

#### Acceptance Criteria

1. WHEN the spec is complete, THE `SOLUTION.md` API section SHALL describe the Unavailable_Response, with an example body, and SHALL state when HTTP 200 and HTTP 503 are used.
2. WHEN the spec is complete, THE `SOLUTION.md` SHALL contain a resilience and failure handling section that describes what specs 003, 004 and 010 together deliver: the shared deadline, partial results, provider statuses, failure logging, the Unavailable_Response, and the decisions of the Resilience_ADR.
3. WHEN the spec is complete, THE `SOLUTION.md` Assumptions and trade-offs section SHALL record that retries, a circuit breaker and metrics are not implemented, with the reason and a link to the Resilience_ADR.
4. WHEN the spec is complete, THE `README.md` SHALL state how to run the Integration_Tests and what they need.
5. WHEN the spec is complete, THE `docs/AI_WORKFLOW.md` SHALL contain an entry for this spec recording prompts, agents and steering used, AI mistakes and corrections, and verification.
