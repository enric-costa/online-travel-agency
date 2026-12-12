# Implementation Plan: Mock latency and failures

## Overview

Add a fault source to the mock provider in small steps: the pure domain policy first, then configuration, then the injector, then the controller wiring, then the compose presets and documentation. Each step leaves the mock building and its tests passing, and with no configuration the mock behaves exactly as before. All code is Java 25 in the `mock` module, with tests as seeded JUnit 5 parameterised cases, as in the existing property tests.

## Tasks

- [x] 1. Add the fault policy to the domain
  - [x] 1.1 Create `FaultDecision` and `FaultPolicy` in `com.ota.mock.domain`
    - `FaultDecision(long delayMillis, boolean failure)`.
    - `FaultPolicy(minLatencyMillis, maxLatencyMillis, BigDecimal failurePercent, long seed)` with `MAX_LATENCY_MILLIS = 60_000`, `OFF`, constructor validation, and a pure `decide(long requestNumber)` that draws the delay and then the failure from a `SplittableRandom` seeded with a SplitMix64 style mix of the seed and the request number.
    - No Spring, clock or environment access in the domain.
    - _Requirements: 2.1, 2.2, 3.3, 3.4, 3.5, 4.1, 4.5_
  - [x] 1.2 Write property test for the delay range
    - **Property 3: The delay lies inside the latency range**
    - **Validates: Requirements 2.1, 2.2**
  - [x] 1.3 Write property test for decision determinism
    - **Property 4: The decision depends only on the seed and the request number**
    - **Validates: Requirements 4.1, 4.3**
  - [x] 1.4 Write property test for the failure share
    - **Property 5: The failure share approaches the failure percent**
    - Include the edge cases of 0 percent and 100 percent.
    - **Validates: Requirements 3.3, 3.4, 3.5**

- [x] 2. Add the fault settings to the configuration
  - [x] 2.1 Extend `MockProperties`, `application.yml` and `MockConfiguration`
    - Add `minLatencyMs`, `maxLatencyMs`, `failurePercent` and `faultSeed`, with the `MOCK_MIN_LATENCY_MS`, `MOCK_MAX_LATENCY_MS`, `MOCK_FAILURE_PERCENT` and `MOCK_FAULT_SEED` mappings.
    - Add `parseFaultPolicy(...)` with the check order and messages from the design, defaults for blank values, whitespace tolerance and decimal percents.
    - Add the `FaultPolicy` bean and log the effective settings once at startup.
    - _Requirements: 1.1, 1.2, 1.3, 1.4, 1.5, 1.6, 1.7, 1.8, 1.9, 1.10, 7.1_
  - [x] 2.2 Write property test for settings acceptance
    - **Property 1: Only well-formed fault settings are accepted**
    - **Validates: Requirements 1.3, 1.4, 1.5, 1.6, 1.7, 1.8, 1.10**
  - [x] 2.3 Write property test for whitespace tolerance
    - **Property 2: Whitespace around setting values does not change the result**
    - **Validates: Requirements 1.9**
  - [x] 2.4 Write example tests for configuration
    - All defaults, each variable missing or blank, a lone maximum, a lone minimum above the default maximum, `0.5` as a decimal percent, and the startup log line.
    - _Requirements: 1.1, 1.2, 1.10, 5.1, 7.1, 8.1_

- [x] 3. Add the fault injector
  - [x] 3.1 Create `Sleeper` and `FaultInjector` in `com.ota.mock.infrastructure`
    - `FaultInjector.next()` takes a gap-free request number from an `AtomicLong`, asks the policy for the decision, logs number, delay and outcome at debug level, sleeps through the `Sleeper` and returns the decision.
    - Restore the interrupt flag and throw an unchecked exception when the sleep is interrupted.
    - Add the `FaultInjector` bean in `MockConfiguration` with a `Thread::sleep` sleeper.
    - _Requirements: 2.3, 2.4, 2.5, 4.4, 7.2_
  - [x] 3.2 Write property test for concurrent numbering
    - **Property 6: Concurrent requests receive exactly the decisions of numbers 1 to N**
    - Use a recording sleeper and a thread pool.
    - **Validates: Requirements 4.2, 4.4**
  - [x] 3.3 Write timing tests with the real sleeper
    - With a 200 to 800 ms policy, 100 injector calls each take at least the decided delay and at most the maximum plus a documented tolerance.
    - N concurrent calls with a fixed delay D complete in about D, not N times D.
    - Assert that the debug decision log line is written.
    - _Requirements: 2.3, 2.4, 7.2, 8.7, 8.8_

