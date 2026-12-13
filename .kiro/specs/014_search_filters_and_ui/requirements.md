# Requirements Document

## Introduction

Spec 013 pages through a stored Result_Set with a signed Cursor. Spec 014 is Milestone M2. It adds two filters, max price and carrier, that the Search_API applies in the database over the stored Result_Set before the keyset condition, and it extends the minimal UI so a user can set the filters and move between Pages. After this spec the whole functional API is usable from the browser.

Decisions recorded here and written into the ADR:

- **Filters are not part of the Search_Key.** One stored Result_Set serves every filter combination, so changing a filter never calls a Provider. Origin, destination and date stay mandatory.
- **Carrier semantics: any segment.** An Offer matches a carrier filter when at least one of its segments is operated by one of the requested carriers. This matches the `offer_carrier` table of spec 012 (ADR 0010), which holds one row per distinct carrier of an Offer. The marketing versus operating carrier distinction does not exist in the mock data.
- **Max price semantics: inclusive, on the final price.** An Offer matches when its final price (markup included) is less than or equal to the max price.
- **The Cursor is bound to the filters.** The Cursor carries the filters of the search that created it. A Cursor sent with different filters is rejected, so a Page cannot be mixed with another filter set.
- **Carrier index.** Spec 014 adds a carrier keyset index so a carrier-filtered Page is an ordered index scan whose cost depends on the Page_Size and not on the size of the Result_Set. The filtered query is designed to be proven with `EXPLAIN`.

Out of scope: sort options, new search parameters, index tuning beyond the carrier index (spec 016), streaming and large volumes (spec 016), stampede protection (spec 016), a total count of matches, comparison features, charts, routing, state libraries and design effort. The providers, mocks, aggregation, pricing, validation and the Result_Store TTL do not change.

## Glossary

- **Backend**: The Java service that exposes the Search_API.
- **Search_API**: The `GET /api/itineraries` endpoint of the Backend.
- **Result_Store**: The Postgres-backed store of Result_Sets, reached through the Result_Store_Port.
- **Result_Store_Port**: The domain interface of the Result_Store.
- **Postgres_Adapter**: The infrastructure implementation of the Result_Store_Port.
- **Result_Set**: The stored, immutable outcome of one aggregation, identified by an id and by its Search_Key.
- **Search_Key**: The normalised date, origin and destination of a search. Filters are not part of it.
- **Offer**: One itinerary of a Result_Set. It has a final price, one or more segments and a set of distinct carrier codes.
- **Max_Price**: An optional filter value. An Offer matches when its final price is less than or equal to it.
- **Carrier_Filter**: An optional filter holding one or more carrier codes. An Offer matches when at least one of its carrier codes is in the filter.
- **Offer_Filter**: The combination of an optional Max_Price and an optional Carrier_Filter. An Offer matches an Offer_Filter when it matches every filter that is present. An empty Offer_Filter matches every Offer.
- **Carrier_Code**: A carrier code of one to three letters or digits, normalised to upper case.
- **Page**: At most Page_Size consecutive matching Offers of a Result_Set in Sort_Position order.
- **Page_Size**: The configurable number of Offers in a Page, default 25.
- **Sort_Position**: The pair (final price, itinerary id) of an Offer, as in spec 013.
- **Cursor**: The signed, opaque token of spec 013 that identifies a Result_Set, a direction, a Sort_Position and, from this spec, an Offer_Filter.
- **Carrier_Index**: The index of the Result_Store that serves a carrier-filtered Page in Sort_Position order.
- **Provider_Status**: The status (`SUCCESS`, `FAILED` or `TIMED_OUT`) of one Provider for a Result_Set.
- **Frontend**: The React and TypeScript application served by the Compose_Stack.
- **Search_Page**: The page of the Frontend that holds the search form and the results.
- **Partial_Notice**: The text on the Search_Page that names the Providers whose Provider_Status is not `SUCCESS`.
- **Compose_Stack**: The services started by `docker compose up --build`.
- **ADR**: An architecture decision record in `docs/adr/`.

