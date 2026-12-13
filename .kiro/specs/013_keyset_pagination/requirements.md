# Requirements Document

## Introduction

Spec 012 stores every Result_Set in Postgres and returns only the first N Offers, with no way to reach the rest. This spec replaces that interim Response_Bound with keyset (cursor) pagination. A user pages through a Result_Set with an opaque Cursor, one Page at a time, forward and backward, in a fixed order: final price ascending, then itinerary id ascending.

Keyset pagination is chosen over offset for two reasons. A stored Result_Set is immutable, so the usual argument that rows change while paging does not apply. The real reasons are that `OFFSET n` scans and discards n rows, so deep Pages of a 1M-row set get slow, and that keyset needs no count of all rows. The cost is that users can go to the next or previous Page, not jump to Page N. The ADR records this.

Decisions recorded here and written into the ADR:

- **Total count: omitted.** The Search_API returns no total. Counting a filtered set is expensive and spec 014 adds filters. A Page reports only whether a next and a previous Page exist.
- **Cursor on an expired set: error.** A Cursor that points to a Result_Set that expired or was deleted is answered with 410 Gone. The Backend does not restart the search silently, because a new Result_Set may differ from the old one and the Pages would shift under the user. The client restarts without a Cursor.

Max price and carrier filters (spec 014), user-selectable sort order, page size chosen by the client, streaming and large-volume work (spec 015), stampede protection (spec 016) and index tuning (spec 017) are out of scope. The Search_API parameters `origin`, `destination` and `date` stay mandatory. The frontend does not change (spec 014 adds paging to the UI). The providers, mocks, aggregation, pricing and validation do not change.

## Glossary

- **Backend**: The Java service that exposes the Search_API.
- **Search_API**: The `GET /api/itineraries` endpoint of the Backend.
- **Result_Store**: The Postgres-backed store of Result_Sets from spec 012, reached through the Result_Store_Port.
- **Result_Store_Port**: The domain interface of the Result_Store.
- **Result_Set**: The stored, immutable outcome of one aggregation, identified by an id and by its Search_Key.
- **Search_Key**: The normalised date, origin and destination of a search.
- **Offer**: One itinerary of a Result_Set.
- **Sort_Position**: The pair (final price, itinerary id) of an Offer. Offers are ordered by final price ascending, then by itinerary id ascending. The itinerary id is unique within a Result_Set, so Sort_Positions are unique.
- **Page**: At most Page_Size consecutive Offers of a Result_Set in Sort_Position order.
- **Page_Size**: The configurable number of Offers in a Page, default 25.
- **Cursor**: An opaque token that identifies a Result_Set, a direction (next or previous) and a Sort_Position. It is sent back to the Search_API to get the adjacent Page.
- **Next_Cursor**: The Cursor returned with a Page to request the Page that follows it.
- **Previous_Cursor**: The Cursor returned with a Page to request the Page that precedes it.
- **Cursor_Secret**: The configured secret used to sign Cursors.
- **ADR**: An architecture decision record in `docs/adr/`.

## Requirements

### Requirement 1: ADR on keyset versus offset

**User Story:** As a reviewer, I want the pagination choice recorded with its reasons, so that I can judge the decision and know its limits.

#### Acceptance Criteria

1. THE ADR SHALL compare keyset pagination and offset pagination.
2. THE ADR SHALL state that a stored Result_Set is immutable, so rows changing while paging is not the reason for keyset.
3. THE ADR SHALL state that `OFFSET n` scans and discards n rows, so the latency of deep Pages grows with depth, and that keyset latency does not.
4. THE ADR SHALL state that keyset needs no count of all rows.
5. THE ADR SHALL state the cost of keyset: users can go to the next or previous Page, not jump to Page N.
6. THE ADR SHALL record the decision to omit the total count and the reasons.
7. THE ADR SHALL record the decision to answer a Cursor of an expired Result_Set with 410 Gone, and the reasons.
8. THE ADR SHALL record that the sort order is fixed and not user-selectable, and that another order would need its own index and a Cursor bound to that order.

### Requirement 2: Fixed order

**User Story:** As a user, I want a predictable order, so that paging never repeats or skips an offer.

#### Acceptance Criteria

1. THE Search_API SHALL order the Offers of every Page by final price ascending, then by itinerary id ascending.
2. THE Search_API SHALL NOT accept a parameter that changes the order.
3. WHEN several Offers have the same final price, THE Search_API SHALL order them by itinerary id ascending, using the byte order of spec 012.
4. THE keyset index of spec 012 on (`result_set_id`, final price, id) SHALL serve the query of every Page without a sort step.

### Requirement 3: First Page

**User Story:** As a user, I want the first Page of a search with no extra parameters, so that existing clients keep working.

#### Acceptance Criteria

