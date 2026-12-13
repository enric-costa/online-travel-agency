# Design Document: Cached search results

## Overview

A repeated search is answered from a Postgres Result_Store instead of calling the Providers, until the TTL of the stored Result_Set expires. The flow is cache-aside, implemented as a decorator over the search use case. The live aggregation, deduplication, validation and pricing do not change.

Key decisions:

- **Search port.** The controller depends on a new domain interface `FlightSearcher`. The existing `SearchFlights` class implements it unchanged, and a new `CachedFlightSearch` decorates it. Existing tests that build or mock `SearchFlights` keep compiling.
- **Result store port.** `ResultStore` is a domain interface in domain terms: find a ready set by key, read a bounded first page, save a set. Keyset methods are added by spec 013, filters by spec 014.
- **Postgres with explicit wiring.** The adapter uses `spring-jdbc` (`JdbcClient`), HikariCP and the Flyway API, wired in one configuration class. The Boot JDBC and Flyway starters are not added, so no DataSource auto-configuration exists. With `result-store.enabled=false` the application starts with no database, as Requirement 9.3 asks.
- **Time is a parameter.** `CachedFlightSearch` reads an injected `Clock` and passes `now` to the store. Expiry is decided by the application clock, never by `now()` in SQL, so TTL tests use a controllable clock.
- **Save protocol.** The set is inserted as `building`, its rows are inserted in chunks, and only then is it updated to `ready`. A `building` set is never read. An abandoned `building` set is removed by the cleanup job through `expires_at`.
- **The stored set is the aggregation output.** `CachedFlightSearch` saves exactly what `SearchFlights.search` returns (validated, one cheapest offer per itinerary, markup applied) and never re-prices or filters it. The markup percent is `pricing.markup-percent` (default 5) and is stored with each offer. An end-to-end test over the mocks, which produce duplicates and invalid itineraries, proves it.
- **Failure of the store never fails a search.** Read and save errors are logged and the search answers from the live aggregation.
- **Ordering uses byte order.** The itinerary id column uses `COLLATE "C"`, so SQL order equals Java `String.compareTo` order for the ASCII ids. The first answer (sorted in memory) and a cached answer (sorted by the index) are therefore identical.
- **Carriers in a child table.** `offer_carrier` holds one row per distinct carrier of an offer, so spec 014 can filter on any carrier. The carrier index itself is added in 014. The choice is recorded in an ADR because it is material.

## Architecture

```mermaid
flowchart TD
  C[ItinerariesController] --> FS[FlightSearcher port]
  FS -.implemented by.-> CFS[CachedFlightSearch]
  CFS -->|miss| SF[SearchFlights live aggregation]
  CFS --> RS[ResultStore port]
  RS -.implemented by.-> PG[PostgresResultStore]
  PG --> DB[(Postgres)]
  CL[ExpiredResultSetCleanup] --> PG
  SF --> P[Providers Alpha, Beta, Gamma]
```

Dependencies point toward the domain. `FlightSearcher`, `ResultStore`, `CachedFlightSearch`, `SearchKey`, `ResultSet`, `ResultTtl` live in `com.ota.domain`. The adapter, properties, migrations and cleanup live in `com.ota.infrastructure.store`.

Request flow with the store enabled:

```mermaid
sequenceDiagram
  participant API as ItinerariesController
  participant C as CachedFlightSearch
  participant S as ResultStore
  participant L as SearchFlights
  API->>C: search(FlightSearch)
  C->>S: findReady(key, now)
  alt ready set found
    C->>S: firstPage(ref, bound)
    S-->>C: offers
    C-->>API: AggregatedResult(offers, stored statuses)
  else miss, expired, building or store error
    C->>L: search(FlightSearch)
    L-->>C: AggregatedResult
    alt at least one provider succeeded
      C->>S: save(ResultSet with expiry by completeness)
    end
    C-->>API: AggregatedResult(first N offers, statuses)
  end
```

When the store is disabled, no `CachedFlightSearch` bean exists and the controller receives `SearchFlights` directly. Behaviour equals spec 011.

## Components and interfaces

### Domain (`com.ota.domain`)

