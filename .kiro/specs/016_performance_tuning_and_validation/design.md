# Design Document: Performance tuning and validation

## Overview

Spec 016 makes the Miss_Path work at 1M offers per Provider inside a 512 MB heap, and proves it with a repeatable benchmark. It follows the order of the roadmap: harness and Targets first, a Baseline_Run of the current code, then the large-volume changes, then tuning from measurements, then the final validation runs.

Today a miss holds the whole body as a `String`, the full `List<ProviderOffer>` per Provider, the validated list, the `CheapestOffers` map and the priced list, and `ResultSet.offers()` again. At 3M raw offers that is several GB, so the heap bound cannot be met by tuning alone. The design therefore changes the shape of the Miss_Path, not just its constants.

Key decisions (recorded in ADR 0014):

1. **Streaming ingestion.** `HttpFlightProvider` reads the response as an `InputStream`. Each parser (Jackson streaming for Alpha, StAX for Beta, line reading for Gamma) pushes each `ProviderOffer` to a consumer. No new dependency.
2. **One engine, two collectors.** `SearchFlights` keeps the deadline, validation and markup. Where the offers go is decided by a per-Provider `OfferIntake`. The in-memory intake reproduces today's behaviour (store disabled, store unavailable at start, small volumes). The store intake streams to Postgres.
3. **Staging and set-based deduplication.** Each Provider writes its offers to `offer_staging` in Chunks. When all Providers have finished, one transaction selects the cheapest row per Itinerary_Id with `select distinct on (id)`, inserts the offer and carrier rows, marks the set ready and deletes the staging rows of the set. The Cheapest_Rule is expressed as the sort order `base_price, provider_rank, seq`.
4. **A Provider that does not finish contributes nothing.** The ready statement reads only the staging rows of Providers whose outcome is `SUCCESS`, so correctness does not depend on the best-effort delete of the rows of a failed Provider.
5. **The Backend does not keep the live result on the store path.** After `complete`, the first Page is read from the store exactly as on a hit. A failure after streaming started answers 503 `SEARCH_UNAVAILABLE`. A failure to start the set falls back to the in-memory path, guarded by an In_Memory_Limit.
6. **Measure, then tune.** Indexes, the staging table (logged or unlogged), `ANALYZE` after load, pool size, Chunk_Size and partitioning are decided by recorded before and after numbers, with the decision rules below.

## Architecture

```mermaid
flowchart LR
  UI[Search_API] --> C[CachedFlightSearch]
  C -->|hit| S[(Postgres)]
  C -->|miss| E[SearchFlights engine]
  E -->|one call per Provider| P[HttpFlightProvider + Streaming_Parser]
  P -->|offer by offer| V[validate]
  V --> I{OfferIntake}
  I -->|store enabled| W[ResultSetWriter port]
  I -->|disabled or fallback| M[in-memory intake]
  W --> A[Postgres_Adapter]
  A -->|chunks| ST[(offer_staging)]
  A -->|complete: distinct on id| O[(offer, offer_carrier)]
  C -->|first Page| O
```

Miss sequence on the store path:

```mermaid
sequenceDiagram
  participant C as CachedFlightSearch
  participant E as SearchFlights
  participant W as ResultSetWriter
  participant DB as Postgres
  C->>W: begin(key) inserts result_set building
  C->>E: searchInto(search, writer)
  par each Provider
    E->>W: open(provider) intake
    loop each offer
      E->>E: validate, mark up
      E->>W: accept(priced)
      W->>DB: insert chunk into offer_staging
    end
    E->>W: commit() or discard()
  end
  E-->>C: provider outcomes
  alt Total_Failure
    C->>W: abort() delete set
  else
    C->>W: complete(outcomes, createdAt, expiresAt)
    W->>DB: one transaction: dedupe into offer, offer_carrier, provider_status, ready, delete staging
    C->>DB: readPage(first Page)
  end
```

The package boundaries of spec 012 are unchanged. The domain gets two ports (`ResultSetWriter`, `OfferIntake`) expressed in domain terms. The Postgres_Adapter implements them. Wiring stays at the composition root.

## Components and Interfaces

### Domain (`com.ota.domain`)

