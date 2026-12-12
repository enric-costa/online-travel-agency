# 0008. Provider resilience policy

- Status: Accepted
- Date: 2026-12-12
- Spec: 010_provider_resilience_gaps

## Context

Specs 003 and 004 already make the search tolerant of unreliable providers: every provider is queried concurrently under one shared deadline, a failing or slow provider is left out of the result and logged, and the response reports one status per provider (`SUCCESS`, `FAILED`, `TIMED_OUT`). Spec 009 added mocks that can be slow and can fail. Spec 010 has to decide what else the policy needs:

- How the time bound is defined and kept (Requirements 3 and 5.2).
- Whether failed calls are retried (Requirement 5.3).
- Whether a circuit breaker protects against a provider that keeps failing (Requirement 5.4).
- Whether per-provider metrics are needed beyond the failure logs (Requirement 5.5).
- What the API answers when no provider could be searched. Spec 004 deferred this and [ADR 0005](0005-api-error-format.md) left it to this spec (Requirement 5.6).

Constraints and evidence:

- The search is stateless. It keeps no cache of results or of provider health between requests, and there are three providers.
- Providers are called in parallel, so a broken provider does not delay the others beyond the shared deadline.
- The error format is RFC 9457 problem details with a stable `code` ([ADR 0005](0005-api-error-format.md)). The domain stays free of frameworks ([ADR 0001](0001-backend-framework.md)), so the status mapping belongs to the web adapter.
- The project has no monitoring stack. Each provider failure is already logged with provider, outcome, elapsed time and cause.
- The integration scenarios in `backend/src/test/java/com/ota/integration/ResilienceScenariosTest.java` run the real search against real faulty mocks (spec 009) with `search.provider-timeout` of `PT1S`, a slow latency of 3,000 ms, a time bound of 2,000 ms (timeout plus the 1,000 ms Timing_Margin) and only 0 or 100 percent failure rates, so the expected statuses are certain. All six pass:
  1. `healthyBaselineAnswersOffersWithEverySuccess`
  2. `betaFailingAnswersOffersFromAlphaAndGammaOnly`
  3. `gammaSlowAnswersOffersFromAlphaAndBetaOnlyWithinTheTimeout`
  4. `allFailingAnswersUnavailableWithEveryProviderFailed`
  5. `allSlowAnswersUnavailableWithEveryProviderTimedOutWithinTheTimeout`
  6. `oneFailingAndTwoSlowAnswersUnavailableWithMixedStatuses`

## Options

### 1. Timeout model (baseline)

#### Option 1A: one shared deadline per search, HTTP timeouts as a backstop

- Description: `search.provider-timeout` is measured from the start of the search and shared by all providers. When it expires, providers that have not answered are reported `TIMED_OUT` and abandoned. The HTTP connect and read timeouts of the provider clients are set to the search timeout plus a margin of 2 seconds (`HTTP_TIMEOUT_MARGIN` in `ProvidersConfiguration`).
- Benefits: The search time is bounded by one number, with no retry or per-provider budget to add up. Fast providers are never held back by slow ones.
- Costs: A provider that is slow for a legitimate reason gets no extra time. Abandoned calls run until the HTTP backstop ends them.

#### Option 1B: HTTP read timeout equal to the search timeout

- Description: Use the search timeout as the HTTP timeout too, with no margin.
- Benefits: One value, and abandoned calls end as early as possible.
- Costs: The two timeouts race. See the finding below.

#### Option 1C: separate timeout for each provider

- Description: Each provider gets its own deadline, started when its call starts.
- Benefits: Tuning per provider.
- Costs: The total time becomes the sum or the maximum of several budgets, and the bound is harder to state.

### 2. Retries

#### Option 2A: no retry

- Description: A provider is called once per search. Any failure or timeout is final for that search.
- Benefits: Each provider receives exactly one call per search, so the load is predictable. The time bound is the shared deadline and nothing else.
- Costs: A transient failure that a second attempt would fix costs the client that provider's offers for this search.

#### Option 2B: one bounded retry inside the shared deadline

- Description: After a fast failure such as HTTP 500 or a connection error, call the provider once more, only if time remains before the shared deadline.
- Benefits: Recovers transient failures without changing the time bound, because the retry fits inside the deadline.
- Costs: Up to twice the calls to a provider that is already failing, which adds load exactly when it is weakest and multiplies across concurrent searches. It helps only fast failures: a timeout leaves no time to retry. Real provider failures are often correlated (an outage lasts longer than one search), so the second attempt often fails too. It needs rules for what is safe to retry and for jitter, and a test per rule. The faulty mocks of spec 009 fail independently of the request, so they would flatter the retry and prove little about real providers.

