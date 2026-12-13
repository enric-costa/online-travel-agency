# Requirements Document

## Introduction

This spec delivers the Mock Provider Service: one Java 25 + Spring Boot service image, deployed as three containers (Alpha, Beta, Gamma), that simulates three legacy GDS providers. Every container serves the same deterministic Flight Catalogue and differs only by its configured Output Format and port. Alpha returns a JSON list, Beta returns deeply nested XML, and Gamma returns a comma-separated string stream.

The service lives in its own Maven module (`mock/`), separate from the Backend. The Flight Catalogue covers a configured Catalogue Window of consecutive days. Each day has its own dated flights; the catalogue is not a schedule that repeats daily. In this spec the catalogue is small: about 5 to 10 airports and between 200 and 999 flights per day. It includes connecting itineraries, different prices per provider, itineraries shared between providers, and a few intentionally invalid itineraries for later validation specs. The search filters `origin`, `destination` and `date` are all optional.

Out of scope: latency and failure simulation (spec 009), the 100k to 1M flights per day volume and streaming responses (spec 015), and any Backend integration (spec 002). The environment variables for latency and failure rate are added in spec 009.

## Glossary

- **Mock Provider Service**: The Java 25 + Spring Boot application in the `mock/` module, built into one image.
- **Provider Instance**: One running container of the Mock Provider Service, configured as Alpha, Beta or Gamma.
- **Provider Id**: The configured name of a Provider Instance. One of `ALPHA`, `BETA` or `GAMMA`.
- **Output Format**: The wire format a Provider Instance uses: `JSON` for Alpha, `XML` for Beta, `CSV` for Gamma.
- **Flight Catalogue**: The fixed set of airports and dated flights generated from the Seed and the Catalogue Window.
- **Seed**: The integer configuration value that makes the Catalogue Generator deterministic.
- **Catalogue Window**: The consecutive calendar days the Flight Catalogue covers, defined by a start date and a number of days.
- **Catalogue Day**: One calendar day inside the Catalogue Window.
- **Catalogue Generator**: The component that builds the Flight Catalogue from the Seed and the Catalogue Window.
- **Itinerary**: An ordered list of one or more dated flight segments from an origin airport to a destination airport. Its departure date is the UTC date of its first segment's departure.
- **Direct Itinerary**: An Itinerary with one segment.
- **Connecting Itinerary**: An Itinerary with two or more segments.
- **Shared Itinerary**: An Itinerary offered by more than one Provider Instance with the same airline, flight numbers and departure times.
- **Invalid Itinerary**: An Itinerary deliberately generated with a defect, such as a second segment departing before the first arrives, a layover that is too short, or mismatched connection airports.
- **Search Endpoint**: The HTTP endpoint `GET /itineraries` of a Provider Instance. It returns Itineraries, each with one or more flight segments and a total price. It takes the optional query parameters `origin`, `destination` and `date`.
- **Search Request**: A call to the Search Endpoint.
- **Search Filter**: One of the query parameters `origin`, `destination` or `date`. An omitted Search Filter places no constraint on that field.
- **Format Writer**: The component that serialises a list of Itineraries into an Output Format.
- **Empty Payload**: A valid, parseable payload in the Output Format that contains zero Itineraries.
- **IATA Code**: A three-letter uppercase airport code.
- **Compose File**: The file `docker-compose.yml` at the repository root.
- **Test Suite**: The automated tests run by `mvn test` in the `mock/` module.
- **Backend**: The existing Java application in the `backend/` module.
- **Frontend**: The existing React + TypeScript application in the `frontend/` module.
- **Solution Report**: The file `SOLUTION.md` at the repository root.
- **AI Workflow Log**: The file `docs/AI_WORKFLOW.md`.
- **README**: The file `README.md` at the repository root.
- **ADR**: An Architecture Decision Record stored in `docs/adr/`.
- **Healthcheck**: A container-level check in `docker-compose.yml` that reports a container as healthy or unhealthy.

## Requirements

### Requirement 1: Provider configuration

**User Story:** As a developer, I want each Provider Instance configured only through environment variables, so that one image can run as Alpha, Beta or Gamma.

