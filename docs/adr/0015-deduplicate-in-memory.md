# 0015. Deduplicate in memory and store the winners

- Status: Accepted. Supersedes [ADR 0014](0014-large-volume-miss-path.md).
- Date: 2026-12-14
- Spec: none (a decision taken while preparing the final delivery)

## Context

[ADR 0014](0014-large-volume-miss-path.md) streamed every validated offer into an unindexed Postgres staging table and deduplicated with one SQL statement (`distinct on`), so heap use stayed flat for a search of 3 x 1,000,000 offers. It also needed a streaming writer port, chunking, a delete trigger instead of foreign keys, and a long dedup and ready transaction (about 22 s at 3 x 1M).

That design exists because the mock providers return a whole route and date in one response, with no pagination and no filtering by price or carrier, so the backend cannot ask for less. But a mock only returns the itineraries of the searched origin, destination and date. With 12 airports and up to 1,000,000 itineraries per provider per day, one search receives tens of thousands of offers per provider, not millions. The 3 x 1M case comes from a test that stored a generated set, not from the compose stack.

## Options

- **A. Staging in Postgres (ADR 0014).** Flat memory at any size. More code and one more write of every offer.
- **B. Deduplicate in memory with a hash map, store only the winners (this ADR).** The domain already has it (`CheapestOffers`, a `LinkedHashMap` keyed by `ItineraryKey`). Each winner is written once. Memory grows with the response, so it is bounded by `search.max-in-memory-offers` (default 500,000 offers across the providers of one search).
- **C. Hybrid.** Map up to a threshold, staging above it. Two code paths that must agree, and no data to set the threshold.

## Decision

Option B. The simplest design that meets the sizes the stack really produces. The streaming parsers stay: each offer is validated and handed to an in-memory intake as it is read, so the response is never held as a whole `String`. After the shared deadline the intakes are reduced with `CheapestOffers`, the markup is applied, and `ResultStore.save` writes the result set in one pass (chunked inserts, then the set is marked `ready`).

The schema returns to plain foreign keys with `on delete cascade` and the primary key of `offer_carrier`, so the database enforces its own references again. There is no staging table, no delete trigger and no chunk-size setting.

## Consequences

- Positive: less code (the writer port, the Postgres writer, the staging table and the trigger are gone), integrity enforced by the database, one write per offer, a first page answered from the aggregated result without reading it back.
- Negative: memory grows with the size of a search. A provider whose answer would pass `search.max-in-memory-offers` is reported `FAILED` and left out, instead of the search completing. At 3 x 1,000,000 offers per search this design is not supported. The old 512 MB heap proof at that size no longer applies, and its slow tests were removed.
- Negative: the miss log line with phase timings (`fetch_staging_ms`, `dedup_ready_ms`) is gone, so `perf/report.py` no longer shows the phase table.
- Negative: deleting a very large set is a cascade again. Its cost at 1M offers has not been measured on this schema (the 3.0 to 3.4 s of ADR 0014 was with the trigger).

## When to revisit

If providers are changed to return unbounded answers, or a route can hold more offers than the limit, go back to option A or C. A provider that paged or filtered its results would make option B safe at any size.