1. WHILE the Result_Store is enabled, WHEN a search has no Cursor, THE Search_API SHALL return the first Page of the Result_Set, as in spec 012.
2. THE Page_Size SHALL be configurable and default to 25.
3. IF the Page_Size is zero or negative, THEN THE Backend SHALL fail at startup with a message that names the setting and its value.
4. THE `result-store.page-size` setting SHALL replace the `result-store.response-bound` setting of spec 012, with the same default.
5. WHILE the Result_Store is disabled, THE Search_API SHALL answer every search with the full live result and no Cursor, as in spec 011.

### Requirement 4: Paging with a Cursor

**User Story:** As a user, I want to move to the next or previous Page, so that I can browse a large result set.

#### Acceptance Criteria

1. THE Search_API SHALL accept an optional `cursor` query parameter.
2. WHEN a Page has a following Page, THE Search_API SHALL return a Next_Cursor with it.
3. WHEN a Page is the last Page, THE Search_API SHALL return no Next_Cursor.
4. WHEN a Page has a preceding Page, THE Search_API SHALL return a Previous_Cursor with it.
5. WHEN a Page is the first Page, THE Search_API SHALL return no Previous_Cursor.
6. WHEN a Next_Cursor is sent, THE Search_API SHALL return the Page of the Offers whose Sort_Position is greater than the Sort_Position of the Cursor, up to Page_Size Offers, in ascending order.
7. WHEN a Previous_Cursor is sent, THE Search_API SHALL return the Page of the Offers whose Sort_Position is less than the Sort_Position of the Cursor, up to Page_Size Offers, in ascending order.
8. WHEN a Previous_Cursor is sent, THE Search_API SHALL return the same Page that was returned before the Page the Previous_Cursor came from.
9. THE Search_API SHALL decide whether a following or preceding Page exists without counting the Offers of the Result_Set.
10. THE Search_API SHALL NOT call any Provider when a Cursor is sent.
11. WHEN a Cursor is sent, THE Search_API SHALL return the stored Provider_Statuses of its Result_Set in the same response fields as for a first Page.
12. THE Search_API SHALL return the Next_Cursor and the Previous_Cursor in a `page` field of the response, together with the number of Offers in the Page. The existing `offers` and `providers` fields SHALL NOT change.
13. THE Search_API SHALL NOT return a total count of Offers.

### Requirement 5: Completeness and stability

**User Story:** As a user, I want every offer exactly once, so that I can trust that I have seen all of them.

#### Acceptance Criteria

1. GIVEN a Result_Set of 1,000 Offers and the default Page_Size, WHEN the Pages are requested by following Next_Cursors from the first Page, THEN 40 Pages SHALL return every Offer exactly once, in ascending Sort_Position order, and the last Page SHALL have no Next_Cursor.
2. GIVEN a Result_Set where several Offers have the same final price, including ties that straddle a Page boundary, WHEN the Pages are requested by following Next_Cursors, THEN no Offer SHALL be skipped or repeated.
3. GIVEN a Result_Set whose size is an exact multiple of Page_Size, WHEN the last Page is requested, THEN it SHALL be full and have no Next_Cursor.
4. WHEN the Pages of a Result_Set are requested forward and then backward by Previous_Cursors, THE Search_API SHALL return the same Pages in reverse order.
5. WHEN the same Cursor is sent twice before the Result_Set expires, THE Search_API SHALL return the same Page both times.
6. WHEN a Result_Set has no Offers, THE Search_API SHALL return an empty Page with no Next_Cursor and no Previous_Cursor.

### Requirement 6: Cursor format and integrity

**User Story:** As an operator, I want cursors that clients cannot forge or interpret, so that the pagination contract can change without breaking them and cannot be abused.

#### Acceptance Criteria

1. THE Cursor SHALL be opaque: a URL-safe string whose content is not part of the API contract.
2. THE Cursor SHALL encode the id of the Result_Set, the direction and the Sort_Position.
3. THE Backend SHALL sign every Cursor with the Cursor_Secret and verify the signature before using the Cursor.
4. IF a Cursor is malformed, has an invalid signature or has been modified, THEN THE Search_API SHALL answer with 400 and the problem detail code `INVALID_CURSOR`, without reading the Result_Store.
5. IF a Cursor was created for a different Search_Key than the `origin`, `destination` and `date` of the request, THEN THE Search_API SHALL answer with 400 and the code `INVALID_CURSOR`.
6. THE Cursor SHALL carry the Search_Key, so that Requirement 6.5 can be checked without reading the Result_Store.
7. THE Cursor_Secret SHALL be configurable through application settings, with a default that works in the Compose_Stack and is documented as a development value.
8. IF the Cursor_Secret is blank, THEN THE Backend SHALL fail at startup with a message that names the setting.
9. WHILE the Result_Store is disabled, IF a Cursor is sent, THEN THE Search_API SHALL answer with 400 and the code `INVALID_CURSOR`.
10. THE problem detail of an invalid Cursor SHALL NOT include the Cursor content, the signature, exception messages or stack traces.