#### Acceptance Criteria

1. THE Mock Provider Service SHALL read its Provider Id from the environment variable `MOCK_PROVIDER_ID`.
2. THE Mock Provider Service SHALL read its Output Format from the environment variable `MOCK_FORMAT`, accepting the values `JSON`, `XML` and `CSV`.
3. THE Mock Provider Service SHALL read its Seed from the environment variable `MOCK_SEED`.
4. IF `MOCK_PROVIDER_ID` or `MOCK_FORMAT` is missing, THEN THE Mock Provider Service SHALL fail to start with a message that names the missing variable.
5. IF `MOCK_FORMAT` has a value other than `JSON`, `XML` or `CSV`, THEN THE Mock Provider Service SHALL fail to start with a message that names the variable and lists the accepted values.
6. WHERE `MOCK_SEED` is not set, THE Mock Provider Service SHALL use a documented default Seed.
7. THE Mock Provider Service SHALL read the first Catalogue Day from the environment variable `MOCK_START_DATE` as an ISO-8601 calendar date, and the number of Catalogue Days from `MOCK_DAYS`.
8. WHERE `MOCK_START_DATE` is not set, THE Mock Provider Service SHALL use the default start date `2026-01-01`. WHERE `MOCK_DAYS` is not set, THE Mock Provider Service SHALL use the default of `7` days.
9. IF `MOCK_START_DATE` is not an ISO-8601 calendar date, or `MOCK_DAYS` is not an integer between 1 and 31, THEN THE Mock Provider Service SHALL fail to start with a message that names the invalid variable.

### Requirement 2: Search Endpoint

**User Story:** As a backend developer, I want to query a provider with any combination of origin, destination and date, so that I receive only the Itineraries that match the filters I set.

#### Acceptance Criteria

1. THE Search Endpoint SHALL accept the optional query parameters `origin`, `destination` and `date`, where `date` is an ISO-8601 calendar date.
2. WHEN a Search Request has valid parameters, THE Provider Instance SHALL return only Itineraries whose origin, destination and departure date match every Search Filter that is present.
3. WHEN a Search Request has valid parameters, THE Provider Instance SHALL respond with HTTP 200 and the content type of its Output Format.
4. IF a Search Request has a Search Filter value that is not an IATA Code or ISO-8601 date, THEN THE Provider Instance SHALL respond with HTTP 400 and a plain-text message that names the invalid parameter.
5. WHEN a Search Request has valid parameters that match no Itinerary, THE Provider Instance SHALL respond with HTTP 200 and an Empty Payload in its Output Format.
6. THE Provider Instance SHALL accept IATA Codes in either letter case.
7. WHEN a Search Filter is omitted or has an empty value, THE Provider Instance SHALL apply no constraint on that field.
8. WHEN a Search Request has no Search Filters, THE Provider Instance SHALL return every Itinerary its Provider Id offers in the Flight Catalogue.
9. WHEN the `date` Search Filter is outside the Catalogue Window, THE Provider Instance SHALL respond with HTTP 200 and an Empty Payload.

### Requirement 3: Flight Catalogue generation

**User Story:** As a developer, I want a deterministic, small catalogue of dated flights over several days, so that tests and demos are reproducible and different days have different flights.

#### Acceptance Criteria

