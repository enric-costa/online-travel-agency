# Requirements Document

## Introduction

Today every search aggregates live: the Backend queries the three Providers, deduplicates, validates and prices the offers, and returns them. Repeating a search repeats all the provider calls. This spec adds a Result_Store, a Postgres store with a TTL. A search that misses the store aggregates live as before and saves its Result_Set. A repeated search with the same Search_Key is answered from the stored Result_Set without calling the Providers, until the TTL expires.

The stored Result_Set is the cache. It only avoids provider calls and never replaces the aggregation logic. The decision to use Postgres instead of Redis is recorded in an ADR, written first and without a spike.

Until spec 013 adds cursor pagination, the Search_API returns only the first N offers of a Result_Set, ordered by price then id. Max price and carrier filters (spec 014), stampede protection and stale serving (spec 015), streaming and large-volume work (spec 016) and index tuning (spec 016) are out of scope. No second storage technology is added.

The Search_API parameters (`origin`, `destination` and `date`, all mandatory), the Providers, the mocks, deduplication, pricing and validation do not change. The frontend does not change.

## Glossary

- **Backend**: The Java service that exposes the Search_API and aggregates the Providers.
- **Search_API**: The `GET /api/itineraries` endpoint of the Backend.
- **Provider**: One of the three flight providers (Alpha, Beta, Gamma) queried by the Backend.
- **Aggregation**: The live search of the Backend: it queries every Provider, then deduplicates, validates and prices the offers, as in spec 011.
- **Result_Store**: The Postgres-backed store of Result_Sets, reached through the Result_Store_Port.
- **Result_Store_Port**: The domain interface, in domain terms, through which the Backend finds a ready Result_Set by Search_Key, saves a Result_Set and reads a bounded first page.
- **Postgres_Adapter**: The infrastructure implementation of the Result_Store_Port, wired at the composition root.
- **Cached_Search**: The decorator over the search use case that applies the Cache_Flow and is wired only when the Result_Store is enabled.
- **Search_Key**: The normalised combination of date, origin and destination that identifies a Result_Set. Origin and destination are upper case.
- **Result_Set**: The stored outcome of one Aggregation: the offers after deduplication, validation and markup with their provenance, the Provider_Statuses, the partial flag and the offer count.
- **Offer**: One itinerary of a Result_Set, with its id, final price, base price, markup, winning Provider, itinerary id, carriers and segments.
- **Provider_Status**: The outcome of one Provider in an Aggregation: its identity, its status (`SUCCESS`, `FAILED` or `TIMED_OUT`) and its elapsed time.
- **Complete_Set**: A Result_Set whose Aggregation had every Provider with status `SUCCESS`.
- **Partial_Set**: A Result_Set whose Aggregation had at least one Provider with status `FAILED` or `TIMED_OUT` and at least one `SUCCESS`.
- **Ready_Set**: A Result_Set with status `ready` whose `expires_at` is later than the current time.
- **TTL**: The time a Result_Set stays valid after its creation. The Complete_TTL defaults to 5 minutes and the Partial_TTL to 30 seconds. Both are configurable.
- **Cleanup_Job**: The job inside the Backend that deletes expired Result_Sets. It maintains stored results and never calls the Providers.
- **Response_Bound**: The configurable number N of Offers returned by the Search_API, default 25.
- **Migration**: A versioned database schema change applied by a migration tool.
- **ADR**: An architecture decision record in `docs/adr/`.
- **Compose_Stack**: The services started by `docker compose up --build`.

## Requirements

### Requirement 1: ADR on the result store

**User Story:** As a reviewer, I want the choice of Postgres over Redis recorded with its reasons, so that I can judge the decision and know when it should change.

#### Acceptance Criteria

1. THE ADR SHALL list what is stored: search-scoped Result_Sets after deduplication, validation and markup, with provenance and Provider_Statuses.
2. THE ADR SHALL list the access patterns: key lookup, filters by max price and carrier, sort by price then id, keyset pagination, bulk write of up to 1M rows, and TTL expiry.
3. THE ADR SHALL compare Postgres, Redis with the Redis Query Engine, Postgres plus Redis, an embedded database and an in-process cache, with the benefits and costs of each.
4. THE ADR SHALL state why Postgres was chosen over Redis with the Redis Query Engine.
5. THE ADR SHALL state under which conditions Redis would be the better choice.
6. THE ADR SHALL state that the RAM estimate against Redis is not measured.
7. THE ADR SHALL state how the Result_Store_Port contains a change of technology.
8. THE ADR SHALL record that the stored Result_Set is the cache and only avoids Provider calls.

