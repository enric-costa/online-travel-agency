# 0004. Concurrency model for provider calls

- Status: Accepted
- Date: 2026-12-11
- Spec: 003_concurrent_aggregation

## Context

Spec 003 adds `SearchFlights`, which queries Alpha, Beta and Gamma at the same time, waits at most `search.provider-timeout` (default 6 s) and returns the offers of the providers that answered. The mechanism that runs the calls has to satisfy these needs:

- Each provider call is blocking HTTP I/O through `RestClient` ([ADR 0003](0003-provider-http-client.md)).
- A provider that fails, times out or throws an unexpected exception must not break the search or the other providers.
- The search is bounded by one shared deadline, and a call past the deadline must be cancelled so it does not keep a thread.
- A caller interrupt must cancel the in-flight calls and be reported, not swallowed.
- The domain stays free of frameworks ([ADR 0001](0001-backend-framework.md)). Only JDK types may appear in `SearchFlights`, and the Composition Root owns the executor.
- Many searches may run at once (requirement 7), so the number of platform threads used for provider calls must stay bounded or independent of the number of searches.

The project runs on Java 25 (Temurin 25.0.3+9).

### Structured concurrency on Java 25

I verified this on the project JDK and did not assume it. `StructuredTaskScope` does not compile without `--enable-preview`: javac fails with "StructuredTaskScope is a preview API and is disabled by default". It compiles with `--enable-preview --release 25`. It is therefore a **preview API on Java 25**, not final.

## Options

### Option A: `CompletableFuture` on a bounded platform-thread pool

- Description: A fixed pool (the spike uses 32 threads) runs one `supplyAsync` per provider. Failures are handled per stage with `handle` or `exceptionally`, and the deadline is applied with `orTimeout` or `get(timeout)`.
- Benefits: Well known and final API. Bounds the number of platform threads by construction. Works on any JDK.
- Costs: The pool must be sized for providers times concurrent searches. Cancellation does not interrupt the running task, so a hung call keeps its pool thread busy. Errors arrive wrapped in `CompletionException`. Chained stages read less directly than sequential code.

### Option B: virtual threads, one per task (`Executors.newThreadPerTaskExecutor`)

- Description: The Composition Root creates an executor that starts a named virtual thread for each provider call. `SearchFlights` submits one `Callable` per provider, waits on each `Future` until the shared deadline and calls `cancel(true)` on timeouts.
- Benefits: Final API since Java 21. No pool to size or tune. Plain sequential code and ordinary `try/catch`. `Future.cancel(true)` interrupts the virtual thread, and a blocked socket read on a virtual thread is interruptible. The executor interface is plain `ExecutorService`, so the domain only sees a JDK type.
- Costs: Concurrency is not bounded by the mechanism. Thousands of simultaneous searches create thousands of simultaneous provider calls and nothing in this option limits them. Platform-thread-based tooling does not list virtual threads by default, so threads need names for logs.

### Option C: structured concurrency (`StructuredTaskScope`)

- Description: A scope forks one subtask per provider, joins with a deadline and shuts down on completion. Subtasks are bound to the scope's lifetime.
- Benefits: Best match for the problem shape. Lifetimes are scoped, cancellation of siblings is built in, and thread dumps show the parent-child relation.
- Costs: Preview API on Java 25. Using it needs `--enable-preview` in the Maven compiler and surefire configuration, the Dockerfile and every test run, and the preview API may change before it is final. Per-provider failure isolation needs a custom policy, because the stock policies are built around "all succeed" or "first succeeds".

## Comparison

| Criterion | A: `CompletableFuture`, bounded pool | B: virtual threads, per task | C: structured concurrency |
|---|---|---|---|
| Readability | Chained stages, `CompletionException` wrapping | Sequential code, one `ExecutionException` unwrap | Sequential code inside a scope. Best structure, once the policy is written |
| Error isolation per provider | Good with `handle` per stage | Good with `try/catch` around each `Future.get` | Needs a custom policy, because stock policies fail fast or stop at the first success |
| Per-call timeouts | `orTimeout` completes the future but the worker keeps running | One shared deadline with `Future.get(timeout)`, then `cancel(true)` | Deadline on `join`, scope shutdown cancels the rest |
| Cancellation | `cancel(true)` does not interrupt. Worker busy until the I/O ends | `cancel(true)` interrupts the thread | Interrupts siblings on shutdown |
| Interrupt handling | Must cancel each future by hand | Same, with plain `InterruptedException` flow | Closing the scope cancels all subtasks |
| Blocking-I/O suitability | Each blocked call holds a scarce platform thread | Designed for it. A blocked call parks a cheap virtual thread | Same as B, as it uses virtual threads |
| Pool sizing and tuning | Required. Pool size drives latency under load | None | None |
| Observability | Pool thread names. Threads shared across searches | Named threads through a factory (`provider-alpha-N`). No tree relation | Thread dumps show scope hierarchy. Names still need setting |
| Testability | Fake providers and a small pool, simple | Fake providers, same tests, no pool tuning in tests | Needs preview flags in the test JVM |

## Spike

The spike ran the same workload through both viable candidates, A and B, behind a test-only interface. The spike code was removed from the repository after the decision (it is in git history, before the commit that squashed the migrations), so the results below are the record and can no longer be reproduced with `mvn test -Pspike`. Option C was not run, because it does not compile on the project JDK without preview flags.

Environment: one machine, JDK Temurin 25.0.3+9, fake providers with fixed delays and no network.

