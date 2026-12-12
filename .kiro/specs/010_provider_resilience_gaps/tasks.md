# Implementation Plan: Provider resilience gaps

## Overview

Close the three resilience gaps left by specs 003, 004 and 009 in small steps: the domain rule first, then the 503 response in the web adapter, then the integration tests against the real faulty mocks, then the ADR and documentation. `SearchFlights` is not changed, so the spec 003 use case tests stay green throughout. All code is Java 25 in the `backend` module, with tests as seeded JUnit 5 parameterised cases, as in the existing property tests. No new dependency is added.

## Tasks

- [x] 1. Add the total-failure rule to the domain
  - [x] 1.1 Add `isTotalFailure()` to `AggregatedResult`
    - Returns true when no outcome has the status `SUCCESS`. Uses only domain types.
    - Leave `SearchFlights` unchanged.
    - _Requirements: 1.1, 2.1, 2.2, 2.3, 2.7_
  - [x] 1.2 Write property test for the total-failure rule
    - **Property 1: A search is a total failure exactly when no provider succeeded**
    - Generate outcome lists with any mix of statuses and elapsed times, and itineraries that may be empty.
    - **Validates: Requirements 1.1, 2.1, 2.2, 2.3**

- [x] 2. Answer 503 when every provider fails
  - [x] 2.1 Add the exception, the handler method and the controller check
    - Create the package-private `AllProvidersUnavailableException` in `com.ota.infrastructure.web`, carrying the search and the outcomes and no message built from provider data.
    - In `ItinerariesController.search`, throw it when `result.isTotalFailure()`.
    - In `ItinerariesExceptionHandler`, map it to a `ProblemDetail` with status 503, title `All providers unavailable`, the fixed detail, `code` `ALL_PROVIDERS_UNAVAILABLE` and a `providers` list built with `ProviderStatusDto.from` in outcome order.
    - Log one WARNING entry with the sanitised search parameters and the provider statuses, without a stack trace.
    - _Requirements: 1.1, 1.2, 1.3, 1.4, 1.5, 1.6, 1.7_
  - [x] 2.2 Write property test for the Unavailable_Response
    - **Property 2: The Unavailable_Response is fixed in shape and mirrors the outcomes**
    - Call the handler method with generated all-non-success outcome lists and check status, code, title, detail, absence of `offers` and the `providers` entries and order.
    - **Validates: Requirements 1.3, 1.4, 1.5, 1.6**
  - [x] 2.3 Write MockMvc example tests for the endpoint contract
    - A total failure answers 503 with `application/problem+json` and the log entry of Requirement 1.7.
    - `SEARCH_UNAVAILABLE` (interrupt) stays 503 with no `providers` member, and is distinct from `ALL_PROVIDERS_UNAVAILABLE`.
    - 400 `INVALID_REQUEST` and 500 `INTERNAL_ERROR` keep their shapes, and a 400 does not query any provider.
    - One failed and one successful provider answers 200, and a success with no offers answers 200 with an empty `offers` array.
    - _Requirements: 1.2, 1.7, 2.1, 2.2, 2.4, 2.5, 2.6_
  - [x] 2.4 Update existing tests that assert 200 on a total failure
    - Find the spec 004 API tests that expect HTTP 200 when every provider fails and change them to expect the Unavailable_Response. Leave the spec 003 use case tests untouched.
    - Run the full backend suite and confirm it passes.
    - _Requirements: 2.7, 4.11_

- [x] 3. Checkpoint: backend behaviour
  - Run the backend tests. Ensure all tests pass and ask the user if questions arise.

