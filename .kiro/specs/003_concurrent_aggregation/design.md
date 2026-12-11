# Design Document

## Overview

Spec 003 adds `SearchFlights`, a domain use case that queries every `FlightProvider` at the same time, waits at most a configurable `Provider_Timeout`, and returns the offers of the providers that answered. A provider that fails or times out is dropped from the result, logged, and reported as a `ProviderOutcome`. The search itself never fails because of a provider.

### Key decisions

1. **The use case lives in `com.ota.domain`.** The project has only `domain` and `infrastructure` packages. Orchestration is business policy ("a provider failure must not break a search"), so it belongs in the domain. It uses only JDK concurrency types (`ExecutorService`, `Future`), no framework.
2. **The executor is injected.** The Composition_Root creates and closes it (requirement 5.5). The domain never creates threads.
3. **Virtual threads are the production candidate, and a spike confirms or overturns it.** The reasons are below. The spike (requirement 6.5) runs the same workload on `CompletableFuture` with a bounded pool and on virtual threads, and the ADR records the result. If the spike contradicts the reasoning, only the executor and the waiting code change. The public API of `SearchFlights` does not.
4. **Structured concurrency is rejected for now.** I checked on the installed JDK 25 (Temurin 25.0.3): `StructuredTaskScope` still fails to compile without `--enable-preview`, so it is a preview API on Java 25. Using it would force preview flags into the build, the Dockerfile and every test run. The ADR records this and the trigger to revisit (the API becomes final).
5. **One shared deadline, not per-call waits in sequence.** All calls start together, so the deadline is `start + Provider_Timeout`. Each `Future.get` uses the time left until that deadline. This gives a hard bound of about one `Provider_Timeout` on the search regardless of how many providers hang.
6. **Failures are isolated per provider and reported by status only.** `ProviderOutcome` carries `SUCCESS`, `FAILED` or `TIMED_OUT` and the elapsed time, never the exception. Causes go to the log. Spec 010 can extend the outcome (retries, metrics, API contract) without changing this behaviour.
7. **Provider HTTP timeouts are aligned with the use case timeout.** A cancelled call only releases its thread if the blocking I/O underneath can be interrupted or times out. The provider `RestClient` gets connect and read timeouts so abandoned calls end by themselves.

### Why virtual threads are the likely winner

The provider calls are blocking HTTP calls (`RestClient`). That is the workload virtual threads were designed for.

| Concern | `CompletableFuture` + bounded platform pool | Virtual thread per task |
|---|---|---|
| Sizing | The pool must be sized for provider fan-out times concurrent searches. Too small queues searches behind slow providers, too large wastes memory. | No pool to size. One cheap thread per provider call. |
| Cancellation | `CompletableFuture.cancel(true)` does not interrupt the running task. The pool thread stays busy until the HTTP call ends by itself. | `Future.cancel(true)` on the executor's `Future` interrupts the virtual thread, and a blocked socket read on a virtual thread is interruptible. |
| Timeout | `orTimeout` completes the future but leaves the worker running. | `Future.get(timeout)` plus `cancel(true)` stops waiting and interrupts. |
| Error isolation | `handle`/`exceptionally` chain per provider. | `try/catch` around `Future.get` per provider, plain control flow. |
| Readability | Chained stages, errors wrapped in `CompletionException`. | Sequential code, `ExecutionException` unwrapped once. |
| Observability | Pool thread names. | Name the threads with a factory (`provider-alpha-...`) for logs. |
| Risk | Well known. | Pinning on `synchronized` in old libraries (not a concern for the JDK 25 HTTP stack, since JEP 491), and unbounded concurrency if nothing else limits it. |

The last risk is real. A virtual thread per call is unbounded, so ten thousand concurrent searches mean thirty thousand provider calls. The use case does not limit them, and this spec does not add a limiter. The ADR states this as a known limit, to be addressed by rate limiting or a bulkhead if load tests in spec 021 demonstrate the need.

## Architecture

```mermaid
flowchart LR
  subgraph domain
    UC[SearchFlights]
    P[FlightProvider port]
    R[AggregatedResult]
  end
  subgraph infrastructure
    CFG[SearchConfiguration]
    HTTP[HttpFlightProvider x3]
    EX[Virtual thread executor]
  end
  CFG -->|constructs| UC
  CFG -->|owns| EX
  UC -->|depends on| P
  HTTP -->|implements| P
  UC --> R
```

```mermaid
sequenceDiagram
  participant C as Caller
  participant S as SearchFlights
  participant X as Executor
  participant A as Alpha
  participant B as Beta
  participant G as Gamma
  C->>S: search(flightSearch)
  S->>X: submit Alpha, Beta, Gamma
  par
    X->>A: search
    X->>B: search
    X->>G: search
  end
  A-->>S: offers
  B--xS: ProviderCommunicationException
  Note over S,G: deadline = start + Provider_Timeout
  S->>G: cancel(true) when deadline passes
  S->>S: log Beta FAILED, Gamma TIMED_OUT
  S-->>C: AggregatedResult(Alpha offers, [SUCCESS, FAILED, TIMED_OUT])
```

