# Design Document

## Overview

This spec adds a route column to the results table. It is frontend only. The backend already returns the segments of every offer, so no API, domain or mock change is needed. The search contract stays `origin`, `destination` and `date`, all mandatory.

Key decisions:

- **Route text is a pure function** in `format.ts`, next to `airlineNames` and `flightNumbers`. It is easy to test in isolation, including with generated input.
- **The column is added, not substituted.** The table has no origin or destination columns today, so nothing is replaced.
- **Non-joining segments are shown pair by pair** instead of hiding the gap. Spec 008 filters such itineraries out, so this is a defensive display rule and not an expected case.

## Architecture

```mermaid
flowchart LR
  Page[SearchPage] --> Table[ResultsTable]
  Table --> Route[routeText in format.ts]
```

No dependency changes and no new library.

## Components and Interfaces

- `format.ts`: new `routeText(segments: Segment[]): string`.
- `ResultsTable.tsx`: new "Route" column, placed first, rendering `routeText(offer.segments)`.

Route algorithm:

```ts
export function routeText(segments: Segment[]): string {
  const joined = segments.every((s, i) => i === 0 || s.origin === segments[i - 1].destination)
  return joined
    ? [segments[0].origin, ...segments.map((s) => s.destination)].join(' → ')
    : segments.map((s) => `${s.origin} → ${s.destination}`).join(', ')
}
```

`isOffer` already guarantees at least one segment, so the empty case does not arise.

## Data Models

No stored data and no API field changes. `Segment` already has `origin` and `destination`.

## Error Handling

No new failure mode. The function is total over non-empty segment lists.

## Testing Strategy

Property-based testing is limited to the route text, the only pure behaviour with a clear universal statement. The frontend has no property-testing library and none is added. Each property runs as a Vitest test over at least 100 segment lists from a small seeded generator.

- `format.test.ts`: examples for a direct itinerary, one connection and non-joining segments, plus Properties 1 and 2.
- `ResultsTable.test.tsx`: the table shows the route first and keeps the existing columns.
- `SearchPage.test.tsx`: existing tests adapted to the extra column, so the cell positions shift by one.

## Correctness Properties

### Property 1: Route text of joined segments

*For any* non-empty chain of segments in which each segment's origin equals the previous segment's destination, `routeText` returns the first origin followed by every destination, joined by ` → `, so it contains exactly `n + 1` airport codes for `n` segments.

**Validates: Requirements 1.1, 1.2, 1.3**

### Property 2: Route text of non-joined segments

*For any* non-empty list of segments with at least one pair of consecutive segments that do not join, `routeText` returns one `origin → destination` pair per segment, in order, separated by `, `.

**Validates: Requirements 1.4**

## Requirement Coverage

| Requirement | Covered by |
|---|---|
| 1.1 to 1.4 | `routeText`, Properties 1 and 2, example tests |
| 2.1 to 2.4 | `ResultsTable`, `ResultsTable.test.tsx`, adapted `SearchPage.test.tsx` |
| 3.1, 3.2 | Documentation tasks |
