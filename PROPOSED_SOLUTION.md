# Proposed Solution: OTA Flight Aggregation & Cache Optimisation System

This document is the architectural vision and the intended approach. It says what we plan to build and why. It is an input to planning, not the technical report. The actual implementation, with its real decisions and measurements, is documented progressively in `SOLUTION.md`.

- Requirements: [`docs/ASSIGNMENT.md`](docs/ASSIGNMENT.md)
- Planning brief: [`docs/INITIAL_PROMPT.md`](docs/INITIAL_PROMPT.md)
- Delivery plan: [`ROADMAP.md`](ROADMAP.md)
- Steering: [architecture](.kiro/steering/architecture.md), [engineering](.kiro/steering/engineering.md), [spec convention](.kiro/steering/spec_convention.md), [git](.kiro/steering/git.md)

## Goal

Build a working end-to-end flight aggregation product first. Then complete the business rules, and only then evolve it for caching, scale and performance. Working software and demonstrable progress come before infrastructure.

## Fixed decisions

- Backend: Java 25 with Maven.
- Frontend: React with TypeScript. It is deliberately minimal, because it only has to show how the system works.
- Architecture: a modular monolith following Hexagonal / Clean Architecture principles.
- Delivery: the whole stack boots with `docker compose up --build`.
- Aggregation: request-driven and real time. Caching avoids repeated provider calls for equivalent searches.
- Mock providers: one service image deployed as three containers, each configured by environment variables. Alpha returns JSON, Beta returns nested XML and Gamma returns CSV-like data.
- No microservices, message brokers or distributed processing without a demonstrated need, and no speculative abstractions.

## Real-time aggregation, no scheduled ingestion

A search triggers the aggregation. On a cache miss the backend queries all three providers concurrently, parses their different formats into one common model, applies the domain rules and returns the result.

There is no scheduled background ingestion and no periodic provider polling. The system is not designed around inventory refreshes.

The domain rules (normalisation, itinerary identity, deduplication, cheapest-offer selection, markup and validation) live in the domain layer, free of framework dependencies. They do not know what triggers them. That independence comes from clear boundaries, not from building for hypothetical future triggers.

## Architecture

The domain and infrastructure are kept apart (see [architecture.md](.kiro/steering/architecture.md)):

- `domain` holds business rules and the ports they need, expressed in domain terms. It never depends on `infrastructure` or on a framework.
- `infrastructure` holds technology-specific implementations: provider HTTP clients and parsers, persistence, cache and framework integration.
- Ports are Java interfaces. Concrete implementations are wired at a single composition root.
- Application use cases orchestrate search and aggregation.
- Cross-cutting behaviour such as caching is added by decorators that implement the same port as the thing they wrap.

Ports are added only where a dependency crosses the domain/infrastructure boundary.

## Search-scoped result sets

Persistence and caching are one concern: a result store with a TTL. The stored object is the search-scoped result set:

1. A search that misses the store aggregates live from the providers.
2. The offers, after deduplication, validation and markup, are stored as a result set under the key date + origin + destination, together with their provider provenance and the provider statuses of the search.
3. A repeated search with the same key is served from the stored set until its TTL expires (5 minutes for complete sets, 30 seconds for partial sets, both configurable).
4. Max price and carrier filters are not part of the key. They run over the stored set before keyset pagination (sorted by price, then id).

The stored set is the cache. It only avoids provider calls and never replaces the aggregation logic.

## Technology decision

The decision is recorded in an ADR written as the first task of spec 012 (`012_cached_search_results`), which also builds the store. The decision is Postgres as the single store, with an `expires_at` column and a cleanup job for the TTL.

Redis with the Redis Query Engine was considered seriously. It would bring native TTL, filters by price and carrier, and keyset paging through a composite sort key. Postgres was chosen because:

- A cached search can hold up to 1M offers and every distinct date and route is its own set. In Redis all of them and their indexes live in RAM, so memory becomes the limit as more routes are cached. Postgres keeps them on disk.
- The core query (filter by price and carrier, sort by price then id, keyset page) is native in Postgres with one composite index. Redis needs a composite sort key because its search sorts by one field and pages by offset.
- The missing TTL is a small, well-understood cost: an `expires_at` check on read, a cleanup job, and partitioning by creation time if deleting large sets gets expensive.
- A relational schema, an ER diagram and `EXPLAIN` plans make the data modelling and the pagination up to 1M rows easy to justify.
- One store means one technology. Running Postgres and Redis together adds a second system without a measured need.

Redis would fit better with small result sets, expiry precise to the second at high request rates, or no RAM constraint. The decision is taken without a spike, so the Redis RAM figure is an estimate and the ADR says so. The Postgres numbers are measured as the store is built and scaled (specs 012 and 016).

The store stays behind a domain port, so a later change of technology is contained.

## Delivery philosophy

- Small, incremental specifications. Each one is independently testable and demonstrable, and leaves the application working.
- Vertical slices over isolated technical layers, while respecting the intended order of Stage 1.
- Each spec states its scope and non-goals up front.
- Tests match the risk: unit tests for domain rules, integration tests at adapter and API boundaries.
- Documentation is part of every spec: a `SOLUTION.md` section, an entry in the running AI-usage log, and an ADR for any material decision.
- Optimisation is evidence-based. Measure first, then change.
- Work happens directly on `main`, with commits prefixed by the spec number.

## The three stages

### Stage 1: Working end-to-end product (specs 000 to 006)

The simplest implementation that delivers a demonstrable product: project foundation, three mock providers, provider adapters, concurrent aggregation, a basic search API and a minimal search page. No caching, persistence or optimisation yet.

**Milestone M1:** the complete application works end to end. A user searches for flights in the browser and sees aggregated results from all three mock providers.

### Stage 2: Complete the business requirements (specs 007 to 014)

Deduplication, cheapest offer with the 5% markup, itinerary validation, mock latency and failure simulation, provider resilience with partial results, the route column, the result store decision and cached search results, keyset pagination, filters, and a complete minimal UI.

**Milestone M2:** all functional requirements are implemented. Repeated searches are served from the result store, and the minimal UI exposes filters, pagination and partial-provider notices.

### Stage 3: Scalability and optimisation (specs 015 and 016)

The cache stampede and stale-result policy, then one performance spec that handles large volumes on the cache-miss path, tunes the database from measurements and validates performance against the assignment's volumes. The final report is `SOLUTION.md`, written outside the spec flow.

**Milestone M3:** large-volume handling, stampede protection, tuning and measured performance are in place, and `SOLUTION.md` is the complete deliverable.

## Relationship to other documents

- `ROADMAP.md` holds the detailed specs, acceptance criteria and requirement traceability.
- `SOLUTION.md` documents what was actually built and decided, and replaces this proposal as the source of truth as the implementation advances.