## Components and Interfaces

### Domain (`com.ota.domain`)

```java
public final class SearchFlights {

    public SearchFlights(List<FlightProvider> providers, ExecutorService executor, Duration providerTimeout);

    /** Never throws because of a provider. Throws SearchInterruptedException if the caller is interrupted. */
    public AggregatedResult search(FlightSearch search);
}

public record AggregatedResult(List<ProviderOffer> offers, List<ProviderOutcome> outcomes) { }

public record ProviderOutcome(ProviderId provider, Status status, Duration elapsed) {
    public enum Status { SUCCESS, FAILED, TIMED_OUT }
}

public final class SearchInterruptedException extends RuntimeException { }
```

Constructor rules, each failing with `IllegalArgumentException`:

- `providers` is not empty and has no duplicate `ProviderId`.
- `providerTimeout` is positive.
- Providers are copied defensively. Their order is the configured order used for result grouping.

`search` algorithm:

1. Record `start = System.nanoTime()` and submit one `Callable` per provider to the executor, keeping the `Future`s in configured order. Each callable measures its own elapsed time.
2. `deadline = start + providerTimeout`. For each future in order, call `get(max(deadline - now, 0), NANOSECONDS)`.
   - Value returned: `SUCCESS`, append offers.
   - `ExecutionException`: `FAILED`, log with cause (unwraps to the provider exception).
   - `TimeoutException`: `future.cancel(true)`, `TIMED_OUT`, log.
   - `CancellationException` or any other runtime exception: `FAILED`, log.
   - `InterruptedException`: cancel every future, restore the interrupt flag, throw `SearchInterruptedException`.
3. Return `AggregatedResult` with offers concatenated in configured order and one outcome per provider in configured order.

Logging uses `System.Logger` named after the class. It keeps the domain free of a logging dependency, and Spring Boot routes it to the application log. The log line holds provider id, outcome, elapsed milliseconds and the exception (at `WARNING`).

Elapsed time for a `TIMED_OUT` outcome is the wall time until the deadline. For `SUCCESS` and `FAILED` it is the time the provider call itself took, measured inside the callable.

### Infrastructure (`com.ota.infrastructure.search`)

```java
@ConfigurationProperties("search")
public record SearchProperties(Duration providerTimeout) { }   // default PT6S

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(SearchProperties.class)
public class SearchConfiguration {

    @Bean(destroyMethod = "close")
    ExecutorService providerCallExecutor();          // Executors.newThreadPerTaskExecutor(named virtual threads)

    @Bean
    SearchFlights searchFlights(List<FlightProvider> providers, ExecutorService providerCallExecutor, SearchProperties props);
}
```

- Providers are sorted by `ProviderId` so the configured order is stable (Alpha, Beta, Gamma) regardless of bean registration order.
- A non-positive `providerTimeout` fails startup with a message that names `search.provider-timeout` (requirement 4.5). The check lives here so the message names the setting, the same approach `ProvidersConfiguration.validated` uses.
- The default of 6 seconds sits just above the documented maximum mock latency (5 seconds), so a healthy mock is never cut off by default. Operators lower it to trade completeness for speed.
- Executor bean name `providerCallExecutor` avoids ambiguity with Spring's own executors.

### Provider HTTP timeouts (`ProvidersConfiguration`)

`api(String baseUrl)` builds its `RestClient` with a `JdkClientHttpRequestFactory` configured with a connect timeout and a read timeout, both taken from `search.provider-timeout`. This makes sure an abandoned call ends on its own if interruption cannot unblock it. The existing `api` signature gains a `Duration` parameter. Existing tests that call `api(String)` are updated.

### Application configuration

```yaml
search:
  provider-timeout: ${SEARCH_PROVIDER_TIMEOUT:PT6S}
```

## Data Models

| Type | Fields | Invariants |
|---|---|---|
| `AggregatedResult` | `offers: List<ProviderOffer>`, `outcomes: List<ProviderOutcome>` | Both lists are immutable copies and not null. `outcomes` has one entry per configured provider, in configured order. |
| `ProviderOutcome` | `provider: ProviderId`, `status: Status`, `elapsed: Duration` | None of the fields is null, elapsed is not negative. No exception or message. |
| `SearchProperties` | `providerTimeout: Duration` | Positive. |

Existing types (`FlightSearch`, `ProviderOffer`, `ProviderId`) are unchanged. The provider label of each offer is already `ProviderOffer.provider()`.

## Error Handling