### Requirement 2: Search key

**User Story:** As a user, I want equivalent searches to share one stored result, so that a repeat is served fast whatever the case I typed.

#### Acceptance Criteria

1. THE Backend SHALL derive the Search_Key from the date, the origin and the destination of the search.
2. WHEN two searches differ only in the letter case of origin or destination, THE Backend SHALL derive the same Search_Key for both.
3. WHEN two searches differ in date, origin or destination, THE Backend SHALL derive different Search_Keys for them.
4. THE Backend SHALL NOT include any other parameter in the Search_Key.

### Requirement 3: Serving from the store

**User Story:** As a user, I want a repeated search answered from storage, so that it is fast and does not load the Providers.

#### Acceptance Criteria

1. WHILE the Result_Store is enabled, WHEN a search finds a Ready_Set for its Search_Key, THE Backend SHALL answer from that Ready_Set without calling any Provider.
2. WHILE the Result_Store is enabled, WHEN the same search is repeated within the TTL of its Result_Set, THE Search_API SHALL answer with the same Offers and Provider_Statuses as the first answer.
3. WHILE the Result_Store is enabled, WHEN a search finds no Ready_Set for its Search_Key, THE Backend SHALL run the Aggregation.
4. WHEN a search misses the Result_Store and the Aggregation yields a Complete_Set or a Partial_Set, THE Backend SHALL save the Result_Set, mark it `ready` only after every Offer is saved, and answer with its first Offers.
5. WHILE a Result_Set has status `building`, THE Backend SHALL treat it as a miss.
6. THE Backend SHALL save in a Result_Set only the Offers produced by the Aggregation, with one Offer per itinerary id, no Offer rejected by validation, and a final price equal to the base price with the configured markup applied.

### Requirement 4: Expiry and cleanup

**User Story:** As an operator, I want stored results to expire and be removed, so that users do not get old results and the database does not grow without bound.

#### Acceptance Criteria

1. WHEN a Result_Set is saved, THE Backend SHALL set its `expires_at` to its creation time plus the Complete_TTL for a Complete_Set, or plus the Partial_TTL for a Partial_Set.
2. WHEN a search finds a Result_Set whose `expires_at` is not later than the current time, THE Backend SHALL treat it as a miss and call the Providers again.
3. WHEN a miss is caused by an expired Result_Set and the Aggregation yields a Complete_Set or a Partial_Set, THE Backend SHALL save a new Result_Set for the same Search_Key.
4. THE Cleanup_Job SHALL delete every Result_Set whose `expires_at` is not later than the current time, together with its Offers.
5. THE Cleanup_Job SHALL run at a configurable interval.
6. THE Complete_TTL, the Partial_TTL and the Cleanup_Job interval SHALL be configurable through application settings.
7. IF the Complete_TTL or the Partial_TTL is missing, zero or negative, THEN THE Backend SHALL fail at startup with a message that names the setting and its value.

### Requirement 5: Partial results

**User Story:** As a user, I want to be told when a provider failed, also when the result comes from storage, so that I know the result may be incomplete.

#### Acceptance Criteria

1. WHEN an Aggregation has at least one Provider with status `FAILED` or `TIMED_OUT` and at least one `SUCCESS`, THE Backend SHALL save the Result_Set as a Partial_Set with its partial flag set.
2. THE Backend SHALL save the Provider_Statuses of every Result_Set with the Result_Set.
3. WHEN the Search_API answers from a stored Result_Set, THE Search_API SHALL return the stored Provider_Statuses in the same response fields as for a live answer.
4. IF every Provider has status `FAILED` or `TIMED_OUT`, THEN THE Backend SHALL NOT save a Result_Set and SHALL answer as in spec 010.

### Requirement 6: Interim response bound

**User Story:** As a user, I want a bounded, predictable response, so that a very large result set does not overwhelm the page before pagination arrives.

#### Acceptance Criteria

1. WHILE the Result_Store is enabled, THE Search_API SHALL return at most the Response_Bound Offers.
2. WHILE the Result_Store is enabled, THE Search_API SHALL order the returned Offers by final price ascending, then by itinerary id ascending.
3. WHEN a Result_Set holds more Offers than the Response_Bound, THE Search_API SHALL return only the first Offers in that order, with no cursor.
4. THE Response_Bound SHALL be configurable and default to 25.
5. IF the Response_Bound is zero or negative, THEN THE Backend SHALL fail at startup with a message that names the setting and its value.

### Requirement 7: Data model and migrations

**User Story:** As a reviewer, I want a justified relational model, so that later specs can add pagination and filters without redesign.