- [x] 4. Prove the resilience against the faulty mocks
  - [x] 4.1 Add the mock fleet fixture
    - Create `MockBehaviour` (`HEALTHY`, `FAILING`, `SLOW`) and `MockFleet` in the backend test sources. The fleet starts one mock jar process per provider and behaviour (nine in total) in parallel, with `MOCK_SEED` equal in all of them, a start date and day count that cover the search date, small daily volumes, and `MOCK_FAILURE_PERCENT` of 0 or 100 with fixed latencies only.
    - Locate the jar with the system property `mock.jar`, defaulting to the single `mock/target/*.jar` that is not `*.original`. Wait for `/health` on each process and stop all processes when the test class ends.
    - Skip through a JUnit assumption with the reason when the jar is missing or a process does not become healthy in time.
    - _Requirements: 4.1, 4.2, 4.9_
  - [x] 4.2 Add the scenario backend helper
    - Create `ScenarioBackend`, which starts the real application with `SpringApplicationBuilder(OtaApplication.class)` on a random port, with `providers.*-base-url` pointing at the chosen mocks and `search.provider-timeout` of `PT1S`, and closes it after the scenario.
    - Expose a call that returns the status, headers, body and the elapsed time measured around the request.
    - _Requirements: 3.1, 4.1, 4.10_
  - [x] 4.3 Write the resilience scenario tests
    - Healthy baseline: 200, `SUCCESS` for each provider, offers present (also confirms the fixture route).
    - Beta failing: 200, offers from Alpha and Gamma only, Beta `FAILED`.
    - Gamma slow: 200, offers from Alpha and Beta only, Gamma `TIMED_OUT`, response within the Provider_Timeout plus the 1,000 ms Timing_Margin.
    - All failing: the Unavailable_Response with every provider `FAILED`.
    - All slow: the Unavailable_Response with every provider `TIMED_OUT`, within the Provider_Timeout plus the Timing_Margin.
    - One failing and two slow: the Unavailable_Response with one `FAILED` and two `TIMED_OUT`.
    - Check that no response body contains a stack trace marker or a provider URL.
    - Assert time only in the scenarios that are about time.
    - _Requirements: 1.5, 3.1, 3.2, 3.3, 3.4, 4.3, 4.4, 4.5, 4.6, 4.7, 4.8_

- [x] 5. Checkpoint: integration evidence
  - Build the mock jar with `mvn -f mock/pom.xml package -DskipTests`, run the backend suite, and confirm the scenarios run and pass. Run the suite again without the jar and confirm the scenario class is skipped with a reason. Ensure all tests pass and ask the user if questions arise.

- [x] 6. Record the decisions and update the documentation
  - [x] 6.1 Write ADR 0008 and update ADR 0005 and the index
    - Create `docs/adr/0008-provider-resilience-policy.md` from the template, covering the baseline timeout model, retries, circuit breaking, metrics and the all-providers-failed response, each with options, decision, reasons and revisit conditions, and naming the integration scenarios as evidence.
    - Add the row to `docs/adr/README.md`.
    - Update ADR 0005 so it no longer says that spec 010 still has to define total-failure behaviour, and point it to ADR 0008.
    - Check the expected decisions in the design against the evidence from task 4 and record the actual outcome.
    - _Requirements: 5.1, 5.2, 5.3, 5.4, 5.5, 5.6, 5.7, 5.8, 5.9_
  - [x] 6.2 Update `SOLUTION.md`
    - API section: the Unavailable_Response with an example body and when 200 and 503 apply.
    - Add a resilience and failure handling section describing what specs 003, 004 and 010 together deliver.
    - Assumptions and trade-offs: retries, circuit breaker and metrics are not implemented, with the reason and a link to ADR 0008.
    - _Requirements: 6.1, 6.2, 6.3_
  - [x] 6.3 Update `README.md`
    - State how to run the integration tests, what they need (the built mock jar) and that they are skipped without it.
    - _Requirements: 6.4_
  - [x] 6.4 Add the `docs/AI_WORKFLOW.md` entry
    - Record prompts, agents and steering used, what the AI got wrong and how it was corrected, and how the output was verified.
    - _Requirements: 6.5_

- [x] 7. Final checkpoint
  - Run the backend and mock test suites and the compose stack once with the test preset, and confirm a search with all providers failing answers 503. Ensure all tests pass and ask the user if questions arise.

## Notes

- Property tests use seeded JUnit 5 parameterised cases (150 per property), matching the existing backend tests. No new test library is added.
- The integration tests are the only tests that use real time, and only the slow scenarios assert on it.
- Commit messages use the `010` prefix.

## Task Dependency Graph

```json
{
  "waves": [
    { "id": 0, "tasks": ["1.1", "4.1"] },
    { "id": 1, "tasks": ["1.2", "2.1", "4.2"] },
    { "id": 2, "tasks": ["2.2", "2.3", "2.4", "4.3"] },
    { "id": 3, "tasks": ["3", "5"] },
    { "id": 4, "tasks": ["6.1", "6.2", "6.3"] },
    { "id": 5, "tasks": ["6.4"] },
    { "id": 6, "tasks": ["7"] }
  ]
}
```