```java
/** Receives the offers of one Provider on one Miss_Path. Used by one thread. */
public interface OfferIntake {
    void accept(ProviderOffer offer);   // already validated
    void commit();                      // the Provider finished: flush and keep
    void discard();                     // the Provider failed, timed out or was cancelled: drop what was taken
}

/** Port for the streaming write of one Result_Set. */
public interface ResultSetWriter {
    StoredOfferIntake open(ProviderId provider);   // priced offers, buffered in Chunks by the adapter
    ReadySetRef complete(List<ProviderOutcome> outcomes, Instant createdAt, Instant expiresAt);
    void abort();                                  // remove the building set and all its rows
}

public interface StoredOfferIntake {               // same operations on PricedItinerary
    void accept(PricedItinerary offer);
    void commit();
    void discard();
}
```

- `ResultStore` gains `ResultSetWriter begin(SearchKey key, Instant now)`. `save(ResultSet)` stays and is implemented on top of the writer, so the fixtures and tests of earlier specs keep one write implementation.
- `FlightProvider` gains `default void stream(FlightSearch search, Consumer<ProviderOffer> sink)` that calls `search(search)` and feeds the sink. `HttpFlightProvider` overrides it with the streaming read and implements `search(search)` by collecting `stream(...)`. Existing fakes need no change.
- `SearchFlights` keeps `search(FlightSearch)` returning an `AggregatedResult` through the in-memory intake, and adds `List<ProviderOutcome> searchInto(FlightSearch, ResultSetWriter)`. Both use one private engine. For each Provider the engine opens an intake, runs `provider.stream` on a virtual thread with a consumer that validates and passes the offer on, then calls `commit()` on success and `discard()` on any failure, timeout or interrupt. The shared deadline, outcomes and logging are unchanged. The elapsed time of an attempt includes `commit()`, so the Provider_Timeout covers the last write (requirement 10.1).
- `InMemoryOfferIntake` keeps the offers of one Provider. After all Providers committed, the engine concatenates them in Provider order and applies `CheapestOffers.select` and the markup, which is exactly today's result. A shared counter enforces `search.max-in-memory-offers`; the Provider that crosses it throws `InMemoryLimitExceededException` and ends `FAILED`.
- `CachedFlightSearch.miss` becomes: re-check the store (spec 015), try `store.begin`. On `RuntimeException` log and run the in-memory live search as in spec 012. Otherwise call `searchInto`. A Total_Failure calls `abort()` and returns `FlightOutcome.Live(AggregatedResult(empty, outcomes), empty)`, so the stale path of spec 015 is unchanged. Otherwise `complete(...)` returns the `ReadySetRef` and the outcome is `FlightOutcome.Stored`. A failure after `begin` calls `abort()` and throws `PageUnavailableException`, which the web adapter already maps to 503 `SEARCH_UNAVAILABLE`.
- `PricedItinerary.of(offer, markup)` is applied at the engine boundary for the store intake, so the adapter receives priced offers and never sees the markup.

### Infrastructure

- `HttpFlightProvider` reads through `RestClient.exchange(...)` and hands the response `InputStream` to the parser, replacing the `String`-returning `ProviderHttpApi` proxy for the search call. The status handling stays: a non-2xx status becomes `ProviderCommunicationException`, an I/O error before or during the body becomes `ProviderCommunicationException`, a parse error becomes `ProviderParsingException`. ADR 0003 receives an amendment. Closing the stream on cancel releases the connection.
- `ProviderPayloadParser` gains `void parse(InputStream body, Consumer<ProviderOffer> sink)`. The old `List<ProviderOffer> parse(String)` stays for tests and is implemented by collecting a stream parse of the string. A shared `ParsingSupport` keeps the error messages and paths of spec 002.
  - Alpha: Jackson `JsonParser` token stream, one array element at a time, building each offer from a small `JsonNode` of that element only.
  - Beta: the existing StAX reader over the `InputStream`, emitting the offer at each closing element.
  - Gamma: `BufferedReader` over the stream, one line at a time, grouped by offer id as today.
