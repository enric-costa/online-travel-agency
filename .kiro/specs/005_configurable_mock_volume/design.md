# Design Document

## Overview

Spec 005 adds two mandatory settings to the mock provider, `MOCK_MIN_ITINERARIES_PER_DAY` and `MOCK_MAX_ITINERARIES_PER_DAY`. Each mock serves, on each Catalogue Day, a number of itineraries drawn from that range. A mock started without both settings fails to start.

Each mock container builds its own catalogue in memory at startup. Generation is a pure function of the seed, the window and the volume settings, so three containers with the same settings hold identical catalogues and differ only in the itineraries assigned to them. Nothing is shared at runtime.

Key decisions:

- **One generation path.** The settings are mandatory, so the spec 001 generation (200 to 999 flights per day, all-pairs connection search) is removed together with its `buildDay`, `validConnections`, `connectingCopy` and `flightFor` code. The random draw order of the sized path is unchanged, so catalogues generated with a given volume are the same as before this amendment. Catalogues of the removed path are gone, so documented routes and live-test routes that relied on them must be rechecked against the compose volume.
- **Connections are built, not searched.** The sized path makes each connection by taking a generated direct flight and creating a second leg from its arrival airport with a valid layover. This always succeeds, needs no pair search, and is linear in the daily count. The legacy all-pairs search is removed with the legacy path.
- **One count per provider, one shared pool (Amendment 2).** The day draws one count per provider, inside the range, then sizes a pool of itineraries and splits it into invalid, connecting and direct itineraries. Each provider is given exactly its count from the pool, so a mock returns N itineraries with N in the range; before this amendment the count sized the pool and each mock served only a share of it (about 62%). Small pools are all direct; from 10 upwards every kind of spec 001 is present.
- **A domain value for the range.** `DailyVolume(min, max)` holds and validates the range in the domain, like `CatalogueWindow` does for days. The Spring configuration only parses text and names variables in error messages.
- **Cap of 1,000,000.** It matches the assignment's upper bound. The sized path is linear, so the cap is about capacity, not algorithm. Flight numbers grow beyond four digits as needed: the backend `FlightSegment` only requires the flight number to start with the carrier code, and `GammaCsvParser` takes the first two characters as the carrier code, so longer numbers parse.

## Architecture

```mermaid
flowchart LR
  Env[MOCK_* environment] --> Props[MockProperties]
  Props --> Cfg[MockConfiguration]
  Cfg -->|DailyVolume| Gen[CatalogueGenerator.generate]
  Gen --> Sized[buildSizedDay]
  Sized --> Cat[FlightCatalogue]
  Cat --> Search[FlightSearch]
```

Dependencies are unchanged: `infrastructure.config` depends on `domain`, and the domain stays free of Spring (spec 001 Requirement 3.9, enforced by the mock `ArchitectureTest`).

## Components and Interfaces

### DailyVolume (domain, new)

```java
public record DailyVolume(int min, int max) {
    public static final int MIN_COUNT = 1;
    public static final int MAX_COUNT = 1_000_000;   // Volume_Cap
    public DailyVolume { /* 1 <= min <= max <= MAX_COUNT, else IllegalArgumentException */ }
}
```

### CatalogueGenerator (domain, changed)

```java
public static FlightCatalogue generate(long seed, CatalogueWindow window, DailyVolume volume);
```

The shared step (airports and carriers from `SplittableRandom(seed)`) and the per-day stream `SplittableRandom(mix(seed, epochDay))` give day independence and determinism (Requirements 3.1, 3.3). The legacy `generate(long, CatalogueWindow)` overload, `buildDay`, the pair search (`validConnections`, `connectingCopy`, `flightFor`), the legacy-only constants (`MIN_DIRECT_FLIGHTS`, `MAX_DIRECT_FLIGHTS`, `MIN_CONNECTIONS`, `MAX_CONNECTIONS`, `INVALID_PER_DEFECT`) and the `DayBuilder` indirection are removed. `directFlights(count, ...)` and `invalidItineraries(..., perDefect)` stay, with the per-defect count fixed at 1.

`buildSizedDay(airports, carriers, volume)` runs, in this order, on the day's stream:

1. Draw one count per provider, in `ProviderId` order: `n_p = min + random.nextInt(max - min + 1)` (Requirements 2.1, 2.2). Size the pool: `n = max(max(n_p), floor(20 * sum(n_p) / 37))`. The factor 20/37 is the inverse of 1.85, the average number of providers per itinerary of the earlier 25/35/40 split, so providers overlap as before. The pool is never smaller than the largest count and never larger than the sum (Requirement 2.8).
2. Split the pool `n`:

   | Count `n` | Invalid | Connecting | Direct |
   |---|---|---|---|
   | 1 to 9 | 0 | 0 | `n` |
   | 10 or more | 3 (one per defect kind) | `max(2, n / 5)` | the rest |

   For `n = 10` that is 3 invalid, 2 connecting and 5 direct. Direct is never below 5 from 10 upwards, and at least 1 below (Requirements 2.3 to 2.7).