## Requirements

### Requirement 1: ADR on filters

**User Story:** As a reviewer, I want the filter decisions recorded with their reasons, so that I can judge them and know their limits.

#### Acceptance Criteria

1. THE ADR SHALL record that filters are not part of the Search_Key, and that one Result_Set serves every filter combination without calling a Provider.
2. THE ADR SHALL record that a carrier filter matches an Offer when any of its segments is operated by a requested carrier, and the reasons.
3. THE ADR SHALL record that Max_Price is inclusive and applies to the final price.
4. THE ADR SHALL record that the Cursor is bound to the Offer_Filter and the reasons.
5. THE ADR SHALL describe the Carrier_Index, the query shape for one and for several carriers, the alternatives considered and the reason for the choice.
6. THE ADR SHALL record that Offers matching several requested carriers are returned once.

### Requirement 2: Max price filter

**User Story:** As a user, I want to see only itineraries up to a price, so that I can stay within my budget.

#### Acceptance Criteria

1. THE Search_API SHALL accept an optional `maxPrice` query parameter.
2. WHEN `maxPrice` is sent, THE Search_API SHALL return only Offers whose final price is less than or equal to the Max_Price.
3. GIVEN a Result_Set with final prices 100, 200 and 300, WHEN `maxPrice=200` is sent, THEN THE Search_API SHALL return the Offers priced 100 and 200.
4. THE Search_API SHALL compare the Max_Price with the final price, markup included, and SHALL NOT expose or use the base price.
5. IF `maxPrice` is blank, not a decimal number, negative, has more than two decimal places or exceeds 9,999,999,999.99, THEN THE Search_API SHALL answer with 400, the error code `INVALID_MAX_PRICE` for the parameter `maxPrice`, in the same error shape as the other parameters.
6. THE Search_API SHALL accept `maxPrice=0`.

### Requirement 3: Carrier filter

**User Story:** As a user, I want to see only itineraries of the carriers I choose, so that I can travel with the airlines I prefer.

#### Acceptance Criteria

1. THE Search_API SHALL accept an optional `carrier` query parameter that may be repeated.
2. WHEN one or more `carrier` values are sent, THE Search_API SHALL return only Offers that have at least one segment operated by one of the requested Carrier_Codes.
3. GIVEN Offers of carriers AA and BB, WHEN `carrier=AA` is sent, THEN THE Search_API SHALL return only the Offers that have an AA segment.
4. GIVEN an Offer with segments operated by AA and BB, WHEN `carrier=BB` is sent, THEN THE Search_API SHALL return that Offer.
5. WHEN several `carrier` values are sent, THE Search_API SHALL return an Offer that matches more than one of them exactly once.
6. THE Search_API SHALL treat carrier codes case-insensitively and SHALL treat repeated or differently cased copies of one code as one code.
7. IF a `carrier` value is blank, is not one to three letters or digits, or more than 10 distinct Carrier_Codes are sent, THEN THE Search_API SHALL answer with 400, the error code `INVALID_CARRIER` for the parameter `carrier`, in the same error shape as the other parameters.

### Requirement 4: Combined validation

**User Story:** As an API client, I want every invalid parameter reported together, so that I can fix a request in one step.

#### Acceptance Criteria

1. IF several of `origin`, `destination`, `date`, `maxPrice` and `carrier` are invalid, THEN THE Search_API SHALL report every invalid parameter in one 400 response.
2. THE Search_API SHALL validate the filters before reading the Result_Store or calling a Provider.
3. WHEN a filter matches no Offer, THE Search_API SHALL answer 200 with an empty Page, no Next_Cursor, no Previous_Cursor and the Provider_Statuses of the Result_Set.
4. WHERE no filter is sent, THE Search_API SHALL behave as in spec 013.

