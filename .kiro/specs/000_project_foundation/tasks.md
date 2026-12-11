# Implementation Plan: 000_project_foundation

## Overview

Two reviewable parts: documentation (tasks 1 and 2) and technical setup (tasks 3 to 6), closed by verification and the AI workflow entry (tasks 7 and 8). Work directly on `main`. Commits, if requested, use the prefix `000`.

## Tasks

- [x] 1. Create the ADR folder and documents
  - [x] 1.1 Create `docs/adr/0000-template.md` with the sections context, options, decision, consequences and rejected alternatives
    - _Requirements: 2.1_
  - [x] 1.2 Create `docs/adr/0001-backend-framework.md` comparing Spring Boot, Quarkus, Micronaut and plain Java with an embedded HTTP server, choosing Spring Boot, and stating how the framework stays out of the domain package
    - Check the current supported Spring Boot version and the Java 25 support on the official documentation before writing the decision
    - _Requirements: 2.3, 2.4_
  - [x] 1.3 Create `docs/adr/README.md` as an index table (number, title, status) that lists ADR 0000 and ADR 0001
    - _Requirements: 2.2, 2.5_

- [x] 2. Create the vision, report skeleton and AI log format
  - [x] 2.1 Write `PROPOSED_SOLUTION.md` from `docs/INITIAL_PROMPT.md`, `ROADMAP.md` and the steering files
    - Include fixed decisions, real-time aggregation with no scheduled ingestion, the search-scoped result set model, deferred persistence and cache decisions (specs 011 and 016), delivery philosophy and the three stages with milestones
    - Name no persistence or cache technology as chosen
    - _Requirements: 1.1, 1.2, 1.3, 1.4, 1.5, 1.6, 1.7, 11.4_
  - [x] 2.2 Create `SOLUTION.md` with a heading for every required topic and a "Pending: spec NNN" marker on sections not yet implemented
    - Leave the architecture and module section to be filled in task 6.2
    - _Requirements: 4.1, 4.2, 4.4_
  - [x] 2.3 Create `docs/AI_WORKFLOW.md` with the entry format (spec, prompts used, agents and steering involved, what the AI got wrong and how it was corrected, how the output was verified)
    - Leave entry 000 to be filled in task 8
    - _Requirements: 3.1_

- [x] 3. Set up the backend project
  - [x] 3.1 Create `backend/pom.xml` for Java 25 with Spring Boot web and test starters and ArchUnit in test scope, with pinned versions and no persistence or cache dependency
    - _Requirements: 5.1, 7.1, 11.3_
  - [x] 3.2 Create `OtaApplication`, `application.yml` (port from `SERVER_PORT`, default 8080) and `com.ota.domain` with a `package-info.java`
    - _Requirements: 5.4, 6.1, 6.5_
  - [x] 3.3 Create `HealthController` and `HealthResponse` in `com.ota.infrastructure.web` serving `GET /api/health` with `{"status":"UP"}`
    - _Requirements: 5.2, 5.3, 6.4, 11.2_
  - [x] 3.4 Write backend tests: application context test, health endpoint test (200 and `UP`), wrong-method test (405), and `ArchitectureTest` for the domain boundary with the package-exists assertion
    - _Requirements: 5.2, 5.3, 6.2, 6.3, 7.2, 7.3, 7.4, 7.5_
  - [x] 3.5 Run `mvn test` in `backend/` and fix any failure
    - _Requirements: 7.1, 7.2_

- [x] 4. Set up the frontend project
  - [x] 4.1 Scaffold a Vite React TypeScript app in `frontend/` with pinned dependency versions and Vitest with Testing Library
    - _Requirements: 8.1_
  - [x] 4.2 Implement `HealthPage` and `App` with the loading, healthy and unavailable states using `fetch("/api/health")`, and configure the Vite dev proxy for `/api`
    - _Requirements: 8.2, 8.3, 8.4, 8.5_
  - [x] 4.3 Write component tests for the loading, healthy and unavailable states (rejected request, non-OK response, status other than `UP`)
    - _Requirements: 8.7_
  - [x] 4.4 Run `npm test` and `npm run build` in `frontend/` and fix any failure
    - _Requirements: 8.6, 8.7_

- [x] 5. Checkpoint: backend and frontend pass locally
  - Ensure `mvn test`, `npm test` and `npm run build` pass. Ask the user if questions arise.

- [x] 6. Containerise the stack and finish the documents
  - [x] 6.1 Create `backend/Dockerfile` (multi-stage, Java 25 JDK build and Java 25 JRE runtime with `curl` and a non-root user), `frontend/Dockerfile` (multi-stage Node build and `nginx:alpine`), `frontend/nginx.conf` (static files and `/api/` proxy to `backend:8080`) and `.dockerignore` files
    - Verify the Java 25 image tags exist before using them
    - _Requirements: 9.1, 9.2, 9.9, 11.1_
  - [x] 6.2 Create `docker-compose.yml` with the backend and frontend services, healthchecks, `depends_on` with `service_healthy`, host ports 8080 and 3000
    - _Requirements: 9.3, 9.4, 9.5, 9.6, 9.8, 9.9_
  - [x] 6.3 Fill the architecture and module section of `SOLUTION.md` (package layout, dependency rule, stack and containers)
    - _Requirements: 4.3_
  - [x] 6.4 Create `README.md` with prerequisites, the start command, URLs, test commands, links to the documents and the note that each later spec adds an AI Workflow Log entry
    - _Requirements: 3.4, 10.1, 10.2, 10.3, 10.4_

- [x] 7. Verify the stack and the documents
  - [x] 7.1 Run `docker compose up --build`, confirm both containers are healthy, `curl` the backend and proxied health URLs and open the page
    - _Requirements: 8.3, 9.7, 9.8_
  - [x] 7.2 Stop the backend container and confirm the page shows the unavailable message, then restore the stack
    - _Requirements: 8.5_
  - [x] 7.3 Check the documentation checklist: required content in `PROPOSED_SOLUTION.md`, `SOLUTION.md` and the ADR index, no persistence or cache decision, no business logic or mock provider, and every markdown link resolves
    - _Requirements: 1.8, 10.5, 11.1, 11.2, 11.3, 11.4_

- [x] 8. Write AI Workflow Log entry 000 and run the final checkpoint
  - [x] 8.1 Fill entry 000 in `docs/AI_WORKFLOW.md` with the prompts used, the agents and steering involved, what the AI got wrong and how it was corrected, and how the output was verified
    - _Requirements: 3.2, 3.3_
  - [x] 8.2 Final checkpoint: re-run `mvn test`, `npm test` and the compose smoke check, and report what was checked. Ask the user if questions arise.
    - _Requirements: 7.2, 9.7_

## Task Dependency Graph

```json
{
  "waves": [
    { "id": 0, "tasks": ["1.1", "2.1", "2.3", "3.1", "4.1"] },
    { "id": 1, "tasks": ["1.2", "2.2", "3.2", "4.2"] },
    { "id": 2, "tasks": ["1.3", "3.3", "4.3"] },
    { "id": 3, "tasks": ["3.4", "4.4"] },
    { "id": 4, "tasks": ["3.5"] },
    { "id": 5, "tasks": ["5"] },
    { "id": 6, "tasks": ["6.1"] },
    { "id": 7, "tasks": ["6.2"] },
    { "id": 8, "tasks": ["6.3", "6.4"] },
    { "id": 9, "tasks": ["7.1"] },
    { "id": 10, "tasks": ["7.2", "7.3"] },
    { "id": 11, "tasks": ["8.1"] },
    { "id": 12, "tasks": ["8.2"] }
  ]
}
```