3. Generate `direct` flights with the existing `directFlights` logic, parameterised by count instead of drawing 200 to 600. The sized path keeps each flight's base price in the draft and has no `flightFor` scan, which was linear per connection.
4. Build `connecting` connections: pick a direct flight with `random.nextInt`, set the layover to 45 to 360 minutes, and create a second leg from its destination to any airport other than both the hub and the first origin. The second leg is a new segment with its own flight number. The base price follows the formula `(first + second) * 90 / 100`, using a newly drawn second-leg base price.
5. Build the invalid itineraries with the existing `invalidItinerary` method, one per defect kind.
6. Assign providers so that each provider serves exactly `n_p` itineraries (Requirement 2.1). The first itineraries of the pool, all valid, are offered by all providers, then by all but one, then by one, when the quotas allow it. Then each provider in turn takes itineraries nobody offers yet, at random, and fills the rest of its quota from itineraries it does not offer yet. This covers every itinerary whenever the quotas allow it; an itinerary left without a provider is dropped. The existing `pricesFor` keeps the prices distinct. With every `n_p = 1` the pool is one itinerary offered by all three, so the Search API returns three offers at three different prices (Requirement 3.4).

Flight numbers come from a per-day counter starting at 1000 and going upward. A day creates at most `direct + connecting + invalid` segments, which is at most `n + n / 5 + 3`. That is about 1.2 million at the cap, so numbers range from 4 to 7 digits and stay unique within the day (Requirement 4.2). Itinerary ids keep the `D<date>-I%04d` format, which widens naturally beyond 9999.

The cost is linear (Requirement 4.3): about 2,400 segments per day at 2000 itineraries, the case of Requirement 4.1, and about 2 million segments per day at the cap, since the pool is about 1.6 times the count of one provider. Flight numbers stay within 7 digits.

### Capacity at large values

Everything for every day is held in memory in each container. The pool is about 1.6 times a provider's count, so a day at 1,000,000 itineraries per provider holds about 1.6 million itineraries. The measured run of the first version (a pool of 1,000,000) was about 440 MiB per day; scale it by 1.6 until the run is repeated. A JVM in a container defaults to about a quarter of the container memory, so large values need `-Xmx` or `JAVA_TOOL_OPTIONS`, or fewer days. A request without filters, or for a busy route, returns very large payloads that the backend reads whole (spec 002) under one deadline (spec 003). These limits belong to spec 020. The measured run of Requirement 4.4 replaces the estimate in `SOLUTION.md`.

### MockProperties and application.yml (infrastructure, changed)

```java
public record MockProperties(String providerId, String format, String seed, String startDate, String days,
                             String minItinerariesPerDay, String maxItinerariesPerDay) {}
```

```yaml
mock:
  min-itineraries-per-day: ${MOCK_MIN_ITINERARIES_PER_DAY:}
  max-itineraries-per-day: ${MOCK_MAX_ITINERARIES_PER_DAY:}
```

The empty default only lets the binding succeed; `MockConfiguration` then rejects a blank value, like `MOCK_PROVIDER_ID` and `MOCK_FORMAT`.

### MockConfiguration (infrastructure, changed)

```java
static DailyVolume parseVolume(String min, String max);
```

| Input | Result |
|---|---|
| Both blank or null | startup fails: "`MOCK_MIN_ITINERARIES_PER_DAY` and `MOCK_MAX_ITINERARIES_PER_DAY` are required" |
| One blank or null | startup fails: "`<VARIABLE>` is required" naming the missing variable |
| Not an integer after trim | startup fails naming the variable and the value |
| `min < 1` | startup fails naming the variable and the range 1 to 1,000,000 |
| `max < min` | startup fails naming both variables and values |
| `max > 1,000,000` | startup fails naming the variable and the cap |

The checks run in this order and the first failure is reported, matching the style of `parseDays`. The error is an `IllegalStateException`, like the other settings. The `flightCatalogue` bean passes the parsed `DailyVolume` to `CatalogueGenerator.generate`.

### Compose

`docker-compose.yml` sets `MOCK_MIN_ITINERARIES_PER_DAY` and `MOCK_MAX_ITINERARIES_PER_DAY` explicitly on the three mock services (Requirement 5.1). Using the same values on all three keeps their catalogues identical. Because compose no longer falls back to the legacy catalogue, the README route, the backend live tests and the frontend demo route must exist in the catalogue those values generate.

## Data Models

There is no new data model. `DailyVolume` is a validated value. `CatalogueItinerary`, `Segment`, `Money` and the wire formats are unchanged, so the backend needs no change.

Example for a single result (the compose configuration): `MOCK_DAYS=1`, `MOCK_MIN_ITINERARIES_PER_DAY=1` and `MOCK_MAX_ITINERARIES_PER_DAY=1` on all three mocks. Each mock then holds one direct itinerary on `MOCK_START_DATE`. Calling a mock without filters shows its route. `GET /api/itineraries` for that route and date returns three offers, one per provider.

