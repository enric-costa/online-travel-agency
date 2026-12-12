# Design Document

## Overview

Spec 009 adds a fault source to the mock provider. Each search request gets a Fault_Decision: a delay in milliseconds and an outcome, success or HTTP 500. The decision is a pure function of the Fault_Seed and the Request_Number, the position of the request in the order the mock received it. With no configuration the delay is 0 and the failure share is 0, so the mock behaves as before.

Key decisions:

- **Decision by request number, not by a shared random stream.** A single `Random` consumed by concurrent requests would give different outcomes depending on thread timing. Numbering requests with an atomic counter and deriving each decision from `(seed, number)` keeps the multiset of decisions identical for the same number of requests, and makes sequential runs identical call by call. Which concurrent request gets which number is arrival order and is not guaranteed. This is the guarantee Requirement 4 states and `SOLUTION.md` will document.
- **Decision in the domain, effects in infrastructure.** `FaultPolicy` (the validated settings) and `FaultDecision` are plain domain values and `FaultPolicy.decide(requestNumber)` is a pure function. Sleeping, counting requests and answering HTTP 500 are infrastructure. This lets the properties run without a clock or HTTP.
- **Separate Fault_Seed.** `MOCK_SEED` fixes the catalogue and must be equal in the three containers so they hold the same itineraries. Faults use `MOCK_FAULT_SEED` so each provider can fail on different requests. Both default to 42, and the presets give each mock its own fault seed.
- **Faults are applied after validation, inside the search controller.** An invalid parameter answers 400 with no delay and no request number (Requirements 2.6 and 4.4). A servlet filter or interceptor runs before parameter validation, so the controller calls the injector once validation passes. The health endpoint never goes through it.
- **Delay also on failures.** A real unreliable provider times out or errors after a while, so the delay precedes both outcomes (Requirement 2.5).
- **Injected sleeper.** The delay goes through a small `Sleeper` interface so tests record the requested delay instead of waiting.
- **Presets are env files.** Compose interpolates per-mock variables with a default of "off" and `docker compose --env-file presets/demo.env up --build` selects the preset. No profile or compose edit is needed.
- **Latency cap of 60,000 ms.** It stops a typo from hanging the mock for hours and is well above the demo range of 5000 ms.

## Architecture

```mermaid
flowchart LR
  Env[MOCK_* environment] --> Props[MockProperties]
  Props --> Cfg[MockConfiguration]
  Cfg -->|FaultPolicy| Inj[FaultInjector]
  Cfg --> Ctl
  Req[GET /itineraries] --> Ctl[SearchController]
  Ctl -->|valid params| Inj
  Inj -->|number n| Pol[FaultPolicy.decide n]
  Inj -->|delay| Slp[Sleeper]
  Inj -->|outcome| Ctl
  Ctl -->|success| Search[FlightSearch and writer]
  Ctl -->|failure| E500[HTTP 500]
```

```mermaid
sequenceDiagram
  participant C as Client
  participant S as SearchController
  participant I as FaultInjector
  participant P as FaultPolicy
  C->>S: GET /itineraries
  S->>S: validate parameters (400 if invalid)
  S->>I: next()
  I->>I: n = counter.incrementAndGet()
  I->>P: decide(n)
  P-->>I: FaultDecision(delay, failure)
  I->>I: sleeper.sleep(delay)
  I-->>S: decision
  alt failure
    S-->>C: 500 simulated failure
  else success
    S-->>C: 200 payload
  end
```

Dependencies are unchanged: `infrastructure` depends on `domain`, and the domain stays free of Spring (enforced by the mock `ArchitectureTest`). The fault logic needs no new port in the domain, because the domain does not call anything outside itself.

## Components and Interfaces

### FaultPolicy and FaultDecision (domain, new)

```java
public record FaultDecision(long delayMillis, boolean failure) {}

public record FaultPolicy(long minLatencyMillis, long maxLatencyMillis,
                          BigDecimal failurePercent, long seed) {
    public static final long MAX_LATENCY_MILLIS = 60_000;  // Latency_Cap
    public static final FaultPolicy OFF = new FaultPolicy(0, 0, BigDecimal.ZERO, 42);

    public FaultPolicy {
        // 0 <= min <= max <= MAX_LATENCY_MILLIS, 0 <= failurePercent <= 100, else IllegalArgumentException
    }

    /** Pure: the same arguments always give the same decision. requestNumber >= 1. */
    public FaultDecision decide(long requestNumber);
}
```

`decide` builds `new SplittableRandom(mix(seed, requestNumber))`, where `mix` is a SplitMix64 style finaliser so neighbouring numbers give unrelated streams. It draws in a fixed order:

1. `delay = min + random.nextLong(max - min + 1)` (exactly `min` when `min == max`).
2. `failure = random.nextDouble() * 100 < failurePercent`.

With `failurePercent` 0 the comparison is never true and with 100 it is always true, because `nextDouble()` is in `[0, 1)`. The failure share over a long sequence approaches `failurePercent` because each draw is uniform and independent across numbers. The comparison uses `doubleValue()` of the percent, which is accurate enough for the 0.01 resolution the demo needs.