```java
public interface FlightSearcher {
    AggregatedResult search(FlightSearch search);
}

/** date + origin + destination, with origin and destination upper case. */
public record SearchKey(LocalDate date, String origin, String destination) {
    public static SearchKey of(FlightSearch search);
}

/** A result set to store: key, offers after pricing, provider outcomes, creation and expiry. */
public record ResultSet(SearchKey key, List<PricedItinerary> offers, List<ProviderOutcome> outcomes,
                        Instant createdAt, Instant expiresAt) {
    public boolean isPartial();                       // some outcome not SUCCESS and some SUCCESS
    public static ResultSet of(SearchKey key, AggregatedResult result, Instant createdAt, ResultTtl ttl);
}

/** Reference to a ready set: enough to read its pages and report its statuses. */
public record ReadySetRef(UUID id, List<ProviderOutcome> outcomes, int offerCount, Instant expiresAt) { }

public interface ResultStore {
    Optional<ReadySetRef> findReady(SearchKey key, Instant now);
    List<PricedItinerary> firstPage(ReadySetRef set, int limit);
    void save(ResultSet set);
}

public record ResultTtl(Duration complete, Duration partial) {
    public Instant expiresAt(Instant createdAt, boolean partial);
}

/** Order of offers: final price ascending, then itinerary id ascending. */
public final class OfferOrder {
    public static final Comparator<PricedItinerary> BY_PRICE_THEN_ID;
    public static List<PricedItinerary> firstOf(List<PricedItinerary> offers, int limit);
}

public final class CachedFlightSearch implements FlightSearcher {
    public CachedFlightSearch(FlightSearcher live, ResultStore store, ResultTtl ttl, int responseBound, Clock clock);
}
```

`CachedFlightSearch.search` follows the flow above. It rethrows `SearchInterruptedException` and any live search failure unchanged, and catches `RuntimeException` only around the store calls. A total failure is returned unchanged (the controller turns it into the 503 of spec 010) and is not saved.

`SearchFlights` gains `implements FlightSearcher`. `ItinerariesController` takes a `FlightSearcher`.

### Infrastructure (`com.ota.infrastructure.store`)

| Class | Responsibility |
|---|---|
| `ResultStoreProperties` | Binds `result-store.enabled`, `complete-ttl`, `partial-ttl`, `response-bound`, `cleanup-interval` and `database.url`, `username`, `password`. |
| `ResultStoreConfiguration` | Active only when `result-store.enabled=true`. Validates settings (messages name the setting), creates the Hikari `DataSource`, runs Flyway, and wires `PostgresResultStore`, `Clock`, `ResultTtl`, `CachedFlightSearch` (marked `@Primary`) and the cleanup job. |
| `PostgresResultStore` | Implements `ResultStore` with `JdbcClient`. |
| `OfferRowMapper` | Maps a `PricedItinerary` to and from an `offer` row. Segments are stored as `jsonb` and parsed with Jackson. |
| `ExpiredResultSetCleanup` | Scheduled with a fixed delay (`cleanup-interval`). Calls `deleteExpired(now)` on the adapter. |

`PostgresResultStore` has one extra public method, `deleteExpired(Instant now)`, that is not in the port. The cleanup job is infrastructure and needs no domain meaning.

`SearchConfiguration` keeps creating the live `SearchFlights` bean. `ResultStoreConfiguration` adds the `@Primary` `CachedFlightSearch`, so `FlightSearcher` injection resolves to the decorator and `SearchFlights` injection resolves to the live bean.

### Adapter operations

- `findReady`: select the newest set with the key, `status = 'ready'` and `expires_at > now`, ordered by `created_at desc`, limit 1. Load its provider statuses.
- `firstPage`: `select ... from offer where result_set_id = ? order by final_price, id limit ?`. It uses the keyset index.
- `save`: (1) insert `result_set` as `building` with `expires_at` already set and commit. (2) Insert `offer`, `offer_carrier` rows in batches of 1,000 (`reWriteBatchedInserts=true` in the JDBC URL), one transaction per batch. (3) Insert `provider_status` rows. (4) Update the set to `ready` with the offer count. If any step fails, delete the set best effort and rethrow.
- `deleteExpired`: delete from `result_set` where `expires_at <= now`. Foreign keys with `on delete cascade` remove offers, carriers and statuses.

## Data models

```mermaid
erDiagram
  result_set ||--o{ offer : contains
  result_set ||--|{ provider_status : reports
  offer ||--|{ offer_carrier : "operated by"
  result_set {
    uuid id PK
    date search_date
    char3 origin
    char3 destination
    text status "building or ready"
    boolean partial
    int offer_count
    timestamptz created_at
    timestamptz expires_at
  }
  offer {
    uuid result_set_id PK,FK
    text id PK "itinerary id, collate C"
    numeric final_price "scale 2"
    numeric base_price "scale 2"
    char3 currency
    numeric markup_percent
    text provider "winning provider"
    text provider_offer_id
    jsonb segments
  }
  offer_carrier {
    uuid result_set_id PK,FK
    text offer_id PK,FK
    text carrier_code PK
  }
  provider_status {
    uuid result_set_id PK,FK
    text provider PK
    text status
    bigint elapsed_ms
  }
```

