# Design Document

## Overview

Spec 000 delivers the documentation base and a minimal running stack. It adds no business behaviour. The design keeps three things small and explicit: the package boundary between `domain` and `infrastructure`, the container wiring, and the documents later specs extend.

Key decisions:

- **Framework: Spring Boot (current supported 4.x line), recorded in ADR 0001.** Alternatives considered: Quarkus, Micronaut, plain Java with an embedded HTTP server. Spring Boot is chosen for ecosystem fit with later needs (HTTP clients, validation, data access, test support) and Java 25 support. The exact version is pinned in `pom.xml` after checking Maven Central at implementation time. The framework is confined to `infrastructure` and the composition root, so the domain stays framework-free (Requirement 2.4, 6.3).
- **Health endpoint is a small controller, not Actuator.** `GET /api/health` returns `{"status":"UP"}`. This avoids a new dependency and an extra path convention, and gives the frontend and Docker healthchecks one stable URL under the `/api` prefix. If later specs need richer health, Actuator can be introduced then (Requirement 5.2, 11.2).
- **Architecture test with ArchUnit (test scope).** It enforces the dependency direction from the first commit (Requirement 6, 7.5). ArchUnit was planned for spec 002 in the roadmap, and the roadmap explicitly places the domain-independence check there for the provider code. Bringing the rule forward costs one test dependency and one test class, so it is included here because Requirement 7.5 asks for it.
- **Frontend: Vite + React + TypeScript, Vitest + Testing Library, served by nginx.** nginx also proxies `/api` to the backend, so the browser uses a same-origin URL and no CORS configuration is needed (Requirement 8.2).
- **No database, no cache, no mock providers** (Requirement 9.9, 11).

Not verified at design time: the exact Spring Boot patch version, and the availability of the `eclipse-temurin:25` JDK and JRE image tags. Both are checked when implementing (the roadmap lists Java 25 image availability as a risk).

## Architecture

```mermaid
flowchart LR
  Browser -->|":3000"| FE[frontend container: nginx]
  FE -->|"/ static files"| Browser
  FE -->|"/api/* proxy"| BE[backend container: Spring Boot, :8080]
  subgraph Compose[docker-compose.yml]
    FE
    BE
  end
  FE -. "starts after healthy" .-> BE
```

Backend package layout (base package `com.ota`, to be confirmed against any existing convention at implementation time):

```mermaid
flowchart TD
  App["com.ota.OtaApplication (composition root)"] --> Infra
  Infra["com.ota.infrastructure (web, config)"] --> Domain
  Domain["com.ota.domain (business rules, ports)"]
```

Dependency rule: arrows point toward the domain. `domain` imports neither `infrastructure` nor `org.springframework..`. The composition root sits at the top-level package and wires concrete implementations. In this spec the domain package is empty apart from a `package-info.java` documenting its purpose, because there is no business logic yet.

Repository layout added by this spec:

```
backend/
  pom.xml
  Dockerfile
  src/main/java/com/ota/OtaApplication.java
  src/main/java/com/ota/domain/package-info.java
  src/main/java/com/ota/infrastructure/web/HealthController.java
  src/main/resources/application.yml
  src/test/java/com/ota/...
frontend/
  package.json, vite.config.ts, tsconfig*.json, index.html
  nginx.conf
  Dockerfile
  src/main.tsx, src/App.tsx, src/HealthPage.tsx, src/HealthPage.test.tsx
docker-compose.yml
PROPOSED_SOLUTION.md
SOLUTION.md
README.md
docs/AI_WORKFLOW.md
docs/adr/0000-template.md
docs/adr/0001-backend-framework.md
docs/adr/README.md
```

## Components and Interfaces

### Backend

- `OtaApplication`: Spring Boot entry point and composition root. The port is read from configuration (`server.port`, default 8080, overridable by the `SERVER_PORT` environment variable) (Requirement 5.4). A startup failure propagates and the JVM exits with a non-zero status, with the cause logged by Spring Boot (Requirement 5.5).
- `HealthController` (`com.ota.infrastructure.web`): handles `GET /api/health` and returns HTTP 200 with a `HealthResponse(String status)` record serialised as `{"status":"UP"}`. Other methods on the path are rejected by Spring MVC with 405, which satisfies Requirement 5.3.
- `domain` package: empty, with `package-info.java`.

### Architecture test

`ArchitectureTest` uses ArchUnit to assert:

- classes in `com.ota.domain..` do not depend on `com.ota.infrastructure..`;
- classes in `com.ota.domain..` do not depend on `org.springframework..`.

Because the domain package has no classes yet, the rule must be configured so it does not pass vacuously by accident. The test uses `allowEmptyShould(true)` explicitly and the design accepts that the rule starts guarding once the domain has code in spec 002. A second assertion verifies that the `com.ota.domain` package exists in the compiled classpath through `package-info`, so a deleted or renamed package is noticed.

### Frontend

- `HealthPage`: calls `fetch("/api/health")` on mount and renders one of three states: loading ("Checking backend..."), healthy ("Backend is healthy") and unavailable ("Backend is unavailable"). It is unavailable when the request rejects, the response is not OK, or the body's `status` is not `UP` (Requirement 8.3 to 8.5).
- `App`: renders `HealthPage`.
- `nginx.conf`: serves the built files, proxies `/api/` to `http://backend:8080`.

### Containers