1. THE Catalogue Generator SHALL produce a Flight Catalogue with between 5 and 10 airports and, for each Catalogue Day, between 200 and 999 flights departing on that day. _(Superseded by spec 005: the daily count now comes from the mandatory `MOCK_MIN_ITINERARIES_PER_DAY` and `MOCK_MAX_ITINERARIES_PER_DAY`, and the 200 to 999 range no longer applies.)_
2. WHEN the Catalogue Generator runs twice with the same Seed and Catalogue Window, THE Catalogue Generator SHALL produce identical Flight Catalogues.
3. THE Flight Catalogue SHALL contain Direct Itineraries and Connecting Itineraries.
4. THE Flight Catalogue SHALL contain Shared Itineraries that are offered by at least two Provider Instances.
5. THE Flight Catalogue SHALL give a Shared Itinerary a different price in at least two Provider Instances.
6. THE Flight Catalogue SHALL contain at least one Shared Itinerary offered by all three Provider Instances.
7. THE Flight Catalogue SHALL contain at least one Invalid Itinerary for each of these defects: a second segment that departs before the first segment arrives, a layover shorter than 30 minutes, and connection airports that do not match.
8. THE Flight Catalogue SHALL contain at least one Itinerary that is offered by only one Provider Instance.
9. THE Catalogue Generator SHALL not depend on the Spring Framework or on any Output Format.
10. THE Catalogue Generator SHALL not use the current time or any other non-deterministic source.
11. THE Flight Catalogue SHALL store each flight with a concrete departure and arrival instant, and every Itinerary's departure date SHALL be a Catalogue Day.
12. WHERE the Catalogue Window has two or more days, THE Flight Catalogue SHALL not repeat the same set of flights on every Catalogue Day.

### Requirement 4: Provider-specific views of the catalogue

**User Story:** As a developer, I want each provider to expose its own subset and prices of the shared catalogue, so that dedup and cheapest-offer logic can be demonstrated later.

#### Acceptance Criteria

1. WHEN a Provider Instance answers a Search Request, THE Provider Instance SHALL return only the Itineraries that the Flight Catalogue assigns to its Provider Id.
2. WHEN two Provider Instances return the same Shared Itinerary, THE Provider Instances SHALL use the same airline, flight numbers, origin, destination and departure times for it.
3. WHEN the Search Request, the Seed and the Catalogue Window are the same, THE Provider Instance SHALL return the same Itineraries and the same prices every time.
4. THE Provider Instance SHALL include, for each Itinerary, the airline, the flight number and the origin, destination, departure time and arrival time of every segment.
5. THE Provider Instance SHALL include, for each Itinerary, a total price and a currency code.

### Requirement 5: Alpha output (JSON list)

**User Story:** As a backend developer, I want Alpha to return a raw JSON list, so that I can write a JSON adapter.

#### Acceptance Criteria

1. WHILE a Provider Instance is configured with the Output Format `JSON`, THE Format Writer SHALL serialise the result as a JSON array of Itinerary objects.
2. WHILE a Provider Instance is configured with the Output Format `JSON`, THE Provider Instance SHALL respond with the content type `application/json`.
3. WHERE the result has no Itineraries, THE Format Writer SHALL serialise the JSON Empty Payload as `[]`.
4. THE JSON Format Writer SHALL use field names and a date-time format that differ from the Beta and Gamma payloads.

### Requirement 6: Beta output (nested XML)

**User Story:** As a backend developer, I want Beta to return deeply nested XML, so that the XML adapter needs real parsing work.

#### Acceptance Criteria

1. WHILE a Provider Instance is configured with the Output Format `XML`, THE Format Writer SHALL serialise the result as a well-formed XML document with a single root element.
2. WHILE a Provider Instance is configured with the Output Format `XML`, THE Provider Instance SHALL respond with the content type `application/xml`.
3. THE XML Format Writer SHALL nest each segment at least three element levels below the document root.
4. WHERE the result has no Itineraries, THE Format Writer SHALL serialise the XML Empty Payload as a well-formed document whose root element has no Itinerary children.
5. THE XML Format Writer SHALL escape all text and attribute values so that the document is well-formed for any airline name.
6. THE XML Format Writer SHALL use element names and a date-time format that differ from the Alpha and Gamma payloads.

### Requirement 7: Gamma output (comma-separated stream)

**User Story:** As a backend developer, I want Gamma to return a comma-separated string stream, so that the CSV-like adapter needs real parsing work.

#### Acceptance Criteria

1. WHILE a Provider Instance is configured with the Output Format `CSV`, THE Format Writer SHALL serialise the result as plain-text lines of comma-separated values.
2. WHILE a Provider Instance is configured with the Output Format `CSV`, THE Provider Instance SHALL respond with the content type `text/csv`.
3. THE CSV Format Writer SHALL encode each Itinerary as one line, with its segments in a compact delimited form inside the line.
4. WHERE the result has no Itineraries, THE Format Writer SHALL serialise the CSV Empty Payload as a header line only.
5. THE CSV Format Writer SHALL quote or escape any value that contains a comma, a quote or a line break.
6. THE CSV Format Writer SHALL use column names, a price format and a date-time format that differ from the Alpha and Beta payloads.

