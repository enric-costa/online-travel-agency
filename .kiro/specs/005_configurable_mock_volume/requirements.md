# Requirements Document

## Introduction

Spec 005 lets a developer choose how many itineraries each mock provider generates per day. Two environment variables, `MOCK_MIN_ITINERARIES_PER_DAY` and `MOCK_MAX_ITINERARIES_PER_DAY`, bound the number of itineraries that each Mock_Provider serves on each Catalogue Day. Both are mandatory. Setting both to 1 with `MOCK_DAYS=1` gives a catalogue with a single itinerary, which makes manual checks and demos easy to follow. Wider ranges give more data.

Each mock container generates its own catalogue at startup. The catalogue is deterministic, so containers started with the same seed, window and volume settings build identical catalogues and differ only in which itineraries they serve and at what price. The new settings keep that property. Each provider serves its own count for each day, drawn from the range, taken from a shared pool of itineraries that is larger than any single count, so providers overlap on some itineraries (Amendment 2).

Both variables are required, so there is a single generation path. The spec 001 generation of 200 to 999 flights per day (Legacy_Generation) is removed: a mock without both settings fails to start. The compose stack sets both variables explicitly on all three mocks.

The upper bound is capped at 1,000,000 itineraries per day, the upper bound of the assignment's volume. Generation is linear in the count. At 100,000 to 1,000,000 itineraries per day the limits are memory (each container holds every day in memory), JVM heap and payload sizes; these are documented here but not solved. Spec 016 (`016_performance_tuning_and_validation`) makes the backend and the stack handle those volumes and reuses these settings.

Out of scope: making the backend, the payload transfer and the stack cope with 100,000 to 1,000,000 itineraries per day, and memory tuning of the mock containers (spec 016); choosing which providers offer an itinerary; configuring the airports, carriers, connection ratio or defect counts; latency and failure simulation (spec 009).

## Glossary

- **Mock_Provider**: One running instance of the mock provider service (Alpha, Beta or Gamma), each in its own container.
- **Catalogue_Generator**: The deterministic component of the mock that builds the Flight_Catalogue at startup from the seed, the window and the volume settings.
- **Flight_Catalogue**: All itineraries a Mock_Provider holds in memory, grouped by Catalogue_Day.
- **Catalogue_Day**: One date of the catalogue window set by `MOCK_START_DATE` and `MOCK_DAYS`.
- **Itinerary**: One Direct_Itinerary or Connecting_Itinerary in the Flight_Catalogue, valid or invalid.
- **Direct_Itinerary**: An itinerary with one flight segment.
- **Connecting_Itinerary**: An itinerary with two flight segments joined at a hub airport.
- **Invalid_Itinerary**: A Connecting_Itinerary generated with a deliberate defect (spec 001 Requirement 3.7).
- **Daily_Count**: The number of itineraries one Mock_Provider serves on one Catalogue_Day, counting every Direct_Itinerary, Connecting_Itinerary and Invalid_Itinerary it offers. Each provider has its own Daily_Count for each day.
- **Day_Pool**: The itineraries the Catalogue_Generator generates for one Catalogue_Day, from which every provider takes the itineraries it serves. Every itinerary of the pool is served by at least one provider.
- **Volume_Settings**: The pair `MOCK_MIN_ITINERARIES_PER_DAY` and `MOCK_MAX_ITINERARIES_PER_DAY`.
- **Legacy_Generation**: The generation behaviour before this spec: 200 to 600 direct itineraries, 60 to 150 connecting itineraries and 6 invalid itineraries per Catalogue_Day. It is removed by this spec and is named here only to describe what is replaced.
- **Volume_Cap**: The highest accepted value of `MOCK_MAX_ITINERARIES_PER_DAY` in this spec, 1,000,000, the upper bound of the assignment's volume.
- **Coverage_Guarantees**: The spec 001 rules that every Catalogue_Day contains direct, connecting, shared, all-provider, single-provider and invalid itineraries of each defect kind (spec 001 Requirements 3.3 to 3.8).
- **Compose_Stack**: The full system started with `docker compose up --build`.

## Requirements

### Requirement 1: Volume configuration

**User Story:** As a developer, I want to set the minimum and maximum number of itineraries per day through environment variables, so that I can run the mocks with exactly the amount of data a check needs.

#### Acceptance Criteria

