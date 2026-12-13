# Requirements Document

## Introduction

The Search_Page lists offers with airline, flight numbers, times, price and provider, but it does not show where an itinerary goes. A connecting itinerary such as `LIS → AMS → FCO` is hard to tell from a direct one. This spec adds a Route_Column to the Results_Table.

The change is frontend only. The Search_API, its parameters (`origin`, `destination` and `date`, all mandatory), the response fields, the mocks, deduplication, pricing and validation do not change.

Out of scope: any backend or mock change; optional search parameters; pagination, result caps or streaming (specs 013 and 015); new filters (spec 014).

## Glossary

- **Search_Page**: The React page that lets a user search and shows the results.
- **Results_Table**: The table of the Search_Page that lists the offers.
- **Segment**: One flight leg of an offer, with an origin and a destination airport code.
- **Route_Column**: The Results_Table column that shows the Route_Text of each offer.
- **Route_Text**: The text built from the segments of an offer, as defined in Requirement 1.

## Requirements

### Requirement 1: Route text

**User Story:** As a user, I want to see the full route of each itinerary, so that I can tell direct flights from connections at a glance.

#### Acceptance Criteria

1. WHEN the segments of an offer join, meaning each segment's origin equals the previous segment's destination, THE Search_Page SHALL build the Route_Text from the origin of the first segment followed by the destination of every segment, joined with ` → `.
2. WHEN an offer is direct, THE Route_Text SHALL read like `LIS → FCO`.
3. WHEN an offer has one connection, THE Route_Text SHALL read like `LIS → AMS → FCO`.
4. IF two consecutive segments of an offer do not join, THEN THE Route_Text SHALL show every segment as its own `origin → destination` pair, in order, separated by `, `.

### Requirement 2: Route column

**User Story:** As a user, I want the route in the results table, so that I read it next to the price and the times.

#### Acceptance Criteria

1. THE Results_Table SHALL show a Route_Column for every offer.
2. THE Results_Table SHALL place the Route_Column first.
3. THE Results_Table SHALL keep its existing columns: airline, flight numbers, departure, arrival, price and provider.
4. THE Search_Page SHALL keep its search form, its states and its request to the Search_API unchanged.

### Requirement 3: Documentation

**User Story:** As a reviewer, I want the documentation to describe the new column, so that it matches the product.

#### Acceptance Criteria

1. THE `SOLUTION.md` frontend section SHALL describe the Route_Column and its rule for non-joining segments.
2. THE documentation SHALL include an AI_WORKFLOW entry for this spec.