- `backend/Dockerfile`: stage 1 builds with a Java 25 JDK + Maven image (`mvn -q package -DskipTests` using dependency-layer caching), stage 2 runs the jar on a Java 25 JRE image. The runtime stage installs `curl` for the healthcheck and runs as a non-root user.
- `frontend/Dockerfile`: stage 1 builds with a Node image (`npm ci`, `npm run build`), stage 2 serves `dist` with `nginx:alpine` using the project `nginx.conf`.
- `docker-compose.yml`:
  - `backend`: build `./backend`, healthcheck `curl -fsS http://localhost:8080/api/health`, with interval, timeout, retries and `start_period` set.
  - `frontend`: build `./frontend`, host port `3000:80`, healthcheck `wget -q -O /dev/null http://localhost/` (busybox wget is in the Alpine image), and `depends_on: backend: condition: service_healthy`.
  - The backend publishes `8080:8080` so the README can document the direct Health Endpoint URL (Requirement 10.2).

### Documents

- `PROPOSED_SOLUTION.md`: sections for vision, fixed decisions, real-time strategy, search-scoped result set model, deferred technology decisions (specs 011 and 016), delivery philosophy and the three stages with milestones. It is derived from `docs/INITIAL_PROMPT.md`, `ROADMAP.md` and the steering files and does not restate the roadmap specs in detail; it links to them (Requirement 1).
- `docs/adr/0000-template.md`, `docs/adr/0001-backend-framework.md`, `docs/adr/README.md` (index table with number, title, status) (Requirement 2).
- `docs/AI_WORKFLOW.md`: entry format section and entry 000. Entry 000 is written when the spec is done, from the actual prompts and corrections of this spec (Requirement 3).
- `SOLUTION.md`: all required headings, each either filled or marked "Pending: spec NNN". The architecture and module section is filled for this spec (Requirement 4).
- `README.md`: prerequisites (Docker, and optionally Java 25, Maven and Node for local runs), start command, URLs (`http://localhost:3000`, `http://localhost:8080/api/health`), test commands (`mvn test` in `backend/`, `npm test` in `frontend/`), links to the documents and the note about the AI Workflow Log entry per spec (Requirement 10, 3.4).

## Data Models

The only data shape is the health response:

```json
{ "status": "UP" }
```

Backend: `record HealthResponse(String status)`. Frontend: `type HealthResponse = { status: string }`. No persistent data exists in this spec.

## Error Handling

- Backend startup failure: exits non-zero with the cause logged (Requirement 5.5). Compose reports the container as exited or unhealthy.
- Wrong HTTP method on `/api/health`: 405 from Spring MVC (Requirement 5.3).
- Backend unavailable, slow or returning a non-`UP` body: the Health Page shows "Backend is unavailable". The fetch has no custom timeout in this spec. The page relies on the browser and nginx proxy timeouts, which is acceptable for a placeholder page.
- Backend container not healthy: the frontend container is not started because of `depends_on` with `service_healthy`.

## Testing Strategy

Property-based testing is not used. The behaviour is configuration, infrastructure wiring, a single static endpoint and documentation, so example-based tests and smoke checks are the right tools.

Backend (`mvn test`, JUnit 5 and Spring Boot test support):

- Context test: the application context starts (Requirement 7.3).
- Health test: `GET /api/health` returns 200 and `status` is `UP` (Requirement 5.2, 7.4). A second check sends `POST` and expects 405 (Requirement 5.3).
- Architecture test with ArchUnit as described above (Requirement 6.2, 6.3, 7.5).
- Dependency check: the `pom.xml` contains no persistence or cache starter. This is verified by review and listed in the verification checklist, not by an automated test (Requirement 11.3).

Frontend (`npm test`, Vitest and Testing Library, `fetch` mocked):

- Loading state while the promise is pending.
- Healthy state when the response is `{ "status": "UP" }`.
- Unavailable state for a rejected request, a non-OK response, and a body with a status other than `UP` (Requirement 8.7).
- `npm run build` runs the TypeScript compile and the Vite build (Requirement 8.6).

Smoke and manual checks:

- Compose: `docker compose up --build`, then `docker compose ps` shows both containers healthy (Requirement 9.7). `curl` on `http://localhost:8080/api/health` and on `http://localhost:3000/api/health` (through the proxy) returns `UP`. Opening `http://localhost:3000` shows the healthy message (Requirement 8.3, 9.8).
- Failure check: stopping the backend makes the page show the unavailable message.
- Documentation checklist: every Requirement 1 to 4 and 10 item is present, the fixed decisions and three stages appear in `PROPOSED_SOLUTION.md`, no persistence or cache technology is named as chosen (Requirement 1.5, 11.4), and all markdown links resolve. Link resolution is checked with a short script or manually, and the result is recorded in the AI Workflow Log entry.

Requirement coverage:

| Requirement | Covered by |
|---|---|
| 1 | `PROPOSED_SOLUTION.md`, documentation checklist |
| 2 | ADR template, ADR 0001, ADR index, documentation checklist |
| 3 | `docs/AI_WORKFLOW.md`, README note |
| 4 | `SOLUTION.md`, documentation checklist |
| 5 | `OtaApplication`, `HealthController`, health and context tests |
| 6 | Package layout, `ArchitectureTest` |
| 7 | Backend test suite |
| 8 | `HealthPage`, Vitest tests, frontend build |
| 9 | Dockerfiles, `docker-compose.yml`, compose smoke check |
| 10 | `README.md`, documentation checklist |
| 11 | Scope review checklist, `pom.xml` review |

## Documentation Updates

This spec creates `PROPOSED_SOLUTION.md`, `SOLUTION.md`, `README.md`, `docs/AI_WORKFLOW.md`, `docs/adr/0000-template.md`, `docs/adr/0001-backend-framework.md` and `docs/adr/README.md`. It adds the first AI Workflow Log entry when the spec is done.