1. THE Mock_Provider SHALL read the minimum Daily_Count from the environment variable `MOCK_MIN_ITINERARIES_PER_DAY` and the maximum Daily_Count from `MOCK_MAX_ITINERARIES_PER_DAY`, and SHALL require both.
2. THE Catalogue_Generator SHALL have a single generation path, driven by the Volume_Settings, and SHALL NOT retain Legacy_Generation.
3. IF one or both of the Volume_Settings are missing or blank, THEN THE Mock_Provider SHALL fail to start with a message that names every missing variable.
4. IF a Volume_Setting is not an integer, THEN THE Mock_Provider SHALL fail to start with a message that names the invalid variable and its value.
5. IF `MOCK_MIN_ITINERARIES_PER_DAY` is less than 1, THEN THE Mock_Provider SHALL fail to start with a message that names the variable and the accepted range.
6. IF `MOCK_MAX_ITINERARIES_PER_DAY` is less than `MOCK_MIN_ITINERARIES_PER_DAY`, THEN THE Mock_Provider SHALL fail to start with a message that names both variables and their values.
7. IF `MOCK_MAX_ITINERARIES_PER_DAY` is greater than the Volume_Cap, THEN THE Mock_Provider SHALL fail to start with a message that names the variable and the Volume_Cap.
8. THE Mock_Provider SHALL accept surrounding whitespace in Volume_Setting values, as it does for the existing `MOCK_` variables.

### Requirement 2: Daily count

**User Story:** As a developer, I want each day to hold a number of itineraries inside the configured range, so that the data volume is predictable.

#### Acceptance Criteria

1. THE Catalogue_Generator SHALL make each Mock_Provider serve, on each Catalogue_Day, a Daily_Count between `MOCK_MIN_ITINERARIES_PER_DAY` and `MOCK_MAX_ITINERARIES_PER_DAY`, both inclusive, drawn separately for each provider and day.
2. WHEN `MOCK_MIN_ITINERARIES_PER_DAY` equals `MOCK_MAX_ITINERARIES_PER_DAY`, THE Catalogue_Generator SHALL make every Mock_Provider serve exactly that Daily_Count on every Catalogue_Day.
3. WHEN every Daily_Count of a Catalogue_Day is 1, THE Catalogue_Generator SHALL generate one valid Direct_Itinerary for that Catalogue_Day.
4. THE Catalogue_Generator SHALL generate at least one valid Direct_Itinerary on every Catalogue_Day.
5. THE Catalogue_Generator SHALL generate an Invalid_Itinerary only as part of the Daily_Counts, never in addition to them, and a Mock_Provider SHALL serve an itinerary at most once on a Catalogue_Day.
6. WHEN the Day_Pool has 10 or more itineraries, THE Catalogue_Generator SHALL satisfy the Coverage_Guarantees for that Catalogue_Day, which is the case whenever every Daily_Count is 10 or more.
7. WHEN the Day_Pool has less than 10 itineraries, THE Catalogue_Generator SHALL NOT be required to satisfy the Coverage_Guarantees, and SHALL generate valid itineraries before Invalid_Itineraries.
8. THE Catalogue_Generator SHALL size the Day_Pool from the Daily_Counts, so that the Day_Pool is never smaller than the largest Daily_Count and never larger than their sum, with providers overlapping on about half of what they serve.
9. THE Catalogue_Generator SHALL NOT be bound by the spec 001 range of 200 to 999 flights per Catalogue_Day; that range is superseded by the Volume_Settings.

### Requirement 3: Determinism and provider overlap

**User Story:** As a developer, I want the volume settings to keep the catalogue reproducible and identical across the three containers, so that the same itinerary can still be offered by several providers.

#### Acceptance Criteria

1. WHEN the Catalogue_Generator runs twice with the same seed, window and Volume_Settings, THE Catalogue_Generator SHALL produce identical Flight_Catalogues.
2. WHEN three Mock_Providers start with the same seed, window and Volume_Settings, THE Mock_Providers SHALL hold identical Flight_Catalogues and SHALL each serve only the itineraries assigned to their provider, so a provider's response holds exactly its Daily_Count itineraries for the day.
3. THE Daily_Count and the itineraries of a Catalogue_Day SHALL depend only on the seed, the date and the Volume_Settings, never on the window's start or length.
4. WHEN every Daily_Count of a Catalogue_Day is 1, THE Catalogue_Generator SHALL offer that itinerary through all three providers, each at a different price, so the Search API returns one offer per provider for it.
5. THE Catalogue_Generator SHALL NOT read the clock, the environment or any state other than the seed, the window and the Volume_Settings.