### Requirement 5: Filters before paging over the stored set

**User Story:** As a user, I want every page of a filtered search to be full and complete, so that I can trust that I have seen every match.

#### Acceptance Criteria

1. THE Backend SHALL apply the Offer_Filter in the Result_Store before the keyset condition and before the limit of the Page query.
2. GIVEN an Offer_Filter and more matching Offers than the Page_Size, WHEN the Pages are requested by following Next_Cursors, THEN every Page except the last SHALL hold exactly Page_Size Offers.
3. GIVEN an Offer_Filter, WHEN the Pages are requested by following Next_Cursors, THEN every matching Offer SHALL be returned exactly once, in ascending Sort_Position order, and no non-matching Offer SHALL be returned.
4. GIVEN an Offer_Filter, WHEN the Pages are requested forward and then backward by Previous_Cursors, THEN THE Search_API SHALL return the same Pages in reverse order.
5. GIVEN a stored Result_Set, WHEN a search with a different Offer_Filter is made for the same Search_Key, THEN THE Backend SHALL NOT call any Provider and SHALL read the same Result_Set.
6. THE Backend SHALL NOT include the Offer_Filter in the Search_Key or in the lookup of a ready Result_Set.
7. WHEN a Page is requested with an Offer_Filter, THE Search_API SHALL return the Provider_Statuses of the Result_Set in the same response fields as without a filter.
8. WHEN a Page is requested with an Offer_Filter, THE Search_API SHALL NOT return a total count of matches.

### Requirement 6: Cursor bound to the filters

**User Story:** As an operator, I want a Cursor to be usable only with the filters it was created for, so that a user never sees a mix of two filter sets.

#### Acceptance Criteria

1. THE Cursor SHALL encode the Offer_Filter of the search that created it, as part of the signed content.
2. WHEN a Cursor is sent, THE Search_API SHALL compare the Offer_Filter of the Cursor with the Offer_Filter of the request.
3. IF the Offer_Filter of the Cursor differs from the Offer_Filter of the request, THEN THE Search_API SHALL answer with 400 and the code `INVALID_CURSOR`, without reading the Result_Store.
4. THE Search_API SHALL consider two Offer_Filters equal when they have equal Max_Price values (numerically, so `200` and `200.00` are equal) and equal sets of Carrier_Codes, in any order.
5. THE Search_API SHALL return Next_Cursors and Previous_Cursors that carry the Offer_Filter of the Page they come with.
6. IF a Cursor carries a version that this Backend does not support, THEN THE Search_API SHALL answer with 400 and the code `INVALID_CURSOR`.
7. THE problem detail of an invalid Cursor SHALL NOT include the Cursor content, the filter values of the Cursor, the signature, exception messages or stack traces.

### Requirement 7: Filters without the Result_Store

**User Story:** As a user, I want filters to mean the same thing whether or not the result was stored, so that the results never depend on a cache outcome.

#### Acceptance Criteria

1. WHEN a first search misses the Result_Store, THE Backend SHALL save the unfiltered Result_Set and SHALL return the first Page of the Offers that match the Offer_Filter.
2. IF saving the Result_Set fails, THEN THE Backend SHALL return the first Page of the matching Offers of the live result, with no Next_Cursor.
3. IF reading the stored first Page fails, THEN THE Backend SHALL log the failure with its cause and run the live search, and SHALL apply the Offer_Filter to the live result.
4. WHILE the Result_Store is disabled, THE Search_API SHALL apply the Offer_Filter to the live result and return every matching Offer with no Cursor, as in spec 011.
5. THE in-memory evaluation of an Offer_Filter and its evaluation in the Postgres_Adapter SHALL select the same Offers from the same Offers.
6. IF every Provider failed, THEN THE Search_API SHALL answer as in spec 010, whatever the Offer_Filter.

### Requirement 8: Carrier index

