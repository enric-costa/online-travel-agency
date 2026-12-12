# Requirements Document

## Introduction

Spec 009 makes the mock providers behave like unreliable GDS systems. Each Mock_Provider can add an artificial delay to its search responses and can answer a configurable share of them with HTTP 500. Both behaviours are configured per container through environment variables and are reproducible from a seed. With no configuration the mocks behave exactly as before: no delay and no failures.

This spec only adds the fault source. The backend does not yet cope with slow or failing providers; that is spec 010 (`010_provider_resilience`). Until then, enabling the faults makes the backend search slow or fail, which is expected and is what spec 010 exists to fix. The compose stack therefore keeps the faults off by default and offers two presets: a demo preset with realistic latency and failures, and a test preset with no latency and deterministic failures.

Reproducibility under concurrency is a design risk named in the roadmap. This spec defines the guarantee precisely: requests are numbered in the order the Mock_Provider receives them, and the Fault_Decision for a request is a pure function of the Fault_Seed and that Request_Number. Which concurrent request receives which number depends on arrival order and is not guaranteed.

Out of scope: backend resilience logic (spec 010); failure types other than HTTP 500 and added latency (for example malformed payloads or dropped connections); faults on the health endpoint; faults that depend on the route, date or provider format; any change to the catalogue or the response payloads.

## Glossary

- **Mock_Provider**: One running instance of the mock provider service (Alpha, Beta or Gamma), each in its own container.
- **Search_Endpoint**: The Mock_Provider endpoint `GET /itineraries` that returns offers for an origin, destination and date.
- **Health_Endpoint**: The Mock_Provider endpoint `GET /health`.
- **Fault_Settings**: The four environment variables `MOCK_MIN_LATENCY_MS`, `MOCK_MAX_LATENCY_MS`, `MOCK_FAILURE_PERCENT` and `MOCK_FAULT_SEED`.
- **Latency_Range**: The inclusive range of whole milliseconds from `MOCK_MIN_LATENCY_MS` to `MOCK_MAX_LATENCY_MS`.
- **Failure_Percent**: The value of `MOCK_FAILURE_PERCENT`, a number from 0 to 100 that sets the target share of Search_Endpoint requests answered with HTTP 500.
- **Fault_Seed**: The value of `MOCK_FAULT_SEED`, an integer that fixes the Fault_Decision sequence. It is separate from `MOCK_SEED`, which fixes the catalogue.
- **Request_Number**: The position of a Search_Endpoint request in the order the Mock_Provider received it, starting at 1 after startup.
- **Fault_Decision**: The pair of a delay (in milliseconds) and an outcome (success or HTTP 500) assigned to one Search_Endpoint request.
- **Fault_Injector**: The component of the Mock_Provider that computes the Fault_Decision for each Search_Endpoint request and applies it.
- **Latency_Cap**: The highest accepted value of `MOCK_MAX_LATENCY_MS`, 60,000 ms.
- **Demo_Preset**: The compose preset with realistic latency (100 to 5000 ms) and a non-zero Failure_Percent, for demonstrations.
- **Test_Preset**: The compose preset with zero latency and a fixed non-zero Failure_Percent with fixed Fault_Seeds, for repeatable tests.
- **Compose_Stack**: The full system started with `docker compose up --build`.

## Requirements

### Requirement 1: Fault configuration

**User Story:** As a developer, I want to configure latency and failures per mock container through environment variables, so that each provider can have its own behaviour.

#### Acceptance Criteria

1. THE Mock_Provider SHALL read the Latency_Range minimum from `MOCK_MIN_LATENCY_MS`, the maximum from `MOCK_MAX_LATENCY_MS`, the Failure_Percent from `MOCK_FAILURE_PERCENT` and the Fault_Seed from `MOCK_FAULT_SEED`.
2. WHERE a Fault_Setting is missing or blank, THE Mock_Provider SHALL use its default: 0 for `MOCK_MIN_LATENCY_MS`, 0 for `MOCK_MAX_LATENCY_MS`, 0 for `MOCK_FAILURE_PERCENT` and 42 for `MOCK_FAULT_SEED`.
3. IF `MOCK_MIN_LATENCY_MS` or `MOCK_MAX_LATENCY_MS` is not an integer, THEN THE Mock_Provider SHALL fail to start with a message that names the variable and its value.
4. IF `MOCK_MIN_LATENCY_MS` is less than 0, THEN THE Mock_Provider SHALL fail to start with a message that names the variable and its value.
5. IF `MOCK_MAX_LATENCY_MS` is less than `MOCK_MIN_LATENCY_MS`, THEN THE Mock_Provider SHALL fail to start with a message that names both variables and their values.
6. IF `MOCK_MAX_LATENCY_MS` is greater than the Latency_Cap, THEN THE Mock_Provider SHALL fail to start with a message that names the variable and the Latency_Cap.
7. IF `MOCK_FAILURE_PERCENT` is not a number, is less than 0 or is greater than 100, THEN THE Mock_Provider SHALL fail to start with a message that names the variable, its value and the accepted range 0 to 100.
8. IF `MOCK_FAULT_SEED` is not an integer, THEN THE Mock_Provider SHALL fail to start with a message that names the variable and its value.
9. THE Mock_Provider SHALL accept surrounding whitespace in Fault_Setting values, as it does for the existing `MOCK_` variables.
10. THE Mock_Provider SHALL accept `MOCK_FAILURE_PERCENT` with a decimal part, so that rates below 1% can be configured.

