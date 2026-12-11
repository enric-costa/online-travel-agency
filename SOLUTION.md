# Solution Report

This is the implementation report for the OTA Flight Aggregation & Cache Optimisation System. It describes what is built, not what is proposed. For the intended direction see [PROPOSED_SOLUTION.md](PROPOSED_SOLUTION.md). For the delivery plan see [ROADMAP.md](ROADMAP.md).

Each spec extends the section it owns. A section marked `Pending: spec NNN` has not been implemented yet and names the spec that fills it. The report is completed and reviewed in spec 022.

## 1. Architecture and component responsibilities

This section describes the foundation delivered by spec 000. It contains no business logic yet. Later specs extend it as components are added.

### 1.1 Stack and containers

`docker compose up --build` starts two containers defined in `docker-compose.yml`. There is no database, cache or mock provider container.

| Container | Technology | Host port | Responsibility |
|---|---|---|---|
| `backend` | Java 25, Spring Boot 4.2.0, Maven | 8080 | Serves `GET /api/health`, returning `{"status":"UP"}`. |
| `frontend` | React 19, TypeScript, Vite, served by `nginx:alpine` | 3000 (container port 80) | Serves the built Health Page and proxies `/api/` to `backend:8080`, so the browser uses one origin and needs no CORS setup. |

```mermaid
flowchart LR
  Browser -->|":3000"| FE[frontend: nginx]
  FE -->|"/api/* proxy"| BE[backend: Spring Boot :8080]
  FE -. "starts after healthy" .-> BE
```

- Both images are multi-stage. The backend builds with `maven:3.9-eclipse-temurin-25` and runs on `eclipse-temurin:25-jre` as a non-root user. The frontend builds with `node:22-alpine` and serves `dist` from `nginx:alpine`.
- Healthchecks: the backend calls `curl -fsS http://localhost:8080/api/health`. The frontend requests `/` with `wget`. The frontend `depends_on` the backend with `condition: service_healthy`.
- The backend port is read from `SERVER_PORT` (default 8080) in `application.yml`.
- The frontend Health Page calls `fetch("/api/health")` and shows loading, healthy or unavailable. It is unavailable if the request fails, the response is not OK, or `status` is not `UP`.

### 1.2 Backend components

| Component | Package | Responsibility |
|---|---|---|
| `OtaApplication` | `com.ota` | Spring Boot entry point and composition root. |
| `HealthController`, `HealthResponse` | `com.ota.infrastructure.web` | Handle `GET /api/health`. Other methods get 405 from Spring MVC. |
| `package-info.java` | `com.ota.domain` | Documents the domain package, which holds no classes yet. |

## 2. Hexagonal architecture and module boundaries

The backend is a modular monolith with two package trees under the base package `com.ota`:

```
com.ota
  OtaApplication            composition root, wires concrete implementations
  domain/                   business rules and ports, framework-free
  infrastructure/           technology-specific code (web, later providers, persistence, cache)
    web/                    HealthController, HealthResponse
```

Dependency rule: dependencies point toward the domain.

```mermaid
flowchart TD
  App["com.ota (composition root)"] --> Infra["com.ota.infrastructure"]
  Infra --> Domain["com.ota.domain"]
```

- `domain` must not depend on `com.ota.infrastructure..` or on `org.springframework..`.
- `infrastructure` may depend on `domain`.
- Ports are interfaces in `domain`, expressed in domain terms. Implementations live in `infrastructure` and are wired in the composition root.
- The framework choice (Spring Boot) is recorded in [ADR 0001](docs/adr/0001-backend-framework.md). It is confined to `infrastructure` and the composition root.

Enforcement: `ArchitectureTest` (ArchUnit, test scope) checks both domain rules and that the `com.ota.domain` package exists. The domain has no classes yet, so the dependency rules start guarding once spec 002 adds code. Ports and adapters are described in spec 002.

## 3. Domain and data model

Pending: spec 002 (common provider offer model), extended by spec 006 (itinerary identity and deduplication), spec 007 (pricing rules) and spec 008 (validation rules).

## 4. Provider integration and aggregation flow

### 4.1 Mock providers

Pending: spec 001 (formats and configuration variables), extended by spec 009 (latency and failure configuration) and spec 019 (large dataset profiles).

### 4.2 Ports and adapters

Pending: spec 002.

### 4.3 Real-time aggregation flow

Pending: spec 003 (concurrent aggregation, with a sequence diagram).

### 4.4 Search API

Pending: spec 004 (endpoints and examples), extended by spec 013 (filters).

### 4.5 Frontend

Pending: spec 005 (minimal search page), updated by spec 015.

## 5. Resilience and failure handling

Pending: spec 010 (timeouts, partial results, retries and circuit breaker decision).

## 6. Persistence

Pending: spec 011 (technology decision) and spec 012 (schema, ER diagram and provenance). Query and write tuning is added by spec 020.

## 7. Caching

Pending: spec 016 (technology decision and port), spec 017 (strategy, key design, TTL and invalidation) and spec 018 (stampede and stale policy).

## 8. Pagination

Pending: spec 014 (sorting and keyset pagination).

## 9. Performance and scalability

Pending: spec 019 (large volume handling), spec 020 (indexing, query plans and tuning results) and spec 021 (performance validation).

## 10. Limitations and trade-offs

Pending: spec 018 (multi-instance behaviour) and spec 021 (measured limits), consolidated in spec 022.

## 11. AI tools and workflows

Pending: spec 022 (summary). The running log is [docs/AI_WORKFLOW.md](docs/AI_WORKFLOW.md), and each spec adds an entry as part of its definition of done.