| Workload | A: `CompletableFuture`, pool of 32 | B: virtual threads |
|---|---|---|
| A: 3 providers at 200 ms each, 50 repetitions | median 205 ms, p95 208 ms | median 205 ms, p95 208 ms |
| B: 500 concurrent searches, 1500 calls of 200 ms | 9605 ms total. +37 platform threads (peak 53, baseline 16) | 217 ms total. +0 platform threads (peak 50, baseline 50) |
| C: one provider blocks forever, timeout about 1 s | returns in about 1005 to 1010 ms with 2 answers. 1 call still in flight, 1 pool thread busy afterwards | returns in about 1005 to 1010 ms with 2 answers. 0 calls in flight, 0 busy threads afterwards |

In workload B both candidates answered all 1500 calls. The platform thread baselines differ (16 against 50) and the runs are not directly comparable on that figure. The meaningful signal is that the virtual-thread run added no platform threads, while the pool run grew from its baseline.

### What the spike proves

- With three providers and no contention, the mechanism does not change latency. Both add about 5 ms over the 200 ms provider delay (workload A). Latency is therefore not a reason to choose either one.
- A pool of 32 queues work when 1500 calls arrive together. 32 threads for 200 ms calls give about 47 rounds, which matches the 9.6 s total (workload B). Virtual threads finished in about the time of one call.
- Cancelling a hung call releases the worker with virtual threads. With the `CompletableFuture` pool the cancelled call stays in flight and holds a pool thread (workload C). A pool of that size can then be exhausted by a handful of hung providers.

### What the spike does not prove

- It does not measure real network or real provider behaviour. The providers are fakes with fixed sleeps.
- The 9.6 s result in workload B is driven by the pool size chosen (32). A pool sized for peak concurrency would close that gap. The result shows the sizing burden of Option A, not that it cannot scale.
- Peak platform thread counts in workload B have different baselines and the figures are indicative only.
- It ran on one machine and one JDK. It gives no confidence intervals and no information about other hardware, GC pressure or memory.
- It does not show that a real blocked `RestClient` read is interrupted as cleanly as the fake. That is why the provider HTTP client also gets connect and read timeouts (design decision 7).
- It says nothing about Option C's behaviour, since it could not be built without preview flags.

## Decision

We choose **Option B, virtual threads with one task per provider call**, created by `Executors.newThreadPerTaskExecutor` with a named virtual-thread factory.

The workload is blocking HTTP, which is what virtual threads are built for. The decisive evidence is cancellation and sizing: with virtual threads a timed-out call is interrupted and releases its thread, and there is no pool to size for the number of providers times concurrent searches. Latency is equal in the no-contention case, so the choice does not cost speed. The code stays sequential, which makes per-provider isolation a plain `try/catch`. The domain depends only on `ExecutorService`, and the Composition Root owns the executor and closes it on shutdown.

Option C is a better structural fit but is a preview API on Java 25. It stays out until it is final.

## Consequences

- Positive: No pool to size, and a timed-out call releases its thread, so hung providers do not accumulate busy workers.
- Positive: The use case is plain Java with JDK types. Switching the executor later changes the Composition Root, not `SearchFlights`.
- Positive: No preview flags in the build, the Dockerfile or the tests.
- Negative: **Concurrency is unbounded.** One virtual thread is created per provider call, so N concurrent searches create 3N concurrent provider calls and nothing limits them. This spec adds no limiter. Under heavy load this can overwhelm the providers, exhaust file descriptors or sockets, or consume memory. It is a known limit, accepted for this stage. A rate limiter or a bulkhead (for example a semaphore around provider calls) is the intended remedy, and spec 010 or the load tests in spec 016 should decide whether it is needed.
- Negative: Virtual threads are invisible to tools that list platform threads only. Mitigation: the executor names its threads (`provider-<id>-N`), and logs carry provider id and outcome.
- Risk: A blocked call is only released if the underlying I/O is interruptible or times out. Mitigation: `ProvidersConfiguration` sets connect and read timeouts from `search.provider-timeout`.
- Risk: Pinning of virtual threads on `synchronized` blocks in libraries. Not expected with the JDK 25 HTTP stack (JEP 491), but not verified under load here.

### Revisit when

- `StructuredTaskScope` is final in the JDK in use, and its policies fit per-provider isolation. Then reconsider Option C for scoped lifetimes and thread-dump hierarchy.
- Load tests (spec 016) or production data show provider overload, or socket and memory pressure from unbounded concurrency. Then add a limiter or bulkhead, or move to a bounded executor.
- Real provider calls show that cancelled calls do not release their threads, which would invalidate the cancellation evidence.
- The project moves to a JDK or HTTP client where virtual threads pin carrier threads.
- Observability needs (per-search thread hierarchy in dumps, tracing) are not met with named threads.

## Rejected alternatives

- Option A (`CompletableFuture` on a bounded platform pool): rejected. It meets the functional requirements, but it needs a pool sized for providers times concurrent searches, and its cancellation does not interrupt the running call. In the spike a cancelled call stayed in flight and held a pool thread, and with a pool of 32 the load workload took 9.6 s against 0.2 s. A larger pool would narrow the gap, at the cost of tuning and platform-thread memory. It stays a valid fallback if virtual threads cause problems.
- Option C (structured concurrency): rejected for now. It is a preview API on Java 25 and fails to compile without `--enable-preview`. Adopting it would add preview flags to the Maven build, the Dockerfile and every test run, and the API may change before it is final. It also needs a custom policy to isolate failures per provider. Revisit when it is final.
