# Timeouts at volume (spec 016, task 8.6)

`SEARCH_PROVIDER_TIMEOUT` (Provider_Timeout) and `RESULT_STORE_SINGLE_FLIGHT_WAIT` (Single_Flight_Wait) of the large presets.

## Values

| Profile | Measured miss | Provider_Timeout | Single_Flight_Wait |
|---|---|---|---|
| small (default, spec 015) | n/a | `PT6S` | `PT15S` |
| 100k | 4.39 s (`streaming-report-100k-2026-12-13.md`, small stored set) | `PT20S` | `PT40S` |
| 1m | 5.79 s on the harness (`streaming-report-1m-2026-12-13.md`, small stored set); ~45.8 s with 3 x 1M offers per Provider (`MemoryBoundSlowTest`, `tuning-notes-bulk-write-2026-12-13.md`) | `PT60S` | `PT150S` |

## What each timeout covers

A miss has three phases. The 1m figures are from the 3 x 1M run.

| Phase | 1m time | Covered by Provider_Timeout | Covered by Single_Flight_Wait |
|---|---|---|---|
| Fetch, parse, validate, write to staging, per Provider (shared deadline) | ~20-23 s | yes | yes |
| Deduplication and ready (`PostgresResultSetWriter.complete`) | ~22.5 s | **no** | yes |
| First Page read from the store | small (index read) | **no** | yes |

The Provider_Timeout bounds the time from the start of the search to the end of each Provider's last staged Offer (requirement 10.1). Once all Providers have finished or been cut off, the deadline no longer applies, so the set-based deduplication and the first Page run unbounded by it. Only the Follower's Single_Flight_Wait limits how long other callers wait for that work.

## Reasoning

- Provider_Timeout: about 2.7x the covered phase at 1m (~22 s), and about 4.5x the whole miss at 100k. A slower host or disk should still pass. A larger value only delays the `TIMED_OUT` report of a stuck Provider.
- Single_Flight_Wait: it must exceed the worst time a Leader can take, which is the Provider_Timeout plus the uncovered phases: 60 s + ~22.5 s + the first Page, about 83 s at 1m. 150 s gives about 1.8x margin on that worst case and about 3.3x the measured miss. At 100k, 20 s plus a few seconds of dedup is far below 40 s.
- The wait is always above the Provider_Timeout. If it were not, a Follower could give up while the Leader is still inside its legal deadline.
- A Follower whose wait elapses is answered as in spec 015 (requirement 10.5).

## Limits

The 1m phase times come from one machine and one run of `MemoryBoundSlowTest`. The harness miss times (4.39 s and 5.79 s) are on small stored sets and are not the 3 x 1M miss. The final validation (task 9.1) re-measures both.

## Test

`ProviderTimeoutStagingTest` (Postgres on Testcontainers): a Provider that stages several Chunks and then passes the deadline is reported `TIMED_OUT`, its staging rows are removed, and the Provider that finished is stored. The test exposed that the discard ran on the cancelled thread with its interrupt flag set, so the delete could not connect and left the rows. `PostgresResultSetWriter.Intake.discard` now clears the flag for the delete and restores it.
