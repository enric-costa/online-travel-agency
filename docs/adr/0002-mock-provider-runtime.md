# 0002. Mock provider runtime

- Status: Accepted
- Date: 2026-12-11
- Spec: 001_mock_provider_service

## Context

Spec 001 adds a Mock Provider Service: one image, started three times (Alpha, Beta, Gamma). Each container serves the same deterministic Flight Catalogue through `GET /itineraries?origin=&destination=&date=` and renders it as JSON, CSV or XML depending on its environment variables. The module lives in `mock/` and has no dependency on `backend/`.

What matters for the choice:

- Reuse of the backend toolchain (Java 25, Maven, Dockerfile pattern, ArchUnit) so a reviewer learns one build.
- Three output formats, including XML and CSV, with correct escaping and content types.
- Typed configuration from environment variables with clear failure on invalid values.
- Test support for unit, property-style and HTTP-level tests.
- A domain (catalogue generator, pricing, seeding) that stays free of framework types, as in [ADR 0001](0001-backend-framework.md).
- Low setup cost for `docker compose up --build`.

The Java 25 support of Spring Boot 4.2.0 is documented in ADR 0001. I did not re-check Node or JDK versions in depth, because the options are compared on fit, not on version support.

## Options

### Option A: Spring Boot 4.2.0 on Java 25

- Description: A second Maven module using the same Spring Boot version as `backend/`, with Spring MVC and Jackson (including XML support) for rendering.
- Benefits: Same language, build and Dockerfile pattern as the backend. Mature binding of environment variables to typed, validated configuration. Content negotiation, JSON and XML serialisation and `@SpringBootTest` / MockMvc are available without hand-written code. The ArchUnit approach from ADR 0001 applies unchanged.
- Costs: Heavier start-up and memory than the other options, multiplied by three containers. A copied `pom.xml` parent, since the module does not depend on `backend/`. Annotation conventions can leak framework types into the domain unless ArchUnit enforces the boundary.

### Option B: Node runtime

- Description: A small Node service (for example Express or Fastify) with the catalogue generator written in TypeScript or JavaScript.
- Benefits: Fast start-up and a small image. Simple HTTP routing. The frontend already uses Node tooling.
- Costs: A third toolchain and test setup to maintain. The catalogue generator would be a second implementation of logic the backend team reads in Java. Its tests could not reuse the Java conventions or ArchUnit. XML and CSV rendering would need extra libraries. It benefits from no stated requirement of this project.

### Option C: Plain JDK `HttpServer`

- Description: `com.sun.net.httpserver.HttpServer` with hand-written routing, query parsing, configuration and rendering.
- Benefits: No framework dependency and the smallest image. The domain cannot depend on a framework by accident.
- Costs: Query parsing, error responses, content types, configuration binding and JSON/XML serialisation are all hand-built and tested by us. The JDK server is not a general-purpose production server and gives little test support. The effort goes to plumbing, not to the mock behaviour the assignment evaluates.

## Decision

We choose Option A, Spring Boot 4.2.0 on Java 25.

It reuses the backend's language, build, container pattern and boundary tests, so the mock adds the least new tooling. The three formats and typed configuration come from libraries we would otherwise write or add by hand. The start-up and memory advantages of Node and the JDK server do not address a requirement of a local, compose-based mock.

The module keeps the ADR 0001 boundary: `com.ota.mock.domain` has no Spring, Jackson or `javax.xml` / `jakarta.xml` imports, `com.ota.mock.infrastructure` holds the controller and format renderers, and an ArchUnit test enforces it.

## Consequences

- Positive: One language and one build for the repository. Formats and configuration are handled by tested libraries.
- Positive: Replacing the runtime later means rewriting `infrastructure` and the composition root, not the catalogue logic.
- Negative: Three Spring Boot containers use more memory and start more slowly than Node or JDK servers. Acceptable for a local stack.
- Negative: The `pom.xml` parent is duplicated between `backend/` and `mock/`, so version bumps are made twice.
- Risk: Spring Boot 4.x is recent and some libraries may lag. Mitigation: pin versions and check compatibility when adding a dependency.
- Revisit this decision if mock start-up or memory becomes a measured problem, or if the duplicated build configuration becomes a maintenance burden.

## Rejected alternatives

- Option B (Node runtime): rejected because it adds a third toolchain and a second implementation language for domain logic, with no requirement that Node meets better.
- Option C (plain JDK `HttpServer`): rejected because hand-building routing, configuration, serialisation and test support costs more than the framework dependency it avoids.
