You are acting as a Senior Product Manager and Technical Architect. Plan the delivery of the Online Travel Agency (OTA) Flight Aggregation & Cache Optimisation System defined in `docs/ASSIGNMENT.md`.

Your responsibility is to produce an ordered roadmap of small, incremental specifications. I will launch a Spec agent manually for each iteration, so every specification must be self-contained and independently implementable.

# Goal

Build a working end-to-end flight aggregation product first. Once all functional requirements are implemented, progressively evolve it to meet the scalability, resilience and performance requirements of the assignment.

Follow the vision documented in `PROPOSED_SOLUTION.md`.

The development strategy is:

1. Build the application skeleton and a complete working end-to-end product.
2. Implement all required business functionality.
3. Improve resilience, persistence, caching, pagination and scalability.
4. Validate performance against the expected data volumes.

Do not turn this into an infrastructure-first project. Prioritise working software, incremental delivery and demonstrable progress.

# Inputs to read first

Read and understand:

- `docs/ASSIGNMENT.md`: source of truth for requirements and delivery expectations.
- `PROPOSED_SOLUTION.md`: intended solution, architectural vision and delivery philosophy.
- `.kiro/steering/architecture.md`
- `.kiro/steering/engineering.md`
- `.kiro/steering/spec_convention.md`
- `AGENTS.md`
- `SOLUTION.md`, if it already exists.
- Existing specifications and repository structure, if present.

Respect the existing repository conventions and decisions.

# Fixed decisions

- Backend: Java 25 + Maven.
- Frontend: React + TypeScript.
- Architecture: modular monolith following Hexagonal Architecture / Clean Architecture principles.
- Delivery: the complete stack must boot with `docker compose up --build`.
- Aggregation strategy: request-driven, real-time provider aggregation.
- Caching strategy: cache search results to avoid repeatedly querying providers for equivalent searches.
- Search API: on a cache miss, query all three providers concurrently, aggregate their responses and return the results.

There will be NO scheduled background ingestion as the primary aggregation strategy.

Do not design the application around periodic inventory refreshes or scheduled provider polling.

## Architectural flexibility

Although real-time aggregation is the selected approach, the architecture should not unnecessarily couple domain logic to the execution strategy.

Use Hexagonal Architecture to isolate:

- Provider integrations behind ports and adapters.
- Persistence behind repository ports.
- Caching behind an appropriate abstraction.
- Aggregation and search orchestration in application use cases.
- Business rules in the domain layer.

Domain rules such as normalisation, itinerary identification, deduplication, cheapest-offer selection, validation and markup must be reusable independently of whether aggregation is triggered by a user search or a future background process.

Do not implement background ingestion or introduce abstractions solely to support hypothetical future requirements. Maintain flexibility through sensible boundaries, not speculative complexity.

## Technology decisions

Persistence and cache technologies are NOT decided.

Do not select PostgreSQL, Redis or any other technology without an explicit decision point in the roadmap.

Plan a decision at the point where the technology is actually required. Evaluate the options, their trade-offs and the simplest technology that meets the assignment requirements.

Do not introduce microservices, message brokers, distributed processing or other infrastructure without a demonstrated requirement.

# Delivery strategy

Organise the roadmap into three broad stages.

## Stage 1: Build a working end-to-end product

Prioritise the simplest implementation that delivers a demonstrable product.

The intended progression is:

### 1. Project foundation

- Set up the Java 25 backend.
- Set up the React and TypeScript frontend.
- Create Dockerfiles and Docker Compose.
- Establish basic health checks.
- Ensure the entire stack starts successfully with `docker compose up --build`.

No business functionality is required yet.

### 2. Mock GDS providers

Implement three independent mock services representing the external providers.

Each provider should:

- Expose a basic flight search endpoint.
- Accept basic filters such as origin, destination and departure date.
- Return deterministic representative flight data.
- Use its own response format:
  - Mock-Alpha: JSON.
  - Mock-Beta: XML.
  - Mock-Gamma: CSV-like data.

The initial goal is to have realistic test data and working provider integrations.

Do not implement sophisticated latency and failure simulation yet.

### 3. Provider integration and basic aggregation

Implement the first version of the backend search and aggregation workflow.

- Create a provider port and an adapter for each mock.
- Call all three providers concurrently.
- Parse their different response formats.
- Convert provider responses into a common internal representation.
- Return aggregated results.

Keep the implementation straightforward.

Do not introduce caching or persistence optimisation yet.

### 4. Basic search API

Expose a search endpoint that invokes the aggregation workflow.

Initially support:

- Origin.
- Destination.
- Departure date.

The endpoint should call the providers concurrently and return the combined results.

No caching, sophisticated pagination or premature optimisation at this stage.

### 5. Basic frontend

Build a simple but functional flight search dashboard.

Users should be able to:

- Enter origin, destination and departure date.
- Submit a search.
- View flight results returned by the real backend.

**Milestone:** At the end of Stage 1, the complete application works end to end. A user can search for flights and receive aggregated results from all three mock providers.

## Stage 2: Complete the business requirements

Once the basic product works, progressively implement the remaining functional requirements.

### Aggregation and domain rules

- Normalise all provider responses into a common domain model.
- Identify identical itineraries using airline, flight numbers, connections and departure times.
- Select the cheapest available offer.
- Apply the default 5% operational markup.
- Filter invalid itineraries, dead legs and invalid connections.
- Support maximum price and carrier filters.

Keep business rules in the domain layer and cover them with unit tests.

### Provider resilience

Improve provider integration to handle real-world provider behaviour.