### 3. Circuit breaking

#### Option 3A: no circuit breaker

- Description: Every search calls every provider.
- Benefits: No shared mutable state, nothing to tune, and a recovered provider is used again at once. A broken provider costs each search at most the shared deadline, and it costs the other providers nothing because calls run in parallel.
- Costs: A provider that is down keeps receiving a call from every search and keeps one thread and one connection busy until the deadline.

#### Option 3B: per-provider circuit breaker

- Description: After a number of consecutive failures a provider is skipped for a cool-down period, then probed in a half-open state.
- Benefits: Saves the wasted call, and the thread and connection it holds, while a provider is down. A skipped provider answers instantly.
- Costs: Shared state across searches, thresholds and cool-downs to tune, half-open behaviour to test, and a new way for a healthy provider to be left out. The gain is small with three providers, parallel calls and a bounded search time.

### 4. Metrics

#### Option 4A: logs only

- Description: Keep the existing log entry for each failed provider (provider, outcome, elapsed time, cause) and the WARNING entry for a total failure.
- Benefits: No new dependency, no endpoint to secure, and enough for the diagnosis this project needs.
- Costs: Failure rates and latency cannot be read over time without parsing logs.

#### Option 4B: per-provider counters and latency

- Description: Record a counter per provider and status and a latency timer, exposed through a metrics registry.
- Benefits: Failure rates and latency trends, ready for alerts.
- Costs: A new dependency and configuration, and no monitoring stack exists to consume the data, so it would be collected and unused.

### 5. Response when every provider fails

#### Option 5A: HTTP 200 with statuses (the previous behaviour)

- Description: Answer 200 with an empty `offers` array and the `providers` array.
- Benefits: No contract change.
- Costs: A client cannot tell "could not search" from "no flights on this route" without reading the `providers` array. Caches and intermediaries treat the result as a valid answer.

#### Option 5B: HTTP 503 with a problem body

- Description: Answer 503, `application/problem+json`, code `ALL_PROVIDERS_UNAVAILABLE`, fixed title and detail, and a `providers` member with the same entries as the 200 response. 200 stays for every case where at least one provider answered.
- Benefits: The two cases are distinct at the HTTP level. 503 tells clients and intermediaries that the service cannot answer now and that retrying later is reasonable. It reuses the format of ADR 0005.
- Costs: A contract change for clients that expected 200 on total failure.

#### Option 5C: HTTP 502 with a problem body

- Description: Same body as 5B with status 502.
- Benefits: Names the upstream as the cause.
- Costs: 502 means an invalid response received from an upstream server. Timeouts and refused calls are not invalid responses, and the mix of failures here does not fit the meaning. 502 also suggests a gateway fault and not a temporary condition.

## Decision

1. **Timeout model: Option 1A.** One shared deadline per search is the baseline and stays. The HTTP connect and read timeouts are the search timeout plus 2 seconds. The shared deadline always fires first and decides the status, and the HTTP timeouts only end abandoned calls.
2. **Retries: Option 2A, no retry.** A retry would have to fit inside the deadline, so it helps only fast failures. It can double the calls to a provider that is failing, and the mocks cannot show that it helps with correlated real failures. Without retries each provider gets at most one call per search and the time bound of Requirement 3 stays the shared deadline plus the time to build the response. With one retry the bound would still hold, but the load on a failing provider would double.
3. **Circuit breaking: Option 3A, none.** A broken provider already costs one search at most the shared deadline, costs the other providers nothing, and the system keeps no state between searches. A breaker would add shared state and tuning for a small gain.
4. **Metrics: Option 4A, logs only.** Failures are already logged with provider, outcome, elapsed time and cause, and no monitoring stack exists to read counters.
5. **All providers failed: Option 5B, HTTP 503** with the problem body above. 200 stays whenever at least one provider answered, including when validation or deduplication leave no offers, so "no flights" and "could not search" stay distinguishable. The rule "no outcome is `SUCCESS`" is the domain method `AggregatedResult.isTotalFailure()`. The web adapter takes the decision and builds the response, and `SearchFlights` still returns a result and does not throw.

### Implementation finding: the HTTP timeout must not equal the search timeout

The first integration runs set the HTTP read timeout equal to the search timeout. `SearchFlights` waits for the providers in turn, so by the time it waited for the second slow provider the shared deadline was already close or past, and the HTTP read timeout of that call fired in the same instant. The second and later slow providers were reported `FAILED` instead of `TIMED_OUT`. The scenarios `allSlowAnswersUnavailableWithEveryProviderTimedOutWithinTheTimeout` and `oneFailingAndTwoSlowAnswersUnavailableWithMixedStatuses` exposed this, and the unit tests with stubs had not.