### Requirement 8: Containerisation

**User Story:** As a reviewer, I want three mock containers from one image in the compose stack, so that `docker compose up --build` starts them with the rest of the system.

#### Acceptance Criteria

1. THE Mock Provider Service SHALL be built into one image by a multi-stage Dockerfile in the `mock/` module.
2. THE Compose File SHALL define three services, `mock-alpha`, `mock-beta` and `mock-gamma`, that use the same build context.
3. THE Compose File SHALL give each mock service a distinct host port and a distinct `MOCK_PROVIDER_ID` and `MOCK_FORMAT` configuration.
4. THE Compose File SHALL give the three mock services the same `MOCK_SEED`, `MOCK_START_DATE` and `MOCK_DAYS` so that the Flight Catalogue is shared.
5. THE Mock Provider Service SHALL expose a health endpoint at `GET /health`.
6. THE Compose File SHALL declare a Healthcheck for each mock service that uses the health endpoint.
7. WHEN `docker compose up --build` runs from a clean checkout, THE Compose File SHALL start the Backend, the Frontend and the three mock services, and all five SHALL report healthy.
8. THE Compose File SHALL not define latency, failure rate or other behaviour settings for the mock services.

### Requirement 9: Architecture and isolation

**User Story:** As an architect, I want the mock's domain rules free of framework and format code, so that the mock follows the same architecture as the Backend.

#### Acceptance Criteria

1. THE Mock Provider Service SHALL separate a `domain` package from an `infrastructure` package.
2. THE `domain` package SHALL not depend on the `infrastructure` package, on the Spring Framework, or on any JSON, XML or CSV library.
3. THE Mock Provider Service SHALL keep the Format Writers and the Search Endpoint in the `infrastructure` package.
4. WHEN the Test Suite runs, THE Test Suite SHALL fail if the `domain` package depends on the `infrastructure` package or on the Spring Framework.
5. THE Mock Provider Service SHALL have no dependency on the Backend module.

### Requirement 10: Tests and verification

**User Story:** As the author, I want tests at the right levels, so that the mock can be trusted as the basis for later specs.

#### Acceptance Criteria

1. THE Test Suite SHALL include unit tests that show the Catalogue Generator is deterministic for a fixed Seed and Catalogue Window.
2. THE Test Suite SHALL include unit tests for each Format Writer, including the Empty Payload and escaping cases.
3. THE Test Suite SHALL include an integration test per Output Format that calls the Search Endpoint over HTTP and checks status, content type and content.
4. THE Test Suite SHALL include an integration test that shows an unknown route returns an Empty Payload with HTTP 200 for each Output Format.
5. THE Test Suite SHALL include an integration test that shows malformed parameter values return HTTP 400.
6. WHEN the three Provider Instances are up, a compose smoke check SHALL call each of the three ports and receive HTTP 200.
7. THE Test Suite SHALL include integration tests that show omitted Search Filters apply no constraint, that a request with no Search Filters returns every offered Itinerary, and that a date outside the Catalogue Window returns an Empty Payload.

### Requirement 11: Documentation

**User Story:** As a reviewer, I want the mock formats and decisions documented, so that I can understand them without reading the code.

#### Acceptance Criteria

1. THE Solution Report SHALL contain a mock providers section that describes the three Output Formats with an example response each.
2. THE Solution Report SHALL list the mock configuration environment variables, their defaults and the spec that adds the latency and failure variables.
3. WHEN the mock runtime is chosen, THE spec work SHALL record the choice in an ADR that lists the alternatives considered.
4. THE AI Workflow Log SHALL contain an entry for spec 001 with the prompts used, the agents and steering involved, what the AI got wrong and how it was corrected, and how the output was verified.
5. THE README SHALL list the command and the ports used to call the three mock services.
6. THE Solution Report and the README SHALL state that all Search Filters are optional and describe the Catalogue Window and its defaults.