### Requirement 2: Latency

**User Story:** As a developer, I want each search response delayed by a random amount within a configured range, so that I can reproduce slow providers.

#### Acceptance Criteria

1. WHEN the Search_Endpoint receives a request, THE Fault_Injector SHALL delay the response by a number of milliseconds inside the Latency_Range, both ends inclusive.
2. WHEN `MOCK_MIN_LATENCY_MS` equals `MOCK_MAX_LATENCY_MS`, THE Fault_Injector SHALL delay every response by exactly that many milliseconds.
3. THE Fault_Injector SHALL NOT answer a request before its delay has elapsed.
4. WHILE the delay of one request is elapsing, THE Mock_Provider SHALL continue to accept and serve other requests, so that concurrent requests are delayed independently and not one after another.
5. THE Fault_Injector SHALL apply the delay to responses with HTTP 500 as well as to successful responses.
6. WHEN the Search_Endpoint rejects a request as malformed with HTTP 400, THE Mock_Provider SHALL answer without a delay and without consuming a Request_Number.
7. THE Mock_Provider SHALL NOT apply a delay to the Health_Endpoint.

### Requirement 3: Failures

**User Story:** As a developer, I want a configured share of search requests to fail with HTTP 500, so that I can reproduce unreliable providers.

#### Acceptance Criteria

1. WHEN the Fault_Decision of a request is a failure, THE Mock_Provider SHALL answer the request with HTTP status 500 and no offers.
2. WHEN the Fault_Decision of a request is a success, THE Mock_Provider SHALL answer with the same response it gave before this spec.
3. WHEN the Failure_Percent is 0, THE Fault_Injector SHALL make every request a success.
4. WHEN the Failure_Percent is 100, THE Fault_Injector SHALL make every request a failure.
5. THE Fault_Injector SHALL choose the failing requests so that, over a long sequence of requests, the share of failures approaches the Failure_Percent.
6. THE Mock_Provider SHALL NOT answer the Health_Endpoint with HTTP 500 because of the Failure_Percent.
7. THE Mock_Provider SHALL answer an HTTP 500 with a short plain-text body that identifies it as a simulated failure.

### Requirement 4: Reproducibility

**User Story:** As a developer, I want the same fault behaviour on every run with the same seed, so that tests and demonstrations can be repeated.

#### Acceptance Criteria

1. THE Fault_Injector SHALL compute the Fault_Decision of a request from the Fault_Seed and the Request_Number only.
2. WHEN two Mock_Providers start with the same Fault_Settings and receive the same number of requests, THE Fault_Injectors SHALL assign the same multiset of Fault_Decisions to those requests.
3. WHEN two Mock_Providers start with the same Fault_Settings and receive the same sequence of requests one after another, THE Mock_Providers SHALL fail exactly the same requests and apply the same delays.
4. WHEN requests arrive concurrently, THE Fault_Injector SHALL assign Request_Numbers without gaps or duplicates.
5. THE Fault_Injector SHALL NOT read the clock, the request parameters, the route or any state other than the Fault_Settings and the Request_Number to compute a Fault_Decision.
6. WHEN the Fault_Seed differs between two Mock_Providers, THE Fault_Injectors SHALL be allowed to assign different Fault_Decisions to the same Request_Number.
7. THE Fault_Settings SHALL NOT change the Flight_Catalogue or the offers a Mock_Provider returns for a request that succeeds.

### Requirement 5: Defaults and compatibility

**User Story:** As a developer, I want the mocks to behave as before unless I turn faults on, so that existing tests and the current demo keep working.

#### Acceptance Criteria

1. WHEN no Fault_Setting is configured, THE Mock_Provider SHALL add no delay and produce no HTTP 500 on the Search_Endpoint.
2. WHEN the default test runs of the mock and backend modules complete, THE existing tests SHALL continue to pass.
3. THE Compose_Stack SHALL start with no latency and no failures unless a preset is selected explicitly.