- `PostgresResultStore.begin` inserts the `result_set` row as `building` and returns a `PostgresResultSetWriter`. Its intake buffers `Chunk_Size` rows and writes them with `batchUpdate` (one transaction per Chunk, `reWriteBatchedInserts=true` already set). It computes `provider_rank` from the `ProviderId` ordinal, a per-intake `seq`, and the carrier array with the existing `OfferRowMapper.carriersOf`.
- `complete` runs in one transaction. The statements, in order:

```sql
insert into offer (result_set_id, id, final_price, base_price, currency, markup_percent,
                   provider, provider_offer_id, segments)
select distinct on (id) result_set_id, id, final_price, base_price, currency, markup_percent,
       provider, provider_offer_id, segments
  from offer_staging
 where result_set_id = ? and provider = any (?)        -- providers with SUCCESS
 order by id, base_price, provider_rank, seq;

insert into offer_carrier (result_set_id, offer_id, carrier_code, final_price)
select o.result_set_id, o.id, c.code, o.final_price
  from offer o
  join offer_staging s on s.result_set_id = o.result_set_id and s.id = o.id
                      and s.provider = o.provider and s.provider_offer_id = o.provider_offer_id
 cross join lateral unnest(s.carriers) as c(code)
 where o.result_set_id = ?;

-- provider_status rows, then:
update result_set set status = 'ready', offer_count = (select count(*) from offer where result_set_id = ?) where id = ?;
delete from offer_staging where result_set_id = ?;
```

  The exact text of the second statement is settled by the plan measurements in tasks 8.2 and 8.3. A short spike there compares it with carrying the carriers from the deduplicated staging row through a CTE, and keeps the cheaper one.
- `ResultStoreProperties` gains `chunkSize` (default 1000, the current constant) and `database.poolSize` (default 10, the Hikari default). `ResultStoreConfiguration` validates both with the pattern of spec 015 and passes them on. `SearchProperties` gains `maxInMemoryOffers` (default 500,000).
- `ExpiredResultSetCleanup` is unchanged. A building set that was abandoned has an `expires_at` set at `begin` (now plus the partial TTL), so the existing job removes it and, by cascade, its staging rows.

### Observability

`CachedFlightSearch` and the engine log one INFO line per miss with the Search_Key, the offers received per Provider, the offers stored and the milliseconds of each phase (fetch and parse plus staging, dedupe and ready, first Page). A second INFO line per search says `source=store` or `source=live`. The harness counts these lines. No metrics library is added.

### Benchmark harness (`perf/`)

- `perf/run.sh <profile>`: starts the stack with `presets/volume-<profile>.env`, waits for health, runs the k6 scenarios from a pinned `grafana/k6` image, samples `docker stats` to a CSV, runs `perf/sql/explain.sql` through `psql` in the Postgres container, collects the backend log lines and writes `docs/performance/report-<profile>-<date>.md`.
- Scenarios in `perf/k6/`: `cold.js` (one cold search, miss time), `first-page.js` (repeated first Page on the stored set, hit latency), `keyset.js` (filtered keyset traversal with max price and carrier), `stampede.js` (concurrent identical cold searches).
- Fixed route, date and seeds, taken from the profile. Percentiles come from k6 summary export.
- `perf/sql/explain.sql` runs `EXPLAIN (ANALYZE, BUFFERS)` of the exact page queries of `PostgresResultStore.filteredPageSql` on the largest stored set.

### Volume profiles (`presets/`)

`presets/volume-100k.env` and `presets/volume-1m.env` set `MOCK_ITINERARIES_PER_DAY`, the Mock heap (`MOCK_JAVA_OPTS`), the Backend heap (`BACKEND_JAVA_OPTS`, `-Xmx512m` for 1m), container memory limits, `SEARCH_PROVIDER_TIMEOUT` and `RESULT_STORE_SINGLE_FLIGHT_WAIT`. `docker-compose.yml` reads them with defaults equal to today's `small` values (`${MOCK_ITINERARIES_PER_DAY:-1}` for both min and max, empty Java options, spec 015 timeouts). The compose file currently has `1000000` written into the three Mock services; this spec replaces that literal with the variable so the default start is the `small` profile.

The Mock builds each response as one `String` (`JsonFlightWriter` and its siblings). If the Baseline_Run shows that the Mock needs an unreasonable heap for 1M, the writers change to write to the response `OutputStream` in the Mock, with no change to the payload format. That change is taken only on that evidence (task 2.3).

