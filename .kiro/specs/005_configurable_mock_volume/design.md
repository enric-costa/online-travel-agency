# Design Document

## Overview

Spec 005 adds two optional settings to the mock provider, `MOCK_MIN_ITINERARIES_PER_DAY` and `MOCK_MAX_ITINERARIES_PER_DAY`. When both are set, each Catalogue Day holds a number of itineraries drawn from that range. When neither is set, the generator runs today's code unchanged.

Each mock container builds its own catalogue in memory at startup. Generation is a pure function of the seed, the window and the volume settings, so three containers with the same settings hold identical catalogues and differ only in the itineraries assigned to them. Nothing is shared at runtime.

Key decisions:

- **Two generation paths.** Legacy generation stays byte-for-byte the same, and a new sized path is used only when the settings are present. Rewriting the legacy path on top of the sized one would change the random draw order and therefore every catalogue, every live-test route and every documented example. The cost is two code paths in one class; spec 019 can merge them when it reworks generation.
- **Connections are built, not searched.** The sized path makes each connection by taking a generated direct flight and creating a second leg from its arrival airport with a valid layover. This always succeeds, needs no pair search, and is linear in the daily count. The legacy all-pairs search stays only in the legacy path.
- **One count, split by a fixed rule.** The day draws its count first, then splits it into invalid, connecting and direct itineraries. Small counts are all direct; from 10 upwards every kind of spec 001 is present.
- **A domain value for the range.** `DailyVolume(min, max)` holds and validates the range in the domain, like `CatalogueWindow` does for days. The Spring configuration only parses text and names variables in error messages.
- **Cap of 1,000,000.** It matches the assignment's upper bound. The sized path is linear, so the cap is about capacity, not algorithm. Flight numbers grow beyond four digits as needed: the backend `FlightSegment` only requires the flight number to start with the carrier code, and `GammaCsvParser` takes the first two characters as the carrier code, so longer numbers parse.

## Architecture

```mermaid
flowchart LR
  Env[MOCK_* environment] --> Props[MockProperties]
  Props --> Cfg[MockConfiguration]
  Cfg -->|Optional DailyVolume| Gen[CatalogueGenerator.generate]
  Gen -->|empty| Legacy[buildDay legacy path]
  Gen -->|present| Sized[buildSizedDay]
  Legacy --> Cat[FlightCatalogue]
  Sized --> Cat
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
public static FlightCatalogue generate(long seed, CatalogueWindow window);               // unchanged, legacy
public static FlightCatalogue generate(long seed, CatalogueWindow window, DailyVolume v); // sized
```

The shared step (airports and carriers from `SplittableRandom(seed)`) and the per-day stream `SplittableRandom(mix(seed, epochDay))` are the same for both paths, so day independence and determinism carry over (Requirements 3.1, 3.3). The legacy `buildDay` is not edited.

`buildSizedDay(airports, carriers, volume)` runs, in this order, on the day's stream:

1. Draw the count: `n = min + random.nextInt(max - min + 1)` (Requirements 2.1, 2.2).
2. Split it:

   | Count `n` | Invalid | Connecting | Direct |
   |---|---|---|---|
   | 1 to 9 | 0 | 0 | `n` |
   | 10 or more | 3 (one per defect kind) | `max(2, n / 5)` | the rest |

   For `n = 10` that is 3 invalid, 2 connecting and 5 direct. Direct is never below 5 from 10 upwards, and at least 1 below (Requirements 2.3 to 2.7).
3. Generate `direct` flights with the existing `directFlights` logic, parameterised by count instead of drawing 200 to 600. The sized path keeps each flight's base price in the draft and never calls the legacy `flightFor` scan, which is linear per connection.
4. Build `connecting` connections: pick a direct flight with `random.nextInt`, set the layover to 45 to 360 minutes, and create a second leg from its destination to any airport other than both the hub and the first origin. The second leg is a new segment with its own flight number. The base price follows the legacy formula `(first + second) * 90 / 100`, using a newly drawn second-leg base price.
5. Build the invalid itineraries with the existing `invalidItinerary` method, one per defect kind.
6. Assign providers exactly as the legacy path does: forced prefix ALL, TWO, ONE for direct and connecting, random for invalid, and the existing `pricesFor` that keeps prices distinct. With `n = 1` the only itinerary gets ALL, so the Search API returns three offers at three different prices (Requirement 3.4).

Flight numbers come from a per-day counter starting at 1000 and going upward. A day creates at most `direct + connecting + invalid` segments, which is at most `n + n / 5 + 3`. That is about 1.2 million at the cap, so numbers range from 4 to 7 digits and stay unique within the day (Requirement 4.2). Itinerary ids keep the `D<date>-I%04d` format, which widens naturally beyond 9999.

The cost is linear (Requirement 4.3): about 2,400 segments per day at 2000 itineraries, the case of Requirement 4.1, and about 1.2 million segments per day at the cap.

### Capacity at large values

Everything for every day is held in memory in each container. A rough estimate, not measured, is 0.5 to 1 GB of heap per day at 1,000,000 itineraries. A JVM in a container defaults to about a quarter of the container memory, so large values need `-Xmx` or `JAVA_TOOL_OPTIONS`, or fewer days. A request without filters, or for a busy route, returns very large payloads that the backend reads whole (spec 002) under one deadline (spec 003). These limits belong to spec 019. The measured run of Requirement 4.4 replaces the estimate in `SOLUTION.md`.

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

