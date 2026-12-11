# Requirements Document

## Introduction

This spec establishes the foundation of the OTA Flight Aggregation & Cache Optimisation System. It delivers two reviewable parts:

1. Documentation: the architectural vision (`PROPOSED_SOLUTION.md`), the ADR folder with template and index, the running AI-usage log (`docs/AI_WORKFLOW.md`), the `SOLUTION.md` skeleton and the README.
2. Technical setup: a Java 25 + Maven backend with a health endpoint and a `domain` / `infrastructure` package layout, a React + TypeScript (Vite) frontend page that shows backend health, multi-stage Dockerfiles and a `docker-compose.yml` that boots the stack with `docker compose up --build`.

There is no business logic, no mock provider, no database and no cache container, and no persistence or cache technology decision in this spec. The backend framework choice is made here and recorded in an ADR, keeping the framework out of the domain.

## Glossary

- **Backend**: The Java 25 + Maven application that exposes the Health Endpoint.
- **Frontend**: The React + TypeScript (Vite) application served in its own container.
- **Stack**: The set of containers defined in `docker-compose.yml` (the Backend and the Frontend).
- **Health Endpoint**: The Backend HTTP endpoint at `GET /api/health` that reports whether the Backend is healthy.
- **Health Page**: The placeholder Frontend page that displays the Backend health status.
- **Domain Package**: The Backend package tree that holds business rules and ports, with no dependency on the Infrastructure Package or on any framework.
- **Infrastructure Package**: The Backend package tree that holds technology-specific code and may depend on the Domain Package.
- **Composition Root**: The single place in the Backend where concrete implementations are wired to ports.
- **ADR**: An Architecture Decision Record stored in `docs/adr/`.
- **ADR Template**: The file `docs/adr/0000-template.md`.
- **ADR Index**: The file `docs/adr/README.md` listing every ADR.
- **AI Workflow Log**: The file `docs/AI_WORKFLOW.md`, the running log of AI usage per spec.
- **Proposed Solution Document**: The file `PROPOSED_SOLUTION.md`, the architectural vision.
- **Solution Report**: The file `SOLUTION.md`, the running technical report of the implemented solution.
- **README**: The file `README.md` at the repository root.
- **Initial Prompt**: The file `docs/INITIAL_PROMPT.md`.
- **Roadmap**: The file `ROADMAP.md`.
- **Test Suite**: The automated tests run by `mvn test` for the Backend and by the Frontend test command.
- **Healthcheck**: A container-level check declared in the Dockerfile or `docker-compose.yml` that reports a container as healthy or unhealthy.

## Requirements

### Requirement 1: Architectural vision document

**User Story:** As a reviewer, I want a short architectural vision, so that I can see the intended direction before reading the implementation.

#### Acceptance Criteria

1. THE Proposed Solution Document SHALL exist at the repository root.
2. THE Proposed Solution Document SHALL state the fixed decisions of the Roadmap: Java 25 with Maven, React with TypeScript, modular monolith with Hexagonal Architecture, and startup with `docker compose up --build`.
3. THE Proposed Solution Document SHALL describe the request-driven real-time aggregation strategy and state that there is no scheduled ingestion.
4. THE Proposed Solution Document SHALL describe the search-scoped result set persistence model.
5. THE Proposed Solution Document SHALL state that the persistence technology and the cache technology are not decided and name the specs that decide them.
6. THE Proposed Solution Document SHALL describe the delivery philosophy and the three stages of the Roadmap with their milestones.
7. THE Proposed Solution Document SHALL be consistent with the Initial Prompt and the Roadmap.
8. THE Proposed Solution Document SHALL contain only links that resolve to existing files.

### Requirement 2: ADR folder

**User Story:** As a developer, I want an ADR template and index, so that every later spec can record its decisions in one consistent format.

#### Acceptance Criteria

1. THE ADR Template SHALL exist and contain the sections context, options, decision, consequences and rejected alternatives.
2. THE ADR Index SHALL exist and list every ADR in `docs/adr/` with its number, title and status.
3. WHEN the backend framework is chosen, THE Backend foundation work SHALL record the choice in an ADR that lists the alternatives considered.
4. THE ADR for the backend framework SHALL state how the framework is kept out of the Domain Package.
5. THE ADR Index SHALL include the backend framework ADR.

### Requirement 3: AI usage log

**User Story:** As the author, I want a running AI-usage log, so that the AI-assisted workflow is documented as the work happens and not reconstructed at the end.

#### Acceptance Criteria

1. THE AI Workflow Log SHALL exist and define an entry format with the fields: spec, prompts used, agents and steering involved, what the AI got wrong and how it was corrected, and how the output was verified.
2. THE AI Workflow Log SHALL contain a first entry for spec 000.
3. THE first entry SHALL fill every field of the entry format.
4. THE README SHALL state that each later spec adds an AI Workflow Log entry as part of its definition of done.

### Requirement 4: Solution report skeleton

**User Story:** As a reviewer, I want the Solution Report to exist from the start, so that later specs only extend it.

#### Acceptance Criteria

1. THE Solution Report SHALL exist at the repository root.
2. THE Solution Report SHALL contain a heading for each topic required by the final report in the Roadmap: architecture and component responsibilities, hexagonal architecture and module boundaries, domain and data model, provider integration and aggregation flow, resilience and failure handling, persistence, caching, pagination, performance and scalability, limitations and trade-offs, and AI tools and workflows.
3. THE Solution Report SHALL contain a filled architecture and module section that describes the Backend package layout and the Stack as implemented by this spec.
4. WHERE a Solution Report section is not yet implemented, THE Solution Report SHALL mark it with the spec that will fill it.