**User Story:** As an operator, I want a carrier-filtered Page to cost about the same as an unfiltered one, so that a rare carrier does not make deep scans.

#### Acceptance Criteria

1. THE Result_Store SHALL provide a Carrier_Index ordered by Result_Set id, carrier code, final price and itinerary id.
2. THE Result_Store SHALL store the final price of an Offer in each `offer_carrier` row of that Offer, so that the Carrier_Index can serve the order without reading the `offer` table.
3. THE Backend SHALL create the Carrier_Index and the new column with a Flyway migration that applies to a database that already holds spec 012 and 013 data.
4. WHEN the Postgres_Adapter saves a Result_Set, THE Postgres_Adapter SHALL write the final price into every `offer_carrier` row it inserts.
5. WHEN a Page is read for one requested carrier, THE Postgres_Adapter SHALL read it from the Carrier_Index in Sort_Position order without a sort step.
6. WHEN a Page is read for several requested carriers, THE Postgres_Adapter SHALL read at most Page_Size plus one rows per requested carrier from the Carrier_Index and return each matching Offer once.
7. THE Postgres_Adapter SHALL NOT use `OFFSET`.
8. WHEN only a Max_Price is requested, THE Postgres_Adapter SHALL read the Page from the keyset index of spec 012 with the price bound as an additional condition.

### Requirement 9: Architecture boundaries

**User Story:** As an engineer, I want the filter rules in the domain and the query in the adapter, so that the technology can change without touching business rules.

#### Acceptance Criteria

1. THE Offer_Filter, its matching rule and its equality SHALL be in the domain package and SHALL use domain types only.
2. THE Result_Store_Port SHALL take the Offer_Filter in its Page read.
3. THE Cursor encoding of the Offer_Filter SHALL be in the delivery layer, and the SQL SHALL be in the Postgres_Adapter.
4. THE domain package SHALL NOT depend on Spring, the JDBC driver, Flyway, Hikari or the infrastructure packages.
5. THE Postgres_Adapter SHALL build the Page query from fixed SQL text and bound parameters, and SHALL NOT concatenate a filter value into the SQL.

### Requirement 10: Search page filters

**User Story:** As a user, I want to set a max price and carriers on the search page, so that I can narrow the results.

#### Acceptance Criteria

1. THE Search_Page SHALL provide a labelled max price input and a labelled carriers input.
2. WHERE the user enters carriers, THE Search_Page SHALL accept codes separated by commas or spaces and SHALL send each as a `carrier` parameter.
3. WHEN the user submits the form, THE Search_Page SHALL send a search without a Cursor, with the origin, destination, date and the filters that are not blank.
4. WHEN the user submits the form with blank filters, THE Search_Page SHALL send no filter parameter.
5. IF the Search_API answers 400, THEN THE Search_Page SHALL show the error messages of the response, including those of the filters.
6. THE Search_Page SHALL show only the Offers of the Page it received and SHALL NOT filter Offers in the browser.

### Requirement 11: Search page paging

**User Story:** As a user, I want next and previous controls, so that I can browse a large result.

#### Acceptance Criteria

1. WHILE a Page has a Next_Cursor, THE Search_Page SHALL show an enabled next control.
2. WHILE a Page has a Previous_Cursor, THE Search_Page SHALL show an enabled previous control.
3. WHILE a Page has no Next_Cursor, THE Search_Page SHALL show the next control disabled.
4. WHILE a Page has no Previous_Cursor, THE Search_Page SHALL show the previous control disabled.
5. WHEN the user activates the next or the previous control, THE Search_Page SHALL request the Page with the Cursor and with the origin, destination, date and filters of the search that produced the current results.
6. WHEN the user edits a form field without submitting, THE Search_Page SHALL keep using the submitted search for paging.
7. WHEN the user submits the form, THE Search_Page SHALL discard the Cursors of the previous search.
8. WHILE a Page is loading, THE Search_Page SHALL disable the form and the paging controls.
9. IF the Search_API answers 410, THEN THE Search_Page SHALL tell the user that the results expired and that a new search is needed, and SHALL NOT show the stale Offers.
10. IF the Search_API answers 400 or 503 for a Cursor, THEN THE Search_Page SHALL show an error message and keep the paging controls usable for a retry of the current Page.