## Data Models

New migration `V3__streaming_staging.sql` (the final content depends on the measurements, the listed items are the baseline):

```sql
create table offer_staging (
    result_set_id     uuid           not null references result_set (id) on delete cascade,
    provider          text           not null,
    provider_rank     smallint       not null,     -- ProviderId ordinal: ties go to the lowest
    seq               bigint         not null,     -- arrival order within the provider
    id                text collate "C" not null,    -- Itinerary_Id
    final_price       numeric(12, 2) not null,
    base_price        numeric(12, 2) not null,
    currency          char(3)        not null,
    markup_percent    numeric(7, 3)  not null,
    provider_offer_id text           not null,
    segments          jsonb          not null,
    carriers          text[]         not null
);
```

No index on `offer_staging`: it is write-once, read-once, and the dedupe sorts it. A logged table is the baseline. Tuning candidates, each adopted only on a recorded gain: `unlogged`, `work_mem` for the ready transaction (`set local`), an index on `(result_set_id, id, base_price, provider_rank, seq)`, and `analyze` after load.

Index review (requirement 8). Every index is listed with the query that uses it in `docs/performance`:

| Index or constraint | Used by | Expected outcome |
|---|---|---|
| `offer` primary key `(result_set_id, id)` | Join from the carrier path, uniqueness of an itinerary in a set | Kept |
| `offer_keyset_idx (result_set_id, final_price, id)` | First Page and filtered keyset without carrier | Kept |
| `offer_carrier` primary key | Uniqueness of a carrier row | Candidate to drop if only the keyset index is read and the cascade is the only other user |
| `offer_carrier_keyset_idx` | Filtered by carrier | Kept |
| `result_set_lookup_idx`, `result_set_expiry_idx` | Key lookup, cleanup | Kept |

A drop goes in `V4__drop_unused_indexes.sql` only with a recorded plan and write-time comparison. The cascade delete of `offer_carrier` runs through its foreign key to `offer`, so a replacement access path for that delete is part of the evidence.

Partitioning decision rule. Baseline is `delete from result_set` with the cascades. Partitioning `offer`, `offer_carrier` and `offer_staging` by creation time (so an expired set drops with its partition) is adopted only if, at 1M offers, either (a) the cascade delete of one expired set takes more than 30 s, or (b) the p95 of first-Page reads on another stored set while it runs exceeds the 200 ms Target. Otherwise the ADR records the measured numbers and that partitioning was not adopted. If adopted, it needs a `created_on` column in the child tables and a migration plan, and gets its own task and ADR section.

## Error Handling

| Situation | Behaviour |
|---|---|
| A Provider payload is malformed at any position | `ProviderParsingException`, its intake is discarded, outcome `FAILED`, other Providers unaffected |
| A Provider times out or is cancelled mid-stream | The stream is closed, the intake is discarded, outcome `TIMED_OUT`, its staging rows are excluded by the ready statement and deleted best effort |
| A Provider fails with HTTP error or I/O error | `ProviderCommunicationException`, same discard |
| All Providers fail | `abort()` deletes the building set, the stale policy of spec 015 applies |
| `begin` fails | Logged, in-memory live search answers as in spec 012, bounded by the In_Memory_Limit |
| A Chunk write or `complete` fails | `abort()` best effort, `PageUnavailableException`, 503 `SEARCH_UNAVAILABLE`. A failed `abort()` leaves a building set that expires and is cleaned |
| In-memory intake crosses the limit | `InMemoryLimitExceededException` inside that Provider's call, outcome `FAILED`, logged with the limit |
| A Follower waits longer than the Single_Flight_Wait | `FlightWaitTimeoutException`, 503, unchanged from spec 015 |
| `chunk-size`, `pool-size` or `max-in-memory-offers` invalid | Startup fails with a message naming the setting |

The engine only discards intakes of Providers that did not succeed. A `discard()` that itself fails is logged and never changes the outcome.

## Testing Strategy

Property tests follow the project's seeded JUnit pattern with at least 100 seeds. No new test library is added (requirement 12.5). Postgres tests use Testcontainers as in spec 012.