### Requirement 5: Backend project and health endpoint

**User Story:** As a developer, I want a buildable Java 25 Maven backend with a health endpoint, so that later specs have a running base.

#### Acceptance Criteria

1. THE Backend SHALL build with Maven using Java 25.
2. WHEN a client sends `GET /api/health`, THE Backend SHALL respond with HTTP status 200 and a JSON body that contains the field `status` with the value `UP`.
3. WHEN a client sends a method other than `GET` to `/api/health`, THE Backend SHALL respond with a 4xx status and not report the status `UP`.
4. THE Backend SHALL read its HTTP port from configuration.
5. IF the Backend fails to start, THEN THE Backend SHALL exit with a non-zero status and write the cause to the log.

### Requirement 6: Backend package layout and dependency direction

**User Story:** As an architect, I want a `domain` and `infrastructure` separation from the first commit, so that the dependency direction is protected from the start.

#### Acceptance Criteria

1. THE Backend SHALL contain a Domain Package and an Infrastructure Package as separate package trees.
2. THE Domain Package SHALL contain no import of the Infrastructure Package.
3. THE Domain Package SHALL contain no import of the chosen backend framework.
4. THE Backend SHALL create the Health Endpoint and wire it to its collaborators in the Infrastructure Package or the Composition Root.
5. THE Backend SHALL contain a single Composition Root where concrete implementations are wired.

### Requirement 7: Backend test setup

**User Story:** As a developer, I want a working test setup, so that every later spec adds tests on a proven base.

#### Acceptance Criteria

1. WHEN `mvn test` is run, THE Test Suite SHALL build the Backend and run its tests.
2. WHEN `mvn test` is run on a clean checkout, THE Test Suite SHALL pass.
3. THE Test Suite SHALL include a test that starts the Backend application context successfully.
4. THE Test Suite SHALL include a test that verifies the Health Endpoint response status and body.
5. THE Test Suite SHALL include a test that verifies the Domain Package has no dependency on the Infrastructure Package and on the chosen backend framework.

### Requirement 8: Frontend project and health page

**User Story:** As a user, I want a page that shows whether the backend is healthy, so that I can confirm the whole stack works.

#### Acceptance Criteria

1. THE Frontend SHALL be a React and TypeScript application built with Vite.
2. WHEN the Health Page loads, THE Frontend SHALL request the Health Endpoint through the Frontend container or its proxy.
3. WHEN the Health Endpoint responds with the status `UP`, THE Health Page SHALL display that the Backend is healthy.
4. WHILE the Frontend waits for the Health Endpoint response, THE Health Page SHALL display a loading message.
5. IF the Health Endpoint request fails or returns a status other than `UP`, THEN THE Health Page SHALL display that the Backend is unavailable.
6. WHEN the Frontend build command is run, THE Frontend SHALL compile without type errors.
7. THE Test Suite SHALL include a Frontend component test for each Health Page state: loading, healthy and unavailable.

### Requirement 9: Containerisation

**User Story:** As a reviewer, I want one command to start the stack, so that I can run the project without manual setup.

#### Acceptance Criteria

1. THE Backend SHALL have a multi-stage Dockerfile that builds the Backend with a Java 25 JDK image and runs it with a Java 25 runtime image.
2. THE Frontend SHALL have a multi-stage Dockerfile that builds the Frontend and serves the built files.
3. THE Stack SHALL define the Backend and the Frontend in a single `docker-compose.yml`.
4. THE Stack SHALL declare a Healthcheck for the Backend that calls the Health Endpoint.
5. THE Stack SHALL declare a Healthcheck for the Frontend that requests the served page.
6. THE Stack SHALL declare that the Frontend starts after the Backend is healthy.
7. WHEN `docker compose up --build` is run on a clean checkout, THE Stack SHALL start the Backend and the Frontend and both containers SHALL report healthy.
8. WHEN the Stack is up, THE Frontend container SHALL expose the Health Page on a documented host port.
9. THE Stack SHALL contain no database container and no cache container.

### Requirement 10: README

**User Story:** As a reviewer, I want a README with run and test commands, so that I can build, run and test the project quickly.

#### Acceptance Criteria

1. THE README SHALL state the prerequisites needed to run the Stack.
2. THE README SHALL state the command that starts the Stack and the URLs of the Health Page and the Health Endpoint.
3. THE README SHALL state the commands that run the Backend tests and the Frontend tests.
4. THE README SHALL link to the Proposed Solution Document, the Solution Report, the Roadmap, the ADR Index and the AI Workflow Log.
5. THE README SHALL contain only links that resolve to existing files.

### Requirement 11: Scope boundaries

**User Story:** As the author, I want the foundation to stay small, so that later decision specs keep their freedom.

#### Acceptance Criteria

1. THE Stack SHALL contain no mock provider service.
2. THE Backend SHALL contain no business logic beyond the Health Endpoint.
3. THE Backend SHALL declare no persistence dependency and no cache dependency.
4. THE Proposed Solution Document, THE Solution Report and THE ADR Index SHALL contain no decision on the persistence technology or the cache technology.