- [x] 4. Wire the faults into the search endpoint
  - [x] 4.1 Call the injector from `SearchController` after parameter validation
    - On a failure decision answer HTTP 500 with the plain-text body `simulated provider failure`. On success keep the existing path unchanged.
    - Leave `HealthController` untouched.
    - _Requirements: 2.5, 2.6, 2.7, 3.1, 3.2, 3.6, 3.7, 4.7_
  - [x] 4.2 Write endpoint tests with a recording sleeper
    - A 100 percent policy answers 500 with the simulated body and records the delay.
    - A 0 percent policy returns exactly the body the mock returned before this spec.
    - Invalid parameters answer 400, record no sleep and take no request number.
    - `/health` records no sleep and answers 200 under a 100 percent policy.
    - With no settings, many requests record no delay and never fail.
    - _Requirements: 2.5, 2.6, 2.7, 3.1, 3.2, 3.6, 3.7, 4.7, 5.1, 8.6_
  - [x] 4.3 Run the existing mock test suite unchanged
    - Fix any test that breaks because of the new bean wiring, without weakening it.
    - _Requirements: 5.2_

- [x] 5. Checkpoint: mock module
  - Run `mvn test` in `mock`. Ensure all tests pass and ask the user if questions arise.

- [x] 6. Add the compose presets
  - [x] 6.1 Parameterise `docker-compose.yml` and add the preset files
    - Pass `MOCK_MIN_LATENCY_MS`, `MOCK_MAX_LATENCY_MS`, `MOCK_FAILURE_PERCENT` and `MOCK_FAULT_SEED` to each mock from `ALPHA_*`, `BETA_*` and `GAMMA_*` variables, with defaults that turn the faults off.
    - Create `presets/demo.env` and `presets/test.env` with the values from the design.
    - _Requirements: 5.3, 6.1, 6.2, 6.3, 6.4, 6.5_
  - [x] 6.2 Verify the presets with Compose
    - `docker compose config` shows faults off without a preset and the preset values per mock with `--env-file`.
    - Boot the stack with the demo preset and confirm the three mocks pass their healthchecks. Boot it without a preset and confirm the backend live tests still pass.
    - _Requirements: 5.3, 6.1, 6.4, 6.5, 6.6_

- [x] 7. Update the documentation
  - [x] 7.1 Update `SOLUTION.md`
    - Add the fault settings table, the reproducibility guarantee (the decision depends only on the fault seed and the request number, the assignment of numbers to concurrent requests is not guaranteed, failures are not tied to a route or date) and the Assumptions and trade-offs entries (latency cap and reason, separate fault seed, only latency and HTTP 500 simulated, thread-per-request blocking, backend not yet resilient until spec 010).
    - _Requirements: 9.1, 9.2, 9.3_
  - [x] 7.2 Update `README.md`
    - Describe starting the stack with `--env-file presets/demo.env` and `--env-file presets/test.env`, and warn that the backend search is slow or partial under the demo preset until spec 010.
    - _Requirements: 9.4_
  - [x] 7.3 Update `ROADMAP.md`
    - Record in the spec 009 section that the fault seed is `MOCK_FAULT_SEED`, separate from `MOCK_SEED`, and add a change log entry with date and reason.
    - _Requirements: 9.2_
  - [x] 7.4 Add the `docs/AI_WORKFLOW.md` entry
    - Record prompts, agents and steering used, what the AI got wrong and how it was corrected, and how the output was verified.
    - _Requirements: 9.5_

- [x] 8. Final checkpoint
  - Run the mock and backend test suites and the compose checks. Ensure all tests pass and ask the user if questions arise.

## Notes

- Property tests use seeded JUnit 5 parameterised cases (at least 100 per property), matching the existing mock tests. No new test library is added.
- Real-time tests are limited to the two timing checks in task 3.3. Everything else uses a recording sleeper so the default run stays fast.
- Commit messages use the `009` prefix.

## Task Dependency Graph

```json
{
  "waves": [
    { "id": 0, "tasks": ["1.1"] },
    { "id": 1, "tasks": ["1.2", "1.3", "1.4", "2.1", "3.1"] },
    { "id": 2, "tasks": ["2.2", "2.3", "2.4", "3.2", "3.3", "4.1"] },
    { "id": 3, "tasks": ["4.2", "4.3", "6.1"] },
    { "id": 4, "tasks": ["5", "6.2", "7.1", "7.2", "7.3"] },
    { "id": 5, "tasks": ["7.4"] },
    { "id": 6, "tasks": ["8"] }
  ]
}
```