### Requirement 4: Generation cost

**User Story:** As a developer, I want the generation cost to scale predictably with the configured data, so that configuring more data does not surprise me.

#### Acceptance Criteria

1. WHEN `MOCK_MIN_ITINERARIES_PER_DAY` and `MOCK_MAX_ITINERARIES_PER_DAY` are both set to 2000 and `MOCK_DAYS` is 31, THE Catalogue_Generator SHALL complete generation in under 10 seconds on a developer machine.
2. THE Catalogue_Generator SHALL assign flight numbers that are unique within a Catalogue_Day for every Daily_Count up to the Volume_Cap, each flight number being a carrier code followed by digits.
3. THE Catalogue_Generator SHALL take time and memory proportional to the total number of itineraries, and SHALL NOT compare pairs of flights in the sized path.
4. WHEN the spec is complete, THE `SOLUTION.md` SHALL record a measured generation run at the Volume_Cap for one Catalogue_Day with its duration and heap use, as a measurement and not as a pass or fail threshold.

### Requirement 5: Compose stack

**User Story:** As a reviewer, I want the compose stack to start with explicit volume settings, so that the demo data is predictable and no default hides a missing setting.

#### Acceptance Criteria

1. THE Compose_Stack SHALL set `MOCK_MIN_ITINERARIES_PER_DAY` and `MOCK_MAX_ITINERARIES_PER_DAY` explicitly, with the same values, on all three mocks.
2. WHEN the Compose_Stack runs, THE backend live tests that depend on the catalogue SHALL use routes and dates that exist in the catalogue the Compose_Stack generates.
3. WHEN the default test runs of the mock and backend modules complete, THE existing tests SHALL continue to pass.

### Requirement 6: Testing

**User Story:** As the author, I want the volume behaviour proven by tests, so that the settings can be trusted and later changed safely.

#### Acceptance Criteria

1. THE mock tests SHALL cover the configuration parsing: both missing, only one missing, blank, non-integer, minimum below 1, maximum below minimum, maximum above the Volume_Cap, both set and whitespace.
2. THE mock tests SHALL verify by property that, for generated seeds, dates and ranges within the Volume_Cap, every provider serves on every Catalogue_Day a Daily_Count inside the range and every Catalogue_Day has at least one valid Direct_Itinerary.
3. THE mock tests SHALL verify that the Coverage_Guarantees hold for every Catalogue_Day with a Daily_Count of 10 or more.
4. THE mock tests SHALL verify that a catalogue generated with both Volume_Settings set to 1 and one Catalogue_Day holds exactly one valid Direct_Itinerary offered by all three providers.
5. THE mock tests SHALL verify that a mock context started without one or both Volume_Settings fails to start, and SHALL NOT keep the Legacy_Generation fingerprint test.
6. THE mock tests SHALL verify that generation of 2000 itineraries per day with 31 days meets Requirement 4.1, and SHALL include an on-demand measurement test for Requirement 4.4 that is excluded from the default run.

### Requirement 7: Documentation

**User Story:** As the author, I want the new settings and their limits documented, so that the deliverable stays accurate and the scaling work is not forgotten.

#### Acceptance Criteria

1. WHEN the spec is complete, THE `SOLUTION.md` mock section SHALL describe the Volume_Settings and that both are mandatory, the Volume_Cap, the memory guidance for large values and an example that produces a single itinerary.
2. WHEN the spec is complete, THE `SOLUTION.md` SHALL explain that each container generates its own catalogue and that identical settings give identical catalogues.
3. WHEN the spec is complete, THE Assumptions and trade-offs section of `SOLUTION.md` SHALL record the Volume_Cap and its reason, that values from 100,000 upwards need more heap and fewer days, the threshold of 10 below which the Coverage_Guarantees do not apply, and that Legacy_Generation was removed so both settings are mandatory.
4. WHEN the spec is complete, THE `ROADMAP.md` SHALL list this spec as 005, shift the later specs by one number, and state in the large-dataset spec that it reuses the Volume_Settings and focuses on the backend and the stack handling the volumes.
5. WHEN the spec is complete, THE `docs/AI_WORKFLOW.md` SHALL contain an entry for this spec recording prompts, agents and steering used, AI mistakes and corrections, and verification.
