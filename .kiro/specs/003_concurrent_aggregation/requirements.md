# Requirements Document

## Introduction

Spec 003 adds the first search use case of the OTA backend. One search queries all configured flight providers at the same time and returns the combined offers, each labelled with the provider that supplied it. The use case depends only on the `FlightProvider` port from spec 002, so it can be tested with fake providers and without HTTP.

The roadmap leaves the concurrency model open. This spec therefore also requires an evidence-based assessment of the two main candidates, `CompletableFuture` on a bounded platform-thread pool and virtual threads (one per provider call), before one is adopted. The assessment is recorded in an ADR. Structured concurrency is evaluated only as far as its status on Java 25 allows.

A failing or slow provider must not affect the user experience. When one or two providers fail or time out, the search returns the offers of the healthy providers and logs the failure. This basic graceful degradation is part of this spec. Spec 010 builds on it with retries, circuit breaking, metrics and the API error contract.

Out of scope: retries, circuit breaking and metrics (spec 010), deduplication (spec 006), markup and cheapest selection (spec 007), validation (spec 008), HTTP exposure and error mapping (spec 004), caching and persistence.

## Glossary

- **OTA**: Online Travel Agency, the system being built.
- **Aggregation_Service**: The domain use case (`SearchFlights`) that queries all providers concurrently and returns the combined offers.
- **FlightProvider**: The domain port from spec 002 that searches one external provider and returns its offers.
- **ProviderOffer**: The domain record of one itinerary offered by one provider, including its `ProviderId`.
- **FlightSearch**: The domain record with origin, destination and departure date.
- **AggregatedResult**: The value returned by the Aggregation_Service: the offers from all healthy providers, each carrying its provider label, plus one ProviderOutcome per provider.
- **ProviderOutcome**: The result of one provider call for one search: SUCCESS, FAILED or TIMED_OUT.
- **Provider_Timeout**: The configurable maximum time the Aggregation_Service waits for one FlightProvider call.
- **Healthy_Provider**: A FlightProvider whose call completed with SUCCESS in the search.
- **Concurrency_Mechanism**: The technique used to run provider calls in parallel, for example `CompletableFuture` on a bounded pool or virtual threads.
- **Concurrency_ADR**: The architecture decision record in `docs/adr/` that compares the candidate Concurrency_Mechanisms and records the decision.
- **Concurrency_Spike**: A small, reproducible comparison of the candidate Concurrency_Mechanisms under the same workload.
- **Composition_Root**: The place in infrastructure where concrete implementations and executors are wired.
- **Fake_Provider**: A test implementation of FlightProvider with controllable delay, result and failure.

## Requirements

### Requirement 1: Concurrent provider querying

**User Story:** As a traveller, I want all providers queried at the same time, so that a search takes about as long as the slowest provider rather than the sum of all of them.

#### Acceptance Criteria

1. WHEN a search is executed, THE Aggregation_Service SHALL invoke every configured FlightProvider with the same FlightSearch.
2. WHEN a search is executed, THE Aggregation_Service SHALL start all FlightProvider calls before waiting for any of them to complete.
3. WHEN three Fake_Providers each take one second, THE Aggregation_Service SHALL complete the search in less than two seconds.
4. WHEN a search is executed, THE Aggregation_Service SHALL wait for all FlightProvider calls to complete before returning the AggregatedResult.
5. THE Aggregation_Service SHALL invoke each configured FlightProvider exactly once per search.

### Requirement 2: Combined result with provenance

**User Story:** As a traveller, I want the offers from all providers combined and labelled, so that I can see where each offer comes from.

#### Acceptance Criteria

1. WHEN all FlightProviders respond, THE Aggregation_Service SHALL return an AggregatedResult containing every ProviderOffer returned by every FlightProvider.
2. THE Aggregation_Service SHALL preserve the ProviderId of each ProviderOffer in the AggregatedResult.
3. THE Aggregation_Service SHALL NOT remove, merge or reorder-by-price any ProviderOffer.
4. WHEN a search is repeated with the same Fake_Provider data, THE Aggregation_Service SHALL return the offers in the same order, grouped by provider in the order the providers are configured.
5. WHEN a FlightProvider returns no offers, THE Aggregation_Service SHALL include no offers for that provider and SHALL still return the offers of the other providers.
6. WHEN every FlightProvider returns no offers, THE Aggregation_Service SHALL return an AggregatedResult with no offers.
7. THE Aggregation_Service SHALL include in the AggregatedResult one ProviderOutcome for each configured FlightProvider.

### Requirement 3: Graceful degradation on provider failure

**User Story:** As a traveller, I want a failing or slow provider to be ignored, so that I still get the results of the working providers without noticing the problem.

#### Acceptance Criteria

1. IF a FlightProvider throws a ProviderCommunicationException or ProviderParsingException, THEN THE Aggregation_Service SHALL exclude that provider from the offers and SHALL NOT fail the search.
2. IF a FlightProvider throws an unexpected runtime exception, THEN THE Aggregation_Service SHALL treat it as a failure of that provider only and SHALL NOT fail the search.
3. IF one or two FlightProviders fail, THEN THE Aggregation_Service SHALL return the offers of the Healthy_Providers.
4. IF a FlightProvider does not respond within the Provider_Timeout, THEN THE Aggregation_Service SHALL stop waiting for it, cancel its call, mark it TIMED_OUT and return the offers of the other providers.
5. WHEN a FlightProvider fails, THE Aggregation_Service SHALL record FAILED as its ProviderOutcome.
6. WHEN a FlightProvider fails or times out, THE Aggregation_Service SHALL write a log entry containing the ProviderId, the outcome, the elapsed time and the cause.
7. THE Aggregation_Service SHALL NOT include the failure cause or stack trace in the AggregatedResult.
8. IF every FlightProvider fails or times out, THEN THE Aggregation_Service SHALL return an AggregatedResult with no offers and a non-SUCCESS ProviderOutcome for every provider, and SHALL NOT throw.
9. IF the calling thread is interrupted while waiting, THEN THE Aggregation_Service SHALL stop waiting, cancel the in-flight provider calls, preserve the interrupt status and propagate the interruption instead of returning a partial result.

