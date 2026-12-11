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

The persistence model is the search-scoped result set:

1. A search that misses the cache aggregates live from the providers.
2. The normalised, deduplicated offers are stored under a search (result set) id, together with their provider provenance.
3. Filtering, sorting and pagination run over that stored set.

The database is the source of truth. The cache only avoids provider calls. It never replaces the aggregation logic and it never becomes the source of truth.

## Deferred technology decisions

The persistence technology and the cache technology are **not decided**. They are chosen where they are actually needed, through ADRs that compare options and pick the simplest one that meets the requirements:

- Persistence: decided in spec 011 (`011_persistence_decision`).
- Cache: decided in spec 016 (`016_cache_decision_and_port`).

Until then, nothing in the stack, the code or the documentation assumes a particular technology. Both stay behind ports, so a later change is contained.

## Delivery philosophy

- Small, incremental specifications. Each one is independently testable and demonstrable, and leaves the application working.
- Vertical slices over isolated technical layers, while respecting the intended order of Stage 1.
- Each spec states its scope and non-goals up front.
- Tests match the risk: unit tests for domain rules, integration tests at adapter and API boundaries.
- Documentation is part of every spec: a `SOLUTION.md` section, an entry in the running AI-usage log, and an ADR for any material decision.
- Optimisation is evidence-based. Measure first, then change.
- Work happens directly on `main`, with commits prefixed by the spec number.

## The three stages

### Stage 1: Working end-to-end product (specs 000 to 005)

The simplest implementation that delivers a demonstrable product: project foundation, three mock providers, provider adapters, concurrent aggregation, a basic search API and a minimal search page. No caching, persistence or optimisation yet.

**Milestone M1:** the complete application works end to end. A user searches for flights in the browser and sees aggregated results from all three mock providers.

### Stage 2: Complete the business requirements (specs 007 to 015)

Deduplication, cheapest offer with the 5% markup, itinerary validation, mock latency and failure simulation, provider resilience with partial results, the persistence decision and result-set storage, filters, sorting and keyset pagination, and a complete minimal UI.

**Milestone M2:** all functional requirements are implemented. The minimal UI exposes filters, pagination and partial-provider notices.

### Stage 3: Caching, scalability and optimisation (specs 016 to 022)

The cache decision and abstraction, search result caching, stampede and stale-result policy, large-volume mocks, database optimisation, performance validation against the assignment's volumes, and the final report.

**Milestone M3:** caching, large-volume handling, tuning and measured performance are in place, and `SOLUTION.md` is the complete deliverable.

## Relationship to other documents

- `ROADMAP.md` holds the detailed specs, acceptance criteria and requirement traceability.
- `SOLUTION.md` documents what was actually built and decided, and replaces this proposal as the source of truth as the implementation advances.
