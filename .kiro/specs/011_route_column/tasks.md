# Implementation Plan: Route column

## Overview

Add a pure `routeText` function, then the Route column in the table, then tests and documentation. Frontend is React + TypeScript with Vitest. No backend change and no new dependency. Each step leaves the build green.

## Tasks

- [x] 1. Add the route text and the Route column
  - [x] 1.1 Add `routeText` to `format.ts`
    - Follow the design algorithm: joined segments give `A → B → C`, non-joined segments give `A → B, C → D`.
    - _Requirements: 1.1, 1.2, 1.3, 1.4_
  - [x] 1.2 Write tests for the route text
    - **Property 1: Route text of joined segments**
    - **Validates: Requirements 1.1, 1.2, 1.3**
    - **Property 2: Route text of non-joined segments**
    - **Validates: Requirements 1.4**
    - Run each property over at least 100 seeded generated segment lists. Add example tests for a direct itinerary (`LIS → FCO`), one connection (`LIS → AMS → FCO`) and non-joining segments.
    - _Requirements: 1.1, 1.2, 1.3, 1.4_
  - [x] 1.3 Add the Route column to `ResultsTable`
    - Add a first "Route" column rendering `routeText(offer.segments)` and keep the other columns.
    - _Requirements: 2.1, 2.2, 2.3, 2.4_
  - [x] 1.4 Write the table tests and adapt the page tests
    - Add `ResultsTable.test.tsx` checking the header order (Route first, then the existing columns) and the cells of an offer with a connection. Adapt `SearchPage.test.tsx` to the extra column.
    - _Requirements: 2.1, 2.2, 2.3, 2.4_

- [x] 2. Checkpoint: frontend
  - Run the frontend tests and the production build. Ensure all tests pass and ask the user if questions arise.

- [x] 3. Document the change
  - [x] 3.1 Update `SOLUTION.md`
    - Frontend section: the Route column and the rule for non-joining segments.
    - _Requirements: 3.1_
  - [x] 3.2 Add the AI_WORKFLOW entry
    - Add the `docs/AI_WORKFLOW.md` entry with prompts, agents and steering used, what the AI got wrong and how it was corrected, and how the output was verified. Record that a first version of this spec (optional origin and destination) was dropped and restarted.
    - _Requirements: 3.2_

- [x] 4. Final checkpoint
  - Run the frontend tests and build and the backend tests, and boot the compose stack. Confirm the served page contains the Route column. Ensure all tests pass and ask the user if questions arise.

## Notes

- Commit messages use the `011` prefix.
- Frontend property tests use a small seeded generator, not a new library.
- Property tests are part of the required tasks. Nothing in this plan is optional.

## Task Dependency Graph

```json
{
  "waves": [
    { "id": 0, "tasks": ["1.1"] },
    { "id": 1, "tasks": ["1.2", "1.3"] },
    { "id": 2, "tasks": ["1.4"] },
    { "id": 3, "tasks": ["2"] },
    { "id": 4, "tasks": ["3.1", "3.2"] },
    { "id": 5, "tasks": ["4"] }
  ]
}
```
