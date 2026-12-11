# OTA Flight Aggregation & Cache Optimisation System

A flight aggregation system built in stages. This repository currently holds the foundation: a Java 25 backend with a health endpoint, a React + TypeScript frontend page that shows backend health, and a Docker Compose stack that runs both.

## Prerequisites

To run the stack:

- Docker with Docker Compose v2 (`docker compose`).
- Free host ports `3000` and `8080`.

To run the tests or the applications outside Docker (optional):

- Java 25 and Maven (backend).
- Node.js and npm (frontend).

## Start the stack

```sh
docker compose up --build
```

The frontend container starts after the backend reports healthy.

## URLs

| What | URL |
|---|---|
| Health Page (frontend) | http://localhost:3000 |
| Health Endpoint (backend) | http://localhost:8080/api/health |

The Health Endpoint returns `{"status":"UP"}`. The frontend also reaches it through its own proxy at `http://localhost:3000/api/health`.

## Run the tests

Backend:

```sh
mvn test
```

Run it in `backend/`.

Frontend:

```sh
npm test
```

Run it in `frontend/`. Run `npm install` first on a fresh checkout.

## Documents

- [PROPOSED_SOLUTION.md](PROPOSED_SOLUTION.md): the architectural vision.
- [SOLUTION.md](SOLUTION.md): the running technical report of the implemented solution.
- [ROADMAP.md](ROADMAP.md): the specs and stages of the project.
- [docs/adr/README.md](docs/adr/README.md): the index of architecture decision records.
- [docs/AI_WORKFLOW.md](docs/AI_WORKFLOW.md): the running log of AI usage per spec.

## Definition of done

Each later spec adds an entry to the AI Workflow Log ([docs/AI_WORKFLOW.md](docs/AI_WORKFLOW.md)) as part of its definition of done.