### Requirement 6: Compose presets

**User Story:** As a reviewer, I want ready-made presets, so that I can start the stack in demo or test mode with one command.

#### Acceptance Criteria

1. THE Compose_Stack SHALL let each of the three mocks receive its own Fault_Settings.
2. THE repository SHALL provide a Demo_Preset with a Latency_Range inside 100 to 5000 ms, a Failure_Percent greater than 0 and a different Fault_Seed for each of the three mocks.
3. THE repository SHALL provide a Test_Preset with `MOCK_MIN_LATENCY_MS` and `MOCK_MAX_LATENCY_MS` of 0, a Failure_Percent greater than 0 and fixed Fault_Seeds.
4. WHEN a preset is selected, THE Compose_Stack SHALL pass its values to the three mocks without editing `docker-compose.yml`.
5. WHEN no preset is selected, THE Compose_Stack SHALL start with the faults off.
6. WHEN the Demo_Preset is selected, THE Compose_Stack SHALL still start, and the mocks SHALL pass their healthchecks.

### Requirement 7: Observability

**User Story:** As a developer, I want to see which requests were delayed or failed, so that I can check the behaviour against what I configured.

#### Acceptance Criteria

1. WHEN the Mock_Provider starts, THE Mock_Provider SHALL log the effective Fault_Settings once.
2. WHEN the Fault_Injector applies a Fault_Decision, THE Mock_Provider SHALL log the Request_Number, the delay and the outcome at debug level.

### Requirement 8: Testing

**User Story:** As the author, I want the fault behaviour proven by tests, so that later resilience specs can rely on it.

#### Acceptance Criteria

1. THE mock tests SHALL cover configuration parsing: all defaults, each variable missing, blank, non-numeric, negative, minimum above maximum, maximum above the Latency_Cap, failure percent outside 0 to 100, decimal failure percent and whitespace.
2. THE mock tests SHALL verify by property that, for generated seeds and Latency_Ranges within the Latency_Cap, the delay of every Fault_Decision lies inside the Latency_Range.
3. THE mock tests SHALL verify by property that the Fault_Decision of a Request_Number is identical when computed twice from the same Fault_Settings, and that the sequence does not depend on the number of calls made in other instances.
4. THE mock tests SHALL verify that, with a Failure_Percent of 30 and a fixed Fault_Seed, a sequence of 10,000 Request_Numbers yields a failure share close to 30%, and that the same sequence repeated yields the same failing Request_Numbers.
5. THE mock tests SHALL verify that a Failure_Percent of 0 yields no failure and a Failure_Percent of 100 yields only failures.
6. THE mock tests SHALL verify at the HTTP level that a failing request answers HTTP 500, a succeeding request answers its usual response, the Health_Endpoint is never delayed or failed, and an invalid parameter still answers HTTP 400.
7. THE mock tests SHALL verify that, with a Latency_Range of 200 to 800 ms, 100 calls each take at least 200 ms and not more than 800 ms plus a documented tolerance.
8. THE mock tests SHALL verify that concurrent requests are delayed in parallel, so that N concurrent requests with a fixed delay of D ms complete in about D ms and not N times D ms.
9. THE mock tests SHALL verify that concurrent requests are assigned Request_Numbers without gaps or duplicates.
10. THE mock tests SHALL use a fake sleeper or a controllable clock wherever the check is about the delay value and not about real time, so that the default test run stays fast.

### Requirement 9: Documentation

**User Story:** As the author, I want the fault settings and the reproducibility guarantee documented, so that the deliverable stays accurate and spec 010 can build on it.

#### Acceptance Criteria

1. WHEN the spec is complete, THE `SOLUTION.md` mock section SHALL contain a table of the Fault_Settings with their defaults, ranges and meaning.
2. WHEN the spec is complete, THE `SOLUTION.md` SHALL state the reproducibility guarantee (the Fault_Decision depends only on the Fault_Seed and the Request_Number), that the assignment of Request_Numbers to concurrent requests is not guaranteed, and that failures are not tied to a route or date.
3. WHEN the spec is complete, THE `SOLUTION.md` Assumptions and trade-offs section SHALL record the Latency_Cap and its reason, the separate Fault_Seed, that only HTTP 500 and latency are simulated, and that the backend is not yet resilient (spec 010).
4. WHEN the spec is complete, THE `README.md` SHALL describe how to start the Compose_Stack with the Demo_Preset and with the Test_Preset.
5. WHEN the spec is complete, THE `docs/AI_WORKFLOW.md` SHALL contain an entry for this spec recording prompts, agents and steering used, AI mistakes and corrections, and verification.
