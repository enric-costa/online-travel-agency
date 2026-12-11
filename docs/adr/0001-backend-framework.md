# 0001. Backend framework

- Status: Accepted
- Date: 2026-12-11
- Spec: 000_project_foundation

## Context

The backend is a Java 25 + Maven modular monolith that follows Hexagonal Architecture (see [`architecture.md`](../../.kiro/steering/architecture.md)). Later specs need an HTTP API, outbound HTTP clients for flight providers, validation, test support, and (after the decision specs) persistence and caching. This spec needs only a health endpoint and a running container.

What matters for the choice:

- Java 25 support, since Java 25 is a fixed decision.
- A mainstream ecosystem for the needs listed above, so later specs do not hand-build common infrastructure.
- Good test support, because every spec ships tests.
- A domain that stays free of framework types. The framework is a replaceable detail.
- Low setup and operating cost for a small team and a reviewer who runs `docker compose up --build`.

Version evidence, checked on the official documentation on 2026-12-11: the Spring Boot reference page "System Requirements" states that Spring Boot 4.2.0 requires at least Java 17 and is compatible with versions up to and including Java 27. It also requires Spring Framework 7.1.0 or above, and supports Maven 3.6.3 or later. `backend/pom.xml` uses Spring Boot 4.2.0 with `java.version` 25. I did not check Quarkus or Micronaut Java 25 support in depth, because they were not chosen. This ADR does not rely on it.

## Options

### Option A: Spring Boot

- Description: Spring Boot 4.2.0 with the `spring-boot-starter-webmvc` starter (embedded Tomcat) and Spring MVC.
- Benefits: Official support for Java 25. Largest ecosystem for the likely later needs (HTTP clients, validation, data access, caching abstractions, test slices). Familiar to most reviewers. Plain JVM start-up is acceptable for this project. Mature `@SpringBootTest` and MockMvc test support.
- Costs: Heavier start-up and memory than Quarkus or Micronaut. Strong annotation conventions pull framework types into code unless the boundary is enforced. Auto-configuration hides some wiring.

### Option B: Quarkus

- Description: Build-time-optimised framework with RESTEasy Reactive and CDI.
- Benefits: Fast start-up and low memory. Good native-image story. Dev mode with live reload.
- Costs: Smaller ecosystem and fewer reviewers who know it. Build-time processing and extensions add a learning cost. The performance gain does not match a stated need of this project.

### Option C: Micronaut

- Description: Ahead-of-time compiled DI and HTTP framework.
- Benefits: Fast start-up and low memory without reflection. Compile-time dependency injection.
- Costs: Smaller ecosystem and community than Spring. Fewer reviewers who know it. Annotation processing adds build complexity. No stated need for its main strengths.

### Option D: Plain Java with an embedded HTTP server

- Description: JDK `HttpServer`, Jetty or Javalin, with hand-written wiring, JSON handling and configuration.
- Benefits: Smallest dependency set. The domain cannot depend on a framework by accident. Full control of wiring.
- Costs: Every cross-cutting need (JSON, validation, configuration, test support, HTTP clients, resilience hooks) has to be assembled and maintained by hand. This spends the delivery budget on infrastructure rather than on the flight aggregation problem.

## Decision

We choose Option A, Spring Boot 4.2.0 on Java 25.

The official documentation confirms Java 25 support, so the fixed Java decision holds. The ecosystem covers the needs expected from later specs without custom infrastructure, and its test support lets every spec ship tests on a proven base. The start-up and memory advantages of Quarkus and Micronaut do not address a requirement of this project, and plain Java would move effort away from the problem we are solving.

### How the framework stays out of the domain package

Spring is a detail of the application. The rule is that dependencies point toward the domain:

- Package layout: `com.ota.domain` holds business rules and ports (interfaces in domain terms). `com.ota.infrastructure` holds technology-specific code, such as the REST controller `HealthController` in `com.ota.infrastructure.web`. Infrastructure may depend on the domain. The domain must not depend on infrastructure.
- No framework imports in the domain: no `org.springframework..` types, annotations or `@Component` stereotypes in `com.ota.domain`. Domain classes are plain Java and are wired from outside.
- Composition root: `OtaApplication` in the top-level `com.ota` package is the single place where concrete implementations are wired to ports (through Spring configuration in the composition root or in `infrastructure`). The domain receives its collaborators through constructors and sees only the port interfaces.
- Enforcement: an ArchUnit test (`ArchitectureTest`, test scope) fails the build when a class in `com.ota.domain..` depends on `com.ota.infrastructure..` or on `org.springframework..`. A second assertion checks that the `com.ota.domain` package exists, so a deleted or renamed package is noticed. The domain has no classes yet, so the dependency rules start guarding real code when spec 002 adds it.

## Consequences

- Positive: Java 25 is supported by the chosen framework version. Later specs get a broad, well-known toolbox. The boundary is checked by the build, not by convention alone.
- Positive: Replacing the framework later means rewriting `infrastructure` and the composition root, not the domain.
- Negative: Higher start-up time and memory than the AOT frameworks. This matters little for a compose-based stack, and it can be revisited if resource limits become a requirement.
- Negative: Ports and constructor wiring in the domain need discipline, because Spring makes annotation-based shortcuts easy. ArchUnit catches the violations, but only for the rules it encodes.
- Risk: The 4.x line is recent, so some third-party libraries may lag. Mitigation: pin versions in `pom.xml` and check compatibility when adding a dependency.
- Revisit this decision if Java support lapses, if start-up or memory cost becomes a measured problem, or if the framework forces domain code to import its types.

## Rejected alternatives

- Option B (Quarkus): rejected because its main strengths (start-up speed, memory, native images) do not address a requirement of this project, and its smaller ecosystem and reviewer familiarity add cost.
- Option C (Micronaut): rejected for the same reasons as Quarkus, plus the extra annotation-processing build complexity.
- Option D (plain Java with an embedded HTTP server): rejected because assembling JSON, validation, configuration, HTTP clients and test support by hand costs more than the framework dependency it avoids. The domain boundary can be protected in Spring Boot with the package rules and the ArchUnit test above.