The fix, in `ProvidersConfiguration`, sets the HTTP connect and read timeouts to the search timeout plus `HTTP_TIMEOUT_MARGIN` (2 s). The shared deadline therefore always fires first, so a provider that is too slow is `TIMED_OUT`. The HTTP timeout is only a backstop: it ends calls that were abandoned at the deadline, so threads and connections are released a little later and not held until the provider answers. The margin of 2 s is a few hundred milliseconds more than the wait loop needs and short enough to free resources soon. The search time bound is unchanged, because the response is built at the shared deadline and does not wait for the backstop.

### Check of the expected decisions in the design

The design expected the decisions below before the tests ran. The result of the check against the evidence:

| Decision | Expected in design | Outcome | Evidence |
|---|---|---|---|
| Baseline | Shared deadline, no per-provider extension | Confirmed, with one refinement: the HTTP timeouts are the search timeout plus 2 s | Scenarios 3, 5 and 6; the finding above |
| Retries | No retry | Confirmed | Scenarios 2 and 4: a failing provider is reported `FAILED` after one call and the response stays inside the bound |
| Circuit breaker | None | Confirmed | Scenarios 3, 5 and 6: a slow provider costs one search at most the shared deadline, 2,000 ms bound, and the healthy providers still answer |
| Metrics | Logs only | Confirmed | Scenarios 2 to 6: the statuses and the elapsed time of every provider are in the response and in the logs |
| All-failed response | 503 with problem body | Confirmed | Scenarios 4, 5 and 6 answer 503 with `application/problem+json` and the right statuses; scenarios 1 to 3 answer 200 |

No decision changed. One implementation detail was added (the HTTP timeout margin), and it came from the evidence.

## Consequences

- Positive: The search time stays bounded by one number, `search.provider-timeout`, and can be checked by the scenarios in `ResilienceScenariosTest`.
- Positive: Clients can tell a failed search (503, `ALL_PROVIDERS_UNAVAILABLE`) from a route with no flights (200, empty `offers`), and from an interrupted search (503, `SEARCH_UNAVAILABLE`, no `providers`) by `code`.
- Positive: No new dependency, no shared mutable state and no extra load on providers.
- Negative: A transient provider failure removes that provider's offers from the search. A client that needs them has to search again.
- Negative: A client that expected 200 on a total failure sees a contract change. The only consumer is the project frontend, whose generic error handling covers any non-2xx status.
- Negative: There is no trend data on provider failures. The cause of a failure is read from the logs.
- Risk: The mocks fail independently of the request and run on one machine, so the scenarios prove the timeout and status behaviour and not the behaviour of real networks. Mitigation: the decisions are made for the conditions the mocks represent, and the revisit conditions below name the evidence that would change them.
- Risk: The margin between the shared deadline and the HTTP backstop is a constant. Mitigation: it only affects how soon abandoned calls end and never the reported status or the time bound, and a scenario with all providers slow checks the statuses.

### Revisit when

- **Timeout model:** a provider has a legitimate response time above the timeout, so that a per-provider budget is needed, or abandoned calls hold enough threads or connections that the 2 s backstop is too long.
- **Retries:** real providers show transient failures that a second attempt within the deadline would fix, their contract allows idempotent repeated searches, and their capacity can take the extra load.
- **Circuit breaker:** slow or failing providers saturate threads or connections across concurrent searches, the number of providers grows, or the time budget of a search shrinks below the timeout.
- **Metrics:** a metrics backend or alerting is added, or failure rates and latency have to be tracked over time or reported against an agreement.
- **Response:** clients need a partial or stale answer on total failure (spec 019 adds a stale fallback), or a public API standard asks for a different status.

## Rejected alternatives

- Option 1B (HTTP timeout equal to the search timeout): rejected. The integration scenarios showed that it makes the second and later slow providers `FAILED` instead of `TIMED_OUT`.
- Option 1C (separate timeout per provider): rejected. It makes the total time harder to bound and no provider needs it today.
- Option 2B (one bounded retry): rejected. It helps only fast failures, can double the load on a failing provider and cannot be validated against real failure patterns with the mocks.
- Option 3B (per-provider circuit breaker): rejected. It adds shared state and tuning for a small gain with three providers called in parallel under a bounded search time.
- Option 4B (counters and latency): rejected for now. No monitoring stack would consume the data and the logs are enough.
- Option 5A (HTTP 200 on total failure): rejected. It forces every client to inspect the `providers` array to tell a failed search from a route with no flights.
- Option 5C (HTTP 502): rejected. 502 means an invalid upstream response, which does not describe timeouts or refused calls, and it suggests a gateway fault and not a temporary condition.