### FaultInjector and Sleeper (infrastructure, new)

```java
interface Sleeper { void sleep(long millis) throws InterruptedException; }

public class FaultInjector {
    public FaultInjector(FaultPolicy policy, Sleeper sleeper);
    /** Takes the next request number, sleeps the decided delay, returns the decision. */
    public FaultDecision next();
}
```

`next()` calls `counter.incrementAndGet()` on an `AtomicLong` starting at 0, so numbers are gap-free and unique under concurrency. It logs the number, delay and outcome at debug level and sleeps for the delay. If the sleep is interrupted it restores the interrupt flag and rethrows as an unchecked exception, which Spring turns into an HTTP 500 (the thread is being shut down). The default `Sleeper` is `Thread::sleep`.

A request blocks its servlet thread while it sleeps, so concurrent requests are delayed in parallel as long as threads are free. Tomcat's default pool of 200 threads is far above the three concurrent requests the backend makes per search. Delays of the Latency_Cap under heavy parallel load can exhaust the pool, which is acceptable for a mock and is noted in `SOLUTION.md`.

### SearchController (infrastructure, changed)

After the existing parameter validation, before searching:

```java
FaultDecision decision = faultInjector.next();
if (decision.failure()) {
    return ResponseEntity.status(500).contentType(MediaType.TEXT_PLAIN)
            .body("simulated provider failure");
}
// existing search and write
```

The success path is unchanged, so a succeeding request returns the same body as before (Requirements 3.2, 4.7). `HealthController` is not touched.

### MockProperties, MockConfiguration and application.yml (infrastructure, changed)

```java
public record MockProperties(..., String minLatencyMs, String maxLatencyMs,
                             String failurePercent, String faultSeed) {}
```

```yaml
mock:
  min-latency-ms: ${MOCK_MIN_LATENCY_MS:}
  max-latency-ms: ${MOCK_MAX_LATENCY_MS:}
  failure-percent: ${MOCK_FAILURE_PERCENT:}
  fault-seed: ${MOCK_FAULT_SEED:}
```

`MockConfiguration.parseFaultPolicy(...)` follows the style of `parseVolume`: blank means default, anything else is parsed and validated, and each failure is an `IllegalStateException` naming the variable. Check order: latency minimum is an integer, latency maximum is an integer, minimum at least 0, maximum not below minimum, maximum within the cap, percent is a number in 0 to 100, seed is an integer. When one blank bound is given and the other is set, the blank one takes its default of 0, so a lone `MOCK_MAX_LATENCY_MS=500` means a range of 0 to 500 and a lone `MOCK_MIN_LATENCY_MS=500` is rejected as a maximum below the minimum. This follows directly from Requirement 1.2 and is stated in `SOLUTION.md`.

Two beans are added: `FaultPolicy` and `FaultInjector`. The effective policy is logged once at startup at info level (Requirement 7.1).

### Compose and presets (new files and a change)

`docker-compose.yml` passes per-mock variables with a default of off:

```yaml
mock-alpha:
  environment:
    MOCK_MIN_LATENCY_MS: ${ALPHA_MIN_LATENCY_MS:-0}
    MOCK_MAX_LATENCY_MS: ${ALPHA_MAX_LATENCY_MS:-0}
    MOCK_FAILURE_PERCENT: ${ALPHA_FAILURE_PERCENT:-0}
    MOCK_FAULT_SEED: ${ALPHA_FAULT_SEED:-42}
```

The same block is repeated for `BETA_*` and `GAMMA_*`. Two env files select a preset:

| File | Latency | Failure percent | Fault seeds |
|---|---|---|---|
| `presets/demo.env` | Alpha 100 to 800 ms, Beta 300 to 2000 ms, Gamma 1000 to 5000 ms | Alpha 5, Beta 15, Gamma 30 | 101, 202, 303 |
| `presets/test.env` | 0 to 0 for all three | 30 for all three | 101, 202, 303 |

Usage: `docker compose --env-file presets/demo.env up --build`. Without `--env-file` every default is off. The values above are initial choices for a demonstration: three providers with distinct personalities (fast and reliable, medium, slow and flaky). The backend search will often be slow or partial until spec 010, which the README says.

Note: `--env-file` replaces Compose's default `.env` lookup, so any project `.env` is ignored while a preset is selected. The repository has none today.

## Data Models

| Name | Layer | Fields |
|---|---|---|
| `FaultDecision` | domain | `delayMillis`, `failure` |
| `FaultPolicy` | domain | `minLatencyMillis`, `maxLatencyMillis`, `failurePercent`, `seed` |
| `FaultInjector` | infrastructure | policy, sleeper, `AtomicLong` counter |

Fault settings:

| Variable | Default | Range | Meaning |
|---|---|---|---|
| `MOCK_MIN_LATENCY_MS` | 0 | 0 to `MOCK_MAX_LATENCY_MS` | Lowest delay per search response |
| `MOCK_MAX_LATENCY_MS` | 0 | min to 60,000 | Highest delay per search response |
| `MOCK_FAILURE_PERCENT` | 0 | 0 to 100, decimals allowed | Target share of search requests answered with HTTP 500 |
| `MOCK_FAULT_SEED` | 42 | any 64-bit integer | Fixes the decision sequence |

## Error Handling

- Invalid fault settings fail startup with `IllegalStateException`, with a message that names the variable (Requirements 1.3 to 1.8), like the volume settings.
- An invalid search parameter still answers 400 plain text without delay and without taking a request number (Requirement 2.6).
- A failure decision answers 500 with the plain-text body `simulated provider failure`, after the delay (Requirements 2.5, 3.1, 3.7).
- An interrupted sleep restores the interrupt flag and surfaces as an unchecked exception, answered by Spring as a 500. This only happens at shutdown.
- The health endpoint is outside the fault path and always answers 200 (Requirements 2.7, 3.6).

## Testing Strategy

The mock tests use the project's existing approach: JUnit 5 parameterised tests fed by a seeded `SplittableRandom` (at least 100 cases, a fixed master seed, the failing case in the test name), with no new property-testing library. Each test is named `Feature: 009_mock_latency_and_failures, Property N: ...` and carries a `Validates` line. Real-time behaviour uses a recording `Sleeper` wherever the check is about the delay value (Requirement 8.10).

Property tests (design properties below) cover the pure logic: settings validation, delay range, determinism, failure share and concurrent numbering. The concurrent numbering property uses a recording sleeper and a thread pool, repeated for at least 100 generated policies and values of N.

Example and integration tests:

- Configuration defaults and the decimal percent example (Requirements 1.1, 1.2, 1.10).
- `MockMvc` endpoint tests with a fake sleeper bean: a 100 percent policy answers 500 with the simulated body after recording the delay, a 0 percent policy returns exactly the pre-spec body, invalid parameters answer 400 and record no sleep, and `/health` records no sleep and never fails (Requirements 2.3, 2.5 to 2.7, 3.1, 3.2, 3.6, 3.7, 4.7, 5.1, 8.6).
- One real-time test with a 200 to 800 ms policy: 100 calls to the injector with the real sleeper each take at least the decided delay, within a documented tolerance (Requirement 8.7).
- One real-time concurrency test: N concurrent injector calls with a fixed delay D complete in about D, not N times D (Requirements 2.4, 8.8).
- A threaded test that many concurrent calls take request numbers 1 to N without gaps or duplicates (Requirements 4.4, 8.9).
- Log capture tests for the startup line and the debug decision line (Requirements 7.1, 7.2).
- Compose checks with `docker compose config`: faults off without a preset, each mock receives its own values with each preset, and the demo preset boots with healthy mocks (Requirements 5.3, 6.1 to 6.6).
- The existing mock and backend test suites are run unchanged (Requirement 5.2).
- Documentation review for Requirement 9.

## Correctness Properties

*A property is a characteristic that should hold across all valid executions of the system. Properties connect the requirements to automated verification.*

### Property 1: Only well-formed fault settings are accepted

*For any* combination of the four fault setting texts (including blanks, non-numeric text, negatives, bounds around 0, 60,000 and 100, and decimal percents), `parseFaultPolicy` SHALL return a policy equal to the parsed values (with defaults for blank values) when the settings are well formed, and otherwise SHALL throw an `IllegalStateException` whose message names the offending variable (and both variables when the maximum is below the minimum).

**Validates: Requirements 1.3, 1.4, 1.5, 1.6, 1.7, 1.8, 1.10**

### Property 2: Whitespace around setting values does not change the result

*For any* well-formed fault settings, padding any value with leading and trailing whitespace SHALL yield a policy equal to the one parsed without padding.

**Validates: Requirements 1.9**

### Property 3: The delay lies inside the latency range

*For any* well-formed policy and *any* request number, `decide` SHALL return a delay that is at least the minimum and at most the maximum, and exactly that value when the minimum equals the maximum.

**Validates: Requirements 2.1, 2.2**

### Property 4: The decision depends only on the seed and the request number

*For any* policy and *any* request number, `decide(n)` SHALL return the same decision when called repeatedly, in any order of other calls and on separate but equal policies, and two injectors with equal policies fed the same number of sequential requests SHALL return equal decision sequences.

**Validates: Requirements 4.1, 4.3**

### Property 5: The failure share approaches the failure percent

*For any* seed and *any* failure percent, the share of failures over the request numbers 1 to 10,000 SHALL be within 3 percentage points of the percent, and SHALL be 0 when the percent is 0 and 1 when it is 100.

**Validates: Requirements 3.3, 3.4, 3.5**

### Property 6: Concurrent requests receive exactly the decisions of numbers 1 to N

*For any* policy and *any* number N of concurrent calls to the injector, the multiset of decisions returned SHALL equal the multiset of `decide(1)` to `decide(N)`.

**Validates: Requirements 4.2, 4.4**