### Requirement 4: Bounded search time

**User Story:** As a traveller, I want the search to answer within a predictable time, so that one slow provider never makes me wait.

#### Acceptance Criteria

1. THE Composition_Root SHALL configure the Provider_Timeout from application properties with a documented default.
2. WHEN a FlightProvider takes longer than the Provider_Timeout, THE Aggregation_Service SHALL return within the Provider_Timeout plus a small margin.
3. WHEN one Fake_Provider takes longer than the Provider_Timeout and the others respond quickly, THE Aggregation_Service SHALL return the offers of the others after approximately the Provider_Timeout.
4. WHEN all FlightProviders respond before the Provider_Timeout, THE Aggregation_Service SHALL return as soon as the slowest one completes.
5. IF the Provider_Timeout is not a positive duration, THEN THE Composition_Root SHALL fail application startup with a clear message.

### Requirement 5: Domain independence and testability

**User Story:** As a developer, I want the use case free of frameworks and network code, so that the architecture rules hold and tests run fast.

#### Acceptance Criteria

1. THE Aggregation_Service SHALL depend only on the FlightProvider port and domain types, and SHALL NOT import infrastructure, Spring or HTTP client types.
2. THE Composition_Root SHALL construct the Aggregation_Service with the configured list of FlightProviders and any executor it needs.
3. WHEN the Aggregation_Service is tested with Fake_Providers, THE test SHALL run without any HTTP server or Spring context.
4. THE architecture test SHALL fail IF a class in the domain package depends on a class in the infrastructure package.
5. WHERE the Concurrency_Mechanism needs an executor, THE Composition_Root SHALL own its creation and shutdown.

### Requirement 6: Concurrency model assessment

**User Story:** As the author, I want an evidence-based choice between `CompletableFuture` and virtual threads, so that the decision can be defended in the interview.

#### Acceptance Criteria

1. THE Concurrency_ADR SHALL list the candidate Concurrency_Mechanisms: `CompletableFuture` on a bounded platform-thread pool, virtual threads with a per-task executor, and structured concurrency.
2. THE Concurrency_ADR SHALL state whether structured concurrency is final or preview on Java 25, based on verification and not on assumption.
3. THE Concurrency_ADR SHALL compare the candidates on readability, error isolation per provider, per-call timeouts, cancellation, interrupt handling, blocking-I/O suitability, thread-pool sizing and tuning, observability (thread names, stack traces) and testability.
4. THE Concurrency_ADR SHALL record the rejected alternatives and the reason for each rejection.
5. WHEN the Concurrency_Spike is run, THE Concurrency_Spike SHALL execute the same workload against each viable candidate and report wall-clock time for 3 providers with fixed delays and for many concurrent searches.
6. THE Concurrency_ADR SHALL include the Concurrency_Spike results and state what they do and do not prove.
7. THE Concurrency_ADR SHALL state the chosen Concurrency_Mechanism and the conditions under which the decision should be revisited.
8. IF a candidate cannot meet requirements 1 to 4 of this spec, THEN THE Concurrency_ADR SHALL mark it as rejected.

### Requirement 7: Behaviour under load

**User Story:** As an operator, I want concurrent searches not to exhaust threads, so that the backend stays responsive when many users search at once.

#### Acceptance Criteria

1. WHILE many searches run at the same time, THE Aggregation_Service SHALL keep the number of platform threads used for provider calls bounded or independent of the number of searches.
2. WHEN 100 searches run concurrently against Fake_Providers that each take 200 milliseconds, THE Aggregation_Service SHALL complete all of them without errors.
3. THE Aggregation_Service SHALL NOT share mutable state between searches.

### Requirement 8: Integration with the real adapters

**User Story:** As a developer, I want proof that the use case works against the real mock providers, so that the aggregation flow is demonstrably end to end.

#### Acceptance Criteria

1. WHEN the three mock providers are running and a search for a known route is executed, THE Aggregation_Service SHALL return offers labelled with each of the three ProviderIds.
2. WHEN the three mock providers are not running, THE integration test SHALL be skipped or excluded from the default unit-test run and SHALL be runnable on demand.
3. WHEN the application context starts, THE Composition_Root SHALL provide the Aggregation_Service as a bean wired with the three configured FlightProviders.

### Requirement 9: Documentation

**User Story:** As the author, I want the implementation documented as the work is done, so that the deliverable and the AI usage log are never reconstructed at the end.

#### Acceptance Criteria

1. WHEN the spec is complete, THE `SOLUTION.md` SHALL contain a first version of the real-time aggregation flow with a sequence diagram.
2. WHEN the spec is complete, THE `docs/AI_WORKFLOW.md` SHALL contain an entry for this spec recording prompts, agents and steering used, AI mistakes and corrections, and verification.
3. WHEN the spec is complete, THE `docs/adr/` index SHALL list the Concurrency_ADR.
