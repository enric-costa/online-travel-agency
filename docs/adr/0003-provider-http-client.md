# 0003. Provider HTTP client

- Status: Accepted
- Date: 2026-12-11
- Spec: 002_provider_adapters

## Context

Spec 002 adds three provider adapters to the Backend. Each one calls `GET /itineraries?origin=&destination=&date=` on a Mock Provider (Alpha, Beta, Gamma) and hands the body to a format parser. There is one endpoint, one HTTP method, three base URLs, and the response is read whole as a `String`. Timeouts, retries and streaming are deferred to specs 010 and 015.

What matters for the choice:

- Little code to write and test for a single, simple call.
- No new dependency family if the Backend already ships what is needed.
- The HTTP mechanism stays in `com.ota.infrastructure`, so the domain keeps the boundary set in [ADR 0001](0001-backend-framework.md).
- One definition of the call, reused with three base URLs.
- Status and I/O failures that can be translated into `ProviderCommunicationException`.
- Room to add timeouts, retries and other policies in later specs without replacing the client.

The Backend already has `spring-web` through `spring-boot-starter-webmvc`. I did not measure start-up or memory for the options, because the comparison is on code volume, dependencies and fit.

## Options

### Option A: `@HttpExchange` interface over `RestClient`

- Description: One interface, `ProviderHttpApi`, declares `@GetExchange("/itineraries")`. `HttpServiceProxyFactory` with `RestClientAdapter` generates the implementation, one proxy per provider with its own base URL.
- Benefits: Part of `spring-web`, so no new dependency. The call is declared once and no HTTP code is written by hand. The `RestClient` underneath is the place to set the request factory, timeouts and interceptors later. Non-2xx statuses and I/O failures raise `RestClientResponseException` and `ResourceAccessException`, which the adapter translates. The interface is easy to stub and test against a JDK `HttpServer`.
- Costs: The proxy is generated at runtime, so mistakes in annotations show up when the proxy is created or called, not at compile time. It depends on Spring's HTTP interface support. It adds a small amount of indirection compared with a direct call.

### Option B: Hand-written `java.net.http.HttpClient`

- Description: Build the URI, send the request with the JDK client for each provider, check the status and read the body.
- Benefits: No framework dependency. Timeouts and the HTTP version are explicit. It fits any runtime.
- Costs: We write and test query encoding, URI building, status handling, body decoding and exception mapping, three times or in a shared helper. `InterruptedException` and `IOException` handling add noise. The Spring `RestClient` configuration that later specs may use (interceptors, observability) would not apply.

### Option C: Spring Cloud OpenFeign

- Description: A `@FeignClient` interface with Spring MVC annotations, created by the Spring Cloud OpenFeign starter.
- Benefits: Declarative, mature, and with built-in support for retries, circuit breakers and load balancing through the Spring Cloud ecosystem.
- Costs: A new dependency family (Spring Cloud BOM and starter) for one endpoint, with its own release train that must match the Spring Boot 4.x version. Its clients are configured separately from `RestClient`. The extra features address needs that this spec explicitly defers. Compatibility with Spring Boot 4.2.0 was not checked, which is itself a risk to carry.

## Decision

We choose Option A, `@HttpExchange` over `RestClient`.

It gives the declarative style of Feign with the dependencies the Backend already has, and it removes the HTTP code that Option B would require us to write and test. The extra features of Option C belong to specs 010 and 015, and can be added to the `RestClient` when needed.

`ProviderHttpApi` is an infrastructure type in `com.ota.infrastructure.provider` and never appears in `com.ota.domain`. `HttpFlightProvider` implements the `FlightProvider` port and translates `RestClientResponseException` and `ResourceAccessException` into `ProviderCommunicationException`. `ProvidersConfiguration` builds one `RestClient` and one proxy per provider. The existing `ArchitectureTest` rules confine Spring web types to infrastructure.

## Consequences

- Positive: No new dependency and no hand-written HTTP code. One interface serves the three providers.
- Positive: Replacing the client later means changing `ProviderHttpApi` and `ProvidersConfiguration`, not the domain or the parsers.
- Negative: Proxy errors surface at runtime. Mitigation: integration tests call the real generated proxy against a stub server.
- Negative: The `RestClient` is used with default request factory settings, so a slow provider can block a request. This is a known risk, recorded for spec 010.
- Risk: The HTTP interface support is tied to Spring's API. Mitigation: it is confined to one interface and one configuration class.
- Revisit this decision if a later spec needs resilience features that `RestClient` interceptors cannot reasonably provide, or if the number of provider endpoints grows enough to justify a dedicated client library.

## Rejected alternatives

- Option B (hand-written `java.net.http.HttpClient`): rejected because it costs more code and tests for a single call, and gives nothing the `RestClient` does not.
- Option C (Spring Cloud OpenFeign): rejected because it adds a dependency family and a release train for one endpoint, to obtain features that are deferred to later specs.