Migration `V1__result_store.sql` creates the four tables and these indexes:

- `offer` primary key (`result_set_id`, `id`).
- Keyset index `offer_keyset_idx` on `offer` (`result_set_id`, `final_price`, `id`).
- Lookup index `result_set_lookup_idx` on `result_set` (`search_date`, `origin`, `destination`, `created_at desc`) where `status = 'ready'`.
- Cleanup index `result_set_expiry_idx` on `result_set` (`expires_at`).

`offer_carrier` has its primary key and a foreign key to `offer` only. Spec 014 adds the carrier index. Whether to denormalise the price into it is a 014 decision.

Domain `ResultSet` and `ReadySetRef` are the only types that cross the port. Rows, JSON and SQL types stay in the adapter.

### Configuration

| Setting | Environment variable | Default |
|---|---|---|
| `result-store.enabled` | `RESULT_STORE_ENABLED` | `true` |
| `result-store.complete-ttl` | `RESULT_STORE_COMPLETE_TTL` | `PT5M` |
| `result-store.partial-ttl` | `RESULT_STORE_PARTIAL_TTL` | `PT30S` |
| `result-store.response-bound` | `RESULT_STORE_RESPONSE_BOUND` | `25` |
| `result-store.cleanup-interval` | `RESULT_STORE_CLEANUP_INTERVAL` | `PT1M` |
| `result-store.database.url` | `RESULT_STORE_DB_URL` | `jdbc:postgresql://localhost:5432/ota?reWriteBatchedInserts=true` |
| `result-store.database.username` / `password` | `RESULT_STORE_DB_USER` / `RESULT_STORE_DB_PASSWORD` | `ota` / `ota` |

The Compose_Stack sets the URL to the `postgres` service and `RESULT_STORE_ENABLED=true`. The backend test resources set `result-store.enabled=false` in `src/test/resources/application.properties`, so existing tests need no database.

### Compose

A `postgres:17-alpine` service with a named volume, `POSTGRES_DB`, `POSTGRES_USER` and `POSTGRES_PASSWORD`, and a `pg_isready` healthcheck. The `backend` service gets `depends_on: postgres: condition: service_healthy`.

### Dependencies

Added to `backend/pom.xml`, all versions managed by the Spring Boot 4.2.0 BOM: `org.postgresql:postgresql`, `com.zaxxer:HikariCP`, `org.springframework:spring-jdbc`, `org.flywaydb:flyway-core`, `org.flywaydb:flyway-database-postgresql`. For tests: `org.testcontainers:testcontainers-postgresql` and `org.testcontainers:testcontainers-junit-jupiter`. The comment in the pom that says there is no persistence dependency is replaced.

## Error handling

| Situation | Behaviour |
|---|---|
| Store read fails | Log at WARNING with search key and cause, run the live search. |
| Store save fails | Log at WARNING with cause, best-effort delete of the set, answer from the live result. |
| Every provider failed | Do not save. Return the live result, so the controller answers 503 as in spec 010. |
| Set is `building`, expired or absent | Miss. |
| Invalid TTL, bound or cleanup interval | The context fails at startup with a message such as `result-store.complete-ttl must be a positive duration but was 'PT0S'`. |
| Database unreachable at startup, store enabled | The context fails at startup (Flyway cannot run). Compose avoids it with the healthcheck. |
| Cleanup fails | Log and retry at the next interval. |

Interrupts from the live search keep their existing behaviour.

## Testing strategy

The project uses seeded generators and JUnit parameterised tests with 100 or more cases for properties, with no property-testing library. The same style is used here.