- Configurable provider timeouts.
- HTTP 500 and other provider failures.
- Independent provider failure handling.
- Partial results when one or more providers fail.
- Appropriate handling of slow providers.
- Prevent a single provider failure from failing the complete search.

Introduce deterministic latency and failure simulation in the mock providers to verify these behaviours.

### Persistence

Evaluate the persistence requirements and select an appropriate technology.

Consider:

- What information must be persisted.
- Whether search results or individual provider offers need persistence.
- How provider provenance should be retained.
- How the data model supports filtering and pagination.
- How persistence interacts with the caching strategy.

Keep persistence behind repository ports.

Do not introduce a background ingestion pipeline simply because persistence is introduced. The primary execution flow remains request-driven.

### Search and pagination

Complete the search API requirements.

- Implement all required filters.
- Introduce deterministic sorting.
- Implement optimised pagination.
- Evaluate keyset pagination against offset pagination.
- Document the trade-offs and justify the selected approach.

### Frontend improvements

Complete the dashboard experience.

- Support all required filters.
- Display relevant itinerary and pricing information.
- Provide useful loading, empty and error states.
- Make the results easy to inspect and compare.

## Stage 3: Caching, scalability and optimisation

Once the functional requirements are implemented, focus on performance and scalability.

### Caching

Introduce a caching strategy for repeated searches.

Evaluate:

- Cache keys based on search parameters.
- TTL and freshness policies.
- Cache invalidation.
- Partial-result caching.
- Behaviour when providers fail.
- Concurrent requests for identical searches.
- Cache stampede prevention.
- Whether stale results can be served and under which conditions.

The cache must remain an optimisation. It must not replace the provider aggregation business logic or become the source of truth.

Keep caching behind an appropriate abstraction so that the application and domain logic are not coupled to a particular caching technology.

### Database optimisation

Evaluate actual query patterns and data volumes.

Potential improvements include:

- Appropriate indexes.
- Query optimisation.
- Efficient data modelling.
- Batch operations where relevant.
- Connection pooling.
- Execution-plan analysis.

### Performance and volume

Validate the solution against the assignment's target of up to one million flight combinations daily.

- Define representative search patterns and data volumes.
- Measure provider aggregation latency.
- Measure search response latency.
- Evaluate cache hit rates.
- Measure persistence performance.
- Identify bottlenecks before introducing additional complexity.

Optimisation should be evidence-based.

# Iteration design requirements

Every iteration must be:

- Small enough to implement and review independently.
- Independently testable.
- Demonstrable, leaving the application in a working state.
- Focused on a clear user or business outcome.
- Explicit about scope and non-goals.

Prefer vertical slices over isolated technical layers, while respecting the intended initial progression in Stage 1.

Each specification in the roadmap must include:

1. Name and ID, following the existing `spec_convention.md` exactly.
2. Outcome: the user or business value, not just the implementation activity.
3. Scope.
4. Explicit non-goals.
5. Acceptance criteria in Given/When/Then form.
6. Dependencies on earlier iterations.
7. Main risks and open questions.
8. Requirements from `ASSIGNMENT.md` covered.
9. Expected tests and verification.
10. Documentation updates required.

Avoid combining unrelated outcomes into large specifications.

# Documentation requirements

There are two distinct documents with different responsibilities.

## PROPOSED_SOLUTION.md

This is the architectural vision and proposed approach.

It describes what we intend to build, the delivery philosophy and the high-level architectural direction.

It is an input to the planning process, not the final technical report.

Do not treat it as a substitute for documenting the actual implementation.

## SOLUTION.md

This is the actual technical solution report and a running deliverable.

It must progressively document the implementation as it evolves.

Include small documentation tasks in relevant iterations rather than leaving the entire document until the end.

The final document must cover:

- Architecture and component responsibilities.
- Hexagonal Architecture and module boundaries.
- Domain model and data modelling.
- Provider integration and aggregation strategy.
- Real-time aggregation flow.
- Resilience and failure handling.
- Persistence decisions.
- Caching strategy, TTL and invalidation.
- Pagination strategy and trade-offs.
- Performance and scalability considerations.
- Limitations and architectural trade-offs.
- AI tools, agents, prompts and workflows used during development.

Document actual decisions and implementation details, not just the original proposal.

# Traceability

Include a requirement-to-iteration traceability table.

Every functional and non-functional requirement in `ASSIGNMENT.md` must be mapped to one or more roadmap iterations.

Do not silently omit requirements.

# Planning workflow

Follow this process strictly:

1. Read all required inputs and inspect the existing repository.
2. Identify requirements, constraints, assumptions, dependencies and ambiguities.
3. If anything important is ambiguous, STOP and ask me before drafting.
4. Ask all necessary clarification questions in one batch. For each question, explain the options and their trade-offs.
5. Once the questions are resolved, propose the complete iteration list, showing only IDs, names and one-line outcomes.
6. Wait for my explicit approval of the iteration list.
7. Only after approval, produce the detailed roadmap.
8. Do not create application code or implementation specifications during this planning exercise.

# Output

Write the approved roadmap to `ROADMAP.md`.

Do not create specification folders or files under `.kiro/specs/` yet.

Do not implement any application code.

# Working agreement

Human approval is required before committing to the proposed iteration breakdown.

Do not make assumptions where a decision materially affects architecture, scope or delivery.

Do not prematurely decide persistence or cache technologies.

Follow `PROPOSED_SOLUTION.md` as the intended direction, while ensuring every requirement in `ASSIGNMENT.md` is covered.