#### Acceptance Criteria

1. THE Postgres_Adapter SHALL store each Result_Set in a `result_set` table with its id, normalised Search_Key (date, origin, destination), status (`building` or `ready`), `created_at`, `expires_at`, partial flag, Provider_Statuses and offer count.
2. THE Postgres_Adapter SHALL store each Offer in an `offer` table with its `result_set_id`, id (the itinerary id), final price, base price, markup percent, winning Provider, the Provider's offer id, carriers and segments.
3. THE `offer` table SHALL have the primary key (`result_set_id`, id).
4. THE `offer` table SHALL have a keyset index on (`result_set_id`, final price, id).
5. THE Backend SHALL store the carriers of an Offer so that spec 014 can filter on any carrier of an itinerary.
6. THE Backend SHALL create the schema with Migrations that apply automatically at startup.
7. WHEN more than one Ready_Set exists for a Search_Key, THE Backend SHALL serve the one with the latest `created_at`.
8. WHEN a Result_Set is deleted, THE Postgres_Adapter SHALL delete its Offers.

### Requirement 8: Architecture boundaries

**User Story:** As an engineer, I want the store behind a domain port, so that the technology can change without touching domain rules.

#### Acceptance Criteria

1. THE Result_Store_Port SHALL be a domain interface that offers finding a Ready_Set by Search_Key, saving a Result_Set and reading a bounded first page, using domain types only.
2. THE domain package SHALL NOT depend on the Postgres_Adapter, the database driver, the migration tool or Spring.
3. THE Cached_Search SHALL implement the same search port as the live search and wrap it.
4. THE Backend SHALL wire the Postgres_Adapter and the Cached_Search at the composition root.

### Requirement 9: Store switch and failure tolerance

**User Story:** As an operator, I want to disable the store and to keep searching when it fails, so that a database problem does not take search down.

#### Acceptance Criteria

1. THE Backend SHALL provide a setting that enables or disables the Result_Store.
2. WHILE the Result_Store is disabled, THE Backend SHALL answer every search with a live Aggregation and no Response_Bound, as in spec 011.
3. WHILE the Result_Store is disabled, THE Backend SHALL start without a database connection.
4. IF reading from the Result_Store fails, THEN THE Backend SHALL log the failure with its cause and run the Aggregation.
5. IF saving a Result_Set fails, THEN THE Backend SHALL log the failure with its cause and answer with the first Offers of the live Aggregation.

### Requirement 10: Compose stack

**User Story:** As a reviewer, I want one command to start everything, so that I can try the cache without manual setup.

#### Acceptance Criteria

1. THE Compose_Stack SHALL include a Postgres service with a healthcheck.
2. THE Backend service SHALL wait for the Postgres service to be healthy before it starts.
3. WHEN the Compose_Stack starts from scratch, THE Backend SHALL apply the Migrations and report healthy.
4. THE Backend SHALL read the database connection from environment variables with defaults that work in the Compose_Stack.

### Requirement 11: Verification

**User Story:** As a reviewer, I want the behaviour proven, so that I can trust the cache.

#### Acceptance Criteria

1. THE test suite SHALL test the Postgres_Adapter against a real Postgres.
2. THE test suite SHALL test that the Migrations apply to an empty database.
3. THE test suite SHALL test the Search_Key normalisation.
4. THE test suite SHALL test the TTL with a controllable clock, including the Partial_TTL.
5. THE test suite SHALL test, with the mocks, that a repeated search within the TTL calls no Provider and that a search after expiry calls the Providers again.
6. THE test suite SHALL test that a Partial_Set stores and returns its Provider_Statuses.
7. THE test suite SHALL test that a Result_Set above the Response_Bound returns only the first Offers by price then id.

### Requirement 12: Documentation

**User Story:** As a reviewer, I want the documentation to describe the cache and its trade-offs, so that it matches the implementation.

#### Acceptance Criteria

1. THE `SOLUTION.md` persistence and caching sections SHALL describe the decision, the data model with an ER diagram and provenance, and the caching strategy with key, TTL, expiry and cleanup.
2. THE `SOLUTION.md` Assumptions and trade-offs section SHALL record the staleness of the cached final result, including markup and validation thresholds baked into the stored set.
3. THE `SOLUTION.md` Assumptions and trade-offs section SHALL record the Partial_TTL trade-off: faster recovery against repeated Aggregation, provider load and flapping between partial and complete.
4. WHERE the carrier modelling is material, THE documentation SHALL include an ADR for it.
5. THE documentation SHALL include an AI_WORKFLOW entry for this spec.