### Requirement 7: Expired Result_Sets

**User Story:** As a user, I want a clear answer when my pages have expired, so that I know to search again.

#### Acceptance Criteria

1. IF a Cursor refers to a Result_Set that has expired, has been deleted or is not `ready`, THEN THE Search_API SHALL answer with 410 and the problem detail code `RESULT_SET_EXPIRED`.
2. THE Search_API SHALL NOT start a new search or call any Provider because of an expired Cursor.
3. WHEN a client repeats the search without a Cursor after a 410, THE Search_API SHALL follow the cache flow of spec 012.
4. THE decision to answer 410 instead of restarting the search SHALL be recorded in the ADR and in the `SOLUTION.md` pagination section.
5. THE expiry of a Result_Set SHALL be decided by the application clock of spec 012, never by `now()` in SQL.

### Requirement 8: Architecture boundaries

**User Story:** As an engineer, I want pagination behind the domain port, so that the technology can change without touching domain rules.

#### Acceptance Criteria

1. THE Result_Store_Port SHALL replace its bounded first Page read with a Page read that takes a Result_Set reference, a direction, an optional Sort_Position and a limit, and returns the Offers and whether a further Page exists in that direction, using domain types only.
2. THE Result_Store_Port SHALL offer finding a ready Result_Set by its id and the current time.
3. THE Cursor encoding, signing and verification SHALL be in the delivery layer or the domain, and SHALL NOT be in the Postgres_Adapter.
4. THE domain package SHALL NOT depend on Spring, the JDBC driver, Flyway, Hikari or the infrastructure packages.
5. THE Postgres_Adapter SHALL read a Page with a row-value comparison on (final price, id) that uses the keyset index, and SHALL NOT use `OFFSET`.

### Requirement 9: Failure behaviour

**User Story:** As an operator, I want a store failure to be reported and not hidden, so that a user is not given a wrong Page.

#### Acceptance Criteria

1. IF reading a Page for a first search fails, THEN THE Backend SHALL log the failure with its cause and run the live search, as in spec 012.
2. IF reading a Page for a Cursor fails, THEN THE Search_API SHALL log the failure with its cause and answer with 503 and the code `SEARCH_UNAVAILABLE`, and SHALL NOT call any Provider.
3. WHEN the first Page of a live search is returned after a failed save, THE Search_API SHALL return it with no Next_Cursor, because there is no stored Result_Set to page.

### Requirement 10: Configuration

**User Story:** As an operator, I want pagination settings, so that I can tune them per environment.

#### Acceptance Criteria

1. THE Backend SHALL read `result-store.page-size` (`RESULT_STORE_PAGE_SIZE`, default 25).
2. THE Backend SHALL read `result-store.cursor-secret` (`RESULT_STORE_CURSOR_SECRET`, with a development default).
3. THE Compose_Stack SHALL work with the defaults.

### Requirement 11: Verification

**User Story:** As a reviewer, I want the behaviour and the use of the keyset index proven, so that I can trust the pagination.

#### Acceptance Criteria

1. THE test suite SHALL test, against a real Postgres, that a Result_Set of 1,000 Offers is returned in 40 Pages with every Offer exactly once in order.
2. THE test suite SHALL test pages over generated Result_Sets with heavy price ties, for forward and backward paging, with at least 100 seeded cases.
3. THE test suite SHALL test that an invalid, tampered, wrong-key and disabled-store Cursor each answer 400 `INVALID_CURSOR`.
4. THE test suite SHALL test that a Cursor of an expired Result_Set answers 410 `RESULT_SET_EXPIRED`, with a controllable clock, and that no Provider is called.
5. THE test suite SHALL test, with the mocks, that following Next_Cursors calls no Provider.
6. THE test suite SHALL assert with `EXPLAIN` that the Page query uses the keyset index and has no sort node, on a stored set large enough to make the planner choose the index.
7. THE existing tests that depend on the Response_Bound SHALL be adapted to the Page_Size.

### Requirement 12: Documentation

**User Story:** As a reviewer, I want the documentation to describe pagination and its trade-offs, so that it matches the implementation.

#### Acceptance Criteria

1. THE `SOLUTION.md` pagination section SHALL describe the order, the keyset query, the Cursor, the 410 decision, the total count decision and the keyset reasoning of the Introduction.
2. THE `SOLUTION.md` Assumptions and trade-offs section SHALL record that deep paging is bounded by the TTL of the Result_Set, and that users cannot jump to Page N.
3. THE API documentation SHALL describe the `cursor` parameter, the `page` field and the 400 and 410 responses.
4. THE documentation SHALL include an AI_WORKFLOW entry for this spec.