| Situation | Behaviour | Requirement |
|---|---|---|
| `ProviderCommunicationException`, `ProviderParsingException` | Provider excluded, outcome `FAILED`, warning logged with cause | 3.1, 3.5, 3.6 |
| Unexpected runtime exception from a provider | Same as above | 3.2 |
| Provider slower than `Provider_Timeout` | `cancel(true)`, outcome `TIMED_OUT`, warning logged | 3.4, 3.6, 4.2 |
| One or two providers fail | Healthy offers returned | 3.3 |
| All providers fail or time out | Result with no offers and no `SUCCESS` outcome. No exception. | 3.8 |
| Caller interrupted | In-flight calls cancelled, interrupt flag restored, `SearchInterruptedException` thrown | 3.9 |
| Invalid timeout or provider list | Startup or constructor failure with a clear message | 4.5 |

An empty result with only failed outcomes is distinguishable from "no flights" because `outcomes` carries the statuses. How the API exposes this is decided in specs 004 and 010.

## Testing Strategy

Property-based testing fits the aggregation logic: it is pure policy over arbitrary combinations of provider behaviour. The project has no PBT library and the existing property tests are seeded JUnit `@ParameterizedTest`s over at least 100 seeds (for example `AlphaRoundTripPropertyTest`). This spec follows the same convention, so no new dependency is added. Each property test is tagged `Feature: 003_concurrent_aggregation, Property N: ...` and uses at least 100 seeds.

Fake providers (test-only, in `com.ota.domain`) accept a behaviour: return offers after a delay, throw a given exception, or block until interrupted. Delays are tens of milliseconds, not seconds, so the suite stays fast.

| Area | Strategy |
|---|---|
| Properties 1 to 4 | Seeded property tests with fake providers |
| Concurrency timing (1.2, 1.3, 4.2 to 4.4) | Example tests: latch proving all calls start before any is released, three delayed providers finishing near one delay, blocking provider bounded by the timeout |
| Timeout cancellation (3.4) | Example test: blocked fake observes interruption |
| Logging (3.6) | Example test capturing `System.Logger` output through the JUL handler |
| Interrupt (3.9) | Example test interrupting the caller |
| Load (7.1, 7.2) | Example test: 100 concurrent searches with 200 ms fakes, no errors, bounded time |
| Config (4.1, 4.5, 5.2, 5.5, 8.3) | Spring context tests: bean present, default timeout, invalid timeout fails startup with the setting name, executor closed on context close |
| Architecture (5.1, 5.4) | Existing ArchUnit rules cover it. Add one rule that `SearchFlights` and the domain use no `org.springframework` type (already covered by `domainDoesNotDependOnSpring`). |
| Integration (8.1) | Test against the three real mocks, skipped through a JUnit assumption when they are unreachable |
| Concurrency spike (6.5) | Test-scope comparison of the two strategies on one workload, results copied into the ADR. Not part of the default suite. |
| Documentation (6.x, 9.x) | Review |

### Concurrency spike

Both strategies run behind a small test-only interface, not shipped:

- Workload A: 3 fake providers with fixed 200 ms delay, 50 repetitions. Report median and p95 wall time.
- Workload B: 500 concurrent searches against 3 fake providers with 200 ms delay. Report total wall time and peak platform thread count.
- Workload C: one provider blocks forever. Report time to return and whether the blocked worker is released after the timeout (count of busy pool threads afterwards).

Expected finding: A is equal, B favours virtual threads unless the pool is sized for it, and C shows `CompletableFuture` leaving a busy worker. The ADR states these are fake-provider numbers on one machine, so they show scheduling behaviour, not real network performance.

## Correctness Properties

A property is a statement that must hold for all valid inputs. Here the inputs are a seeded random set of provider behaviours: for each of the three providers, a list of offers (possibly empty) and one of success, failure with a generated exception type, or delayed success, with random delays.

### Property 1: Each provider is invoked exactly once with the same search

*For any* set of provider behaviours and any search, after `search` returns, every configured provider has been invoked exactly once, and with an argument equal to the search.

**Validates: Requirements 1.1, 1.5**

### Property 2: Offers are the healthy providers' offers, unchanged, in configured order

*For any* set of provider behaviours with random completion order, the `offers` of the result equal the concatenation, in configured provider order, of the offers returned by the providers that succeeded. Offers are not removed, merged, reordered or altered, and each keeps its `ProviderId`.

**Validates: Requirements 2.1, 2.2, 2.3, 2.4, 2.5, 3.1, 3.2, 3.3**

### Property 3: One outcome per provider, matching what the provider did

*For any* set of provider behaviours, `outcomes` has exactly one entry per configured provider, in configured order, with `SUCCESS` for providers that returned, `FAILED` for providers that threw, and `TIMED_OUT` for providers slower than the timeout. When every provider fails or times out, `search` returns normally with no offers.

**Validates: Requirements 1.4, 2.7, 3.2, 3.5, 3.8**

### Property 4: Concurrent searches do not affect each other

*For any* set of searches run at the same time against providers whose offers depend on the search, each result contains exactly the offers and outcomes that its own search would produce when run alone.

**Validates: Requirements 7.3**