## Error Handling

| Situation | Behaviour |
|---|---|
| Missing, blank or invalid volume settings | Startup fails with a message naming the variable(s); the container is unhealthy and compose reports it |
| `DailyVolume` built with invalid values in code | `IllegalArgumentException` from the record, a programming error |
| Valid settings | No runtime error paths are added; search behaviour is unchanged |

## Testing Strategy

The project convention for property tests is used: a seeded `java.util.Random` or `SplittableRandom` drives a JUnit `@ParameterizedTest` with at least 100 cases (150 here). Each test is titled `Feature: 005_configurable_mock_volume, Property N: ...` and prints its seed. No new dependency is added.

- **Legacy fingerprint removed.** The characterisation test that pinned the legacy catalogue (`LegacyCatalogueFingerprintPropertyTest` and `legacy-catalogue-fingerprints.properties`) was needed only while two paths existed and is deleted with the legacy path. Tests that used the legacy `generate(seed, window)` as a convenient catalogue now pass an explicit `DailyVolume`. Tests that only describe the removed 200 to 999 range are deleted.
- **Property tests:** Properties 1 to 7 below.
- **Configuration example tests** (`MockConfigurationTest`): both missing, blank, both set, padded values, one missing (both directions), `abc`, `0`, `-1`, `max < min`, `1000000` accepted, `1000001` rejected naming the variable and the cap.
- **Edge example:** `min = max = 1`, one day, seed 42 gives exactly one direct itinerary offered by ALPHA, BETA and GAMMA at three distinct prices.
- **Performance example:** generation at `DailyVolume(2000, 2000)` with 31 days finishes in under 10 seconds, measured with `System.nanoTime`. The real cost is expected to be well under a second, so the bound is deliberately loose to avoid flakiness.
- **Measurement example (on demand):** a test enabled by a system property such as `-Dmock.measure=true`, skipped otherwise, generates `DailyVolume(1_000_000, 1_000_000)` for one day and prints the duration and used heap. It has no pass or fail threshold; its numbers go to `SOLUTION.md` (Requirement 4.4).
- **Range sampling:** Property 2 states ranges up to 1,000,000, but the test samples mostly small ranges, with a few up to 20,000, to keep the run fast.
- **Endpoint example:** a mock started with `min = max = 1` returns exactly one itinerary without filters.
- **Startup example:** a Spring context started without one or both settings fails with a message naming the missing variables.
- **Regression:** the remaining mock tests run against the sized path with explicit volumes, and the backend suite runs unchanged. With the stack running, the live tests confirm the compose catalogue still serves the routes they use.

## Correctness Properties

A property is a statement that must hold for every valid input. Each property below is implemented by one property test.

### Property 1: Both settings are required

*For any* pair where one or both values are null or blank, `parseVolume` SHALL fail with a message that names every missing variable and no variable that is present.

**Validates: Requirements 1.1, 1.2, 1.3**

### Property 2: Each provider serves a count inside the range each day

*For any* seed, window and `DailyVolume(min, max)` with `1 <= min <= max <= 1,000,000`, every provider SHALL serve, on every Catalogue Day, between `min` and `max` itineraries, including invalid ones. Each day SHALL contain at least one valid direct itinerary. A day whose pool has fewer than 10 itineraries SHALL contain no invalid itinerary.

**Validates: Requirements 2.1, 2.2, 2.4, 2.5, 2.7**

### Property 3: Coverage from ten itineraries upwards

*For any* seed, window and `DailyVolume` with `min >= 10`, every Catalogue Day SHALL satisfy the spec 001 coverage rules. These rules are: direct and connecting itineraries; shared itineraries with different prices; one offered by all three providers at pairwise different prices; one offered by a single provider; and at least one invalid itinerary of each defect kind, each really having that defect.

**Validates: Requirements 2.6**

### Property 4: A single itinerary is offered by every provider

*For any* seed and start date with `DailyVolume(1, 1)` and one day, the catalogue SHALL hold exactly one valid direct itinerary, offered by all three providers at three different prices (every quota is 1, so the pool is 1).

**Validates: Requirements 2.3, 3.4**

### Property 5: Sized generation is deterministic and window-independent

*For any* seed, `DailyVolume` and two windows that share a date, generating twice SHALL give equal catalogues. The shared date SHALL hold the same itineraries in both windows.

**Validates: Requirements 3.1, 3.2, 3.3**

### Property 6: Flight numbers identify flights within a day

*For any* seed, window and `DailyVolume`, two segments on the same Catalogue Day with the same flight number SHALL be equal. Every flight number SHALL be a carrier code followed by one or more digits.

**Validates: Requirements 4.2**

### Property 7: Only well-formed ranges are accepted

*For any* pair of integers `(min, max)`, `parseVolume` SHALL accept the pair exactly when `1 <= min <= max <= 1,000,000`. Otherwise it SHALL fail with a message naming the offending variable or variables.

**Validates: Requirements 1.4, 1.5, 1.6, 1.7**