- **Unit and property tests (domain, no database):** `SearchKey`, `ResultTtl`, `ResultSet.isPartial`, `OfferOrder` and `CachedFlightSearch` over a fake `ResultStore` and a fake `FlightSearcher` with a controllable `Clock`.
- **Adapter integration tests (Testcontainers Postgres, `postgres:17-alpine`):** migration applies to an empty database and the schema has the tables, primary keys and indexes; save and read round trip; `building` set is not found; expired set is not found; newest ready set wins; `deleteExpired` removes sets and their rows; carriers are stored for every distinct carrier.
- **Wiring tests:** the enabled context wires `CachedFlightSearch` as the controller dependency and the disabled context wires `SearchFlights` and has no `DataSource`. Invalid settings fail with the setting name.
- **End-to-end integration with the mocks:** a repeated search within the TTL makes no provider call (count the calls on the mocks), a search after expiry calls them again, and a partial result keeps and returns its statuses. A mutable `Clock` replaces the system clock in these tests.
- **ArchUnit:** the domain has no dependency on `com.ota.infrastructure..`, Spring, the JDBC driver, Flyway or Hikari. The existing rules already cover Spring and infrastructure. Rules are added for `org.postgresql..`, `org.flywaydb..` and `com.zaxxer..`.
- **Smoke:** `docker compose up --build` starts Postgres, applies the migration, and the backend is healthy.
- **Stored offers are the aggregation output:** with the real aggregation over the mocks, the stored rows have unique itinerary ids, contain no offer rejected by validation, and each `final_price` equals the markup applied to its `base_price`.
- **Review:** the ADR against the access patterns of Requirement 1.
- Existing tests that read the controller field type (`ItinerariesWiringTest`) are adapted to `FlightSearcher`.

## Correctness Properties

*A property is a characteristic that holds for all valid inputs. Each one below is run over at least 100 seeded generated cases.*

### Property 1: Search key equivalence

*For any* two searches, their Search_Keys are equal if and only if their dates are equal and their origins and destinations are equal ignoring letter case.

**Validates: Requirements 2.1, 2.2, 2.3**

### Property 2: Expiry follows completeness

*For any* creation instant, any pair of positive TTLs and any partial flag, the expiry of a Result_Set is the creation instant plus the partial TTL when the set is partial and plus the complete TTL otherwise.

**Validates: Requirements 4.1**

### Property 3: Readability follows the clock

*For any* stored Result_Set with status `ready` and any instant `now`, the set is found by `findReady` if and only if `now` is earlier than its `expires_at`. A `building` set is never found.

**Validates: Requirements 3.5, 4.2**

### Property 4: Classification of outcomes

*For any* non-empty list of provider outcomes, the aggregation is a Complete_Set when every status is `SUCCESS`, a Partial_Set when at least one is `SUCCESS` and at least one is not, and a total failure otherwise. A Result_Set is saved if and only if it is not a total failure.

**Validates: Requirements 5.1, 5.4**

### Property 5: Bounded order

*For any* list of priced itineraries with unique ids and any positive bound N, the offers returned by `CachedFlightSearch` on a miss are exactly the first N of the list sorted by final price ascending then itinerary id ascending, and they are never more than N.

**Validates: Requirements 6.1, 6.2, 6.3**

### Property 6: Store round trip

*For any* generated aggregated result with at least one successful provider, any set of itineraries (with segments of several carriers) and any bound N, saving it and then searching again within its TTL returns the same first N offers in the same order and the same provider statuses (provider, status and elapsed milliseconds) as the first answer, and the stored carriers of each offer equal its distinct segment carriers.

**Validates: Requirements 3.2, 5.2, 5.3, 7.5**

### Property 7: Invalid settings fail with their name

*For any* missing, zero or negative value of a TTL, the cleanup interval or the response bound, startup validation fails with a message that contains the setting name and the value.

**Validates: Requirements 4.7, 6.5**

## Requirements coverage

| Requirement | Covered by |
|---|---|
| 1 ADR | ADR task and review. |
| 2 Search key | `SearchKey`, Property 1. |
| 3 Serving from the store | `CachedFlightSearch`, `PostgresResultStore`, Properties 3 and 6, mock integration tests including the stored-offers check. |
| 4 Expiry and cleanup | `ResultTtl`, `findReady`, `ExpiredResultSetCleanup`, Properties 2, 3 and 7. |
| 5 Partial results | `ResultSet.isPartial`, `provider_status`, Properties 4 and 6. |
| 6 Interim bound | `OfferOrder`, Properties 5 and 7. |
| 7 Data model | Migration `V1`, `PostgresResultStore`, migration and adapter tests, Property 6. |
| 8 Boundaries | `FlightSearcher`, `ResultStore`, `CachedFlightSearch`, ArchUnit rules, wiring test. |
| 9 Switch and tolerance | `ResultStoreConfiguration`, wiring tests, fake-store failure tests. |
| 10 Compose | `docker-compose.yml`, smoke test. |
| 11 Verification | The test strategy above. |
| 12 Documentation | `SOLUTION.md`, ADRs, AI_WORKFLOW. |