| Level | What | Requirements |
|---|---|---|
| Property | The six properties below | 4.2, 4.3, 5.1, 5.2, 5.3, 6.1, 6.3, 9.2, 10.2 |
| Parser examples | Offers arrive before the reader is exhausted, empty payload, truncated payload, cancel closes the response, HTTP status and I/O errors | 4.1, 4.4, 4.5, 4.6 |
| Engine examples with fakes | Commit and discard per outcome, deadline discards a slow Provider, `begin` failure falls back, failure after the first Chunk aborts and answers 503, in-memory limit boundary, first Page of a miss read from the store, stale path unchanged | 5.4, 5.6, 5.8, 5.9, 5.10, 5.11, 10.1, 10.5 |
| Adapter integration (Postgres) | Total failure leaves no rows, staging removed at ready, abandoned building set cleaned with staging, migration from the V2 schema with data, `V3` and `V4` apply, plan tests of specs 013 and 014 pass unchanged | 5.5, 6.4, 6.5, 6.6, 8.2, 8.3, 8.4 |
| Slow tagged tests (`-Pslow`) | 1M-offer set: first Page and filtered keyset plan and timing, cleanup of 1M, statistics after ready give the intended plan, Mock 1M subset and heap | 3.1, 3.2, 7.1 to 7.4, 9.4 |
| Memory-bound integration (slow) | Backend with `-Xmx512m` against three Mocks at 1m completes a cold search | 5.7 |
| Harness runs | `perf/run.sh` at `100k` and `1m` produce the report and the explain output | 1.x, 2.x, 7.5, 9.3, 9.5, 10.3, 11.x |
| Smoke | `docker compose config` for the default and each preset matches requirement 1; ArchUnit for domain independence; the full existing suite | 1.3 to 1.6, 12.1 to 12.4 |

The slow tests are tagged and excluded from the default run with the same mechanism as the `spike` tag in `backend/pom.xml`. The numeric Targets are judged on the compose stack by the harness, not on Testcontainers.

Run order of the work (see tasks): harness, Baseline_Run at 100k and 1M, streaming and staging, tuning, final runs. The Baseline_Run of the current code at 1M is expected to fail with an out-of-memory error or a timeout. That result is recorded as the baseline.

## Correctness Properties

*A property is a characteristic that holds for all valid inputs. Each one below maps to one seeded property test.*

### Property 1: Streaming parse equals list parse

*For any* list of valid offers and for each payload format (Alpha, Beta, Gamma), writing the offers with the test writer and parsing the bytes with the Streaming_Parser delivers exactly the same offers in the same order as the list parser of spec 002.

**Validates: Requirements 4.2**

### Property 2: A malformed payload leaves no offers from its Provider

*For any* valid payload and any single defect injected at any position, the Provider call throws `ProviderParsingException`, the Offer_Intake of that Provider receives `discard()` and never `commit()`, and the aggregated result contains no offer from that Provider.

**Validates: Requirements 4.3**

### Property 3: Chunks are bounded

*For any* sequence of offers of any length and any Chunk_Size of at least 1, no write issued by the Postgres_Adapter for one intake contains more than Chunk_Size rows, and the rows written equal the offers accepted.

**Validates: Requirements 5.1, 6.1**

### Property 4: The stored set equals the Cheapest_Rule reference, whatever the arrival order

*For any* offers from several Providers, any interleaving of their arrival and any Chunk_Size, the offers of the ready Result_Set equal `CheapestOffers.select` of the same offers with the markup applied, compared as a set ordered by price then id.

**Validates: Requirements 5.2, 5.4**

### Property 5: A Provider that does not finish contributes nothing

*For any* offers from several Providers and any choice of Providers that fail, time out or are discarded after any number of accepted offers, the ready Result_Set equals the Cheapest_Rule reference computed over the Providers that committed only, and no Staging_Rows of the set remain.

**Validates: Requirements 5.3, 10.2**

### Property 6: Invalid sizing settings fail startup with their name

*For any* missing, zero or negative value of `result-store.chunk-size` or `result-store.database.pool-size`, startup fails with a message that contains the name of that setting.

**Validates: Requirements 6.3, 9.2**