### Requirement 12: Search page states and partial notice

**User Story:** As a user, I want clear loading, empty and partial-result states, so that I know what I am looking at.

#### Acceptance Criteria

1. WHILE a request is in progress, THE Search_Page SHALL show a loading message.
2. WHEN a Page has no Offers and every Provider_Status is `SUCCESS`, THE Search_Page SHALL show "No results".
3. WHERE a Provider_Status of the Result_Set is `FAILED` or `TIMED_OUT`, THE Search_Page SHALL show the Partial_Notice with the name and the status of each such Provider.
4. THE Search_Page SHALL show the Partial_Notice on every Page of a search, for a freshly aggregated Result_Set and for a stored one.
5. THE Search_Page SHALL show for each Offer the final price and the provider, as in spec 007.
6. IF the Search_API answers with a body that does not have the expected shape, THEN THE Search_Page SHALL show a generic error message.
7. THE Search_Page SHALL ignore the answer of a request that the user replaced with a newer one.
8. THE Search_Page SHALL show the number of Offers of the current Page and SHALL NOT show a total count.

### Requirement 13: Verification

**User Story:** As a reviewer, I want the filters and the UI proven, so that I can trust Milestone M2.

#### Acceptance Criteria

1. THE test suite SHALL test, against a real Postgres, that `maxPrice=200` over prices 100, 200 and 300 returns two Offers.
2. THE test suite SHALL test, against a real Postgres, that a carrier filter matches on any segment and returns an Offer matching several requested carriers once.
3. THE test suite SHALL test, over generated Result_Sets with at least 100 seeded cases, that the Postgres_Adapter and the in-memory filter select the same Offers, and that forward and backward paging with filters returns every match once in order with full Pages.
4. THE test suite SHALL test that each invalid `maxPrice` and `carrier` value answers 400 with its code, and that all errors of one request are reported together.
5. THE test suite SHALL test that a Cursor sent with other filters answers 400 `INVALID_CURSOR`, and that equal filters in another form (`200` and `200.00`, carriers in another order or case) are accepted.
6. THE test suite SHALL test, with the mocks, that changing filters for a stored Result_Set calls no Provider.
7. THE test suite SHALL assert with `EXPLAIN` that a one-carrier Page query uses the Carrier_Index with no sort node, and that a several-carrier Page query reads a number of rows bounded by the Page_Size, on a stored set large enough to make the planner choose the index.
8. THE test suite SHALL test the Flyway migration on a database that holds an Offer with carriers before the migration.
9. THE test suite SHALL include Frontend component tests for the filter inputs, the paging controls and their disabled states, the 410 message, the empty state, the error state and the Partial_Notice.
10. THE test suite SHALL include one end-to-end check on the Compose_Stack that searches, filters by carrier and max price, and moves to the next and the previous Page.

### Requirement 14: Documentation

**User Story:** As a reviewer, I want the documentation to describe the filters and the UI, so that it matches the implementation.

#### Acceptance Criteria

1. THE `SOLUTION.md` search API section SHALL describe `maxPrice` and `carrier`, their validation codes, the carrier semantics, the cursor binding and the Carrier_Index.
2. THE `SOLUTION.md` frontend section SHALL describe the filters, the paging controls and the states.
3. THE `SOLUTION.md` Assumptions and trade-offs section SHALL record the any-segment carrier semantics, the inclusive final-price filter, that old cursors become invalid after the upgrade, and that the filtered paging has no total count.
4. THE README SHALL contain the demo steps for Milestone M2.
5. THE documentation SHALL include an AI_WORKFLOW entry for this spec.