### MockConfiguration (infrastructure, changed)

```java
static Optional<DailyVolume> parseVolume(String min, String max);
```

| Input | Result |
|---|---|
| Both blank | `Optional.empty()`; the legacy path runs |
| One blank | startup fails: "`MOCK_MAX_ITINERARIES_PER_DAY` is required when `MOCK_MIN_ITINERARIES_PER_DAY` is set" (and the symmetric case) |
| Not an integer after trim | startup fails naming the variable and the value |
| `min < 1` | startup fails naming the variable and the range 1 to 1,000,000 |
| `max < min` | startup fails naming both variables and values |
| `max > 1,000,000` | startup fails naming the variable and the cap |

The checks run in this order and the first failure is reported, matching the style of `parseDays`. The error is an `IllegalStateException`, like the other settings. The `flightCatalogue` bean calls the overload that matches the parsed value.

### Compose

`docker-compose.yml` is not changed (Requirement 5.1). Documentation shows how to add the two variables to the three mock services. Using the same values on all three keeps their catalogues identical.

## Data Models

There is no new data model. `DailyVolume` is a validated value. `CatalogueItinerary`, `Segment`, `Money` and the wire formats are unchanged, so the backend needs no change.

Example for a single result: `MOCK_DAYS=1`, `MOCK_MIN_ITINERARIES_PER_DAY=1` and `MOCK_MAX_ITINERARIES_PER_DAY=1` on all three mocks. Each mock then holds one direct itinerary on `MOCK_START_DATE`. Calling a mock without filters shows its route. `GET /api/itineraries` for that route and date returns three offers, one per provider.

## Error Handling

| Situation | Behaviour |
|---|---|
| Invalid volume settings | Startup fails with a message naming the variable(s); the container is unhealthy and compose reports it |
| `DailyVolume` built with invalid values in code | `IllegalArgumentException` from the record, a programming error |
| Valid settings | No runtime error paths are added; search behaviour is unchanged |

## Testing Strategy

The project convention for property tests is used: a seeded `java.util.Random` or `SplittableRandom` drives a JUnit `@ParameterizedTest` with at least 100 cases (150 here). Each test is titled `Feature: 005_configurable_mock_volume, Property N: ...` and prints its seed. No new dependency is added.

- **Characterisation first.** Before any production change, a test pins a fingerprint of the legacy catalogue for 150 seeds and several windows. The fingerprint is a SHA-256 over a canonical rendering of every itinerary: id, segments, prices and defect. It is generated by the unchanged code and stored as a test resource. After the change, the same test proves Property 1.
- **Property tests:** Properties 1 to 7 below.
- **Configuration example tests** (`MockConfigurationTest`): unset, both set, padded values, one missing (both directions), `abc`, `0`, `-1`, `max < min`, `1000000` accepted, `1000001` rejected naming the variable and the cap.
- **Edge example:** `min = max = 1`, one day, seed 42 gives exactly one direct itinerary offered by ALPHA, BETA and GAMMA at three distinct prices.
- **Performance example:** generation at `DailyVolume(2000, 2000)` with 31 days finishes in under 10 seconds, measured with `System.nanoTime`. The real cost is expected to be well under a second, so the bound is deliberately loose to avoid flakiness.
- **Measurement example (on demand):** a test enabled by a system property such as `-Dmock.measure=true`, skipped otherwise, generates `DailyVolume(1_000_000, 1_000_000)` for one day and prints the duration and used heap. It has no pass or fail threshold; its numbers go to `SOLUTION.md` (Requirement 4.4).
- **Range sampling:** Property 2 states ranges up to 1,000,000, but the test samples mostly small ranges, with a few up to 20,000, to keep the run fast.
- **Endpoint example:** a mock started with `min = max = 1` returns exactly one itinerary without filters.
- **Regression:** the existing mock tests run unchanged against the legacy path, and so does the backend suite. With the stack running, the live tests confirm that compose without the settings is unchanged.

## Correctness Properties

A property is a statement that must hold for every valid input. Each property below is implemented by one property test.

### Property 1: Unset settings keep the legacy catalogue

*For any* sampled seed and window, the catalogue generated without volume settings SHALL have the same fingerprint as the catalogue generated by the code before this spec.

**Validates: Requirements 1.2, 3.5**

### Property 2: Each day holds a count inside the range

*For any* seed, window and `DailyVolume(min, max)` with `1 <= min <= max <= 1,000,000`, every Catalogue Day SHALL contain between `min` and `max` itineraries, including invalid ones. Each day SHALL contain at least one valid direct itinerary. A day with fewer than 10 itineraries SHALL contain no invalid itinerary.

**Validates: Requirements 2.1, 2.2, 2.4, 2.5, 2.7**

### Property 3: Coverage from ten itineraries upwards

*For any* seed, window and `DailyVolume` with `min >= 10`, every Catalogue Day SHALL satisfy the spec 001 coverage rules. These rules are: direct and connecting itineraries; shared itineraries with different prices; one offered by all three providers at pairwise different prices; one offered by a single provider; and at least one invalid itinerary of each defect kind, each really having that defect.

**Validates: Requirements 2.6**

### Property 4: A single itinerary is offered by every provider

*For any* seed and start date with `DailyVolume(1, 1)` and one day, the catalogue SHALL hold exactly one valid direct itinerary, offered by all three providers at three different prices.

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
