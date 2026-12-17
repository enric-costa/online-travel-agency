-- Cache of the offers of one search (route and date), after all the business rules. A row is served until
-- expires_at. Offers are stored as one JSON array, because they are always read and written as a whole.
create table flight_search_cache (
    origin       varchar(3)  not null,
    destination  varchar(3)  not null,
    flight_date  date        not null,
    expires_at   timestamptz not null,
    offers       jsonb       not null,
    primary key (origin, destination, flight_date)
);

-- Lets the cleanup of expired rows find them without reading the table.
create index flight_search_cache_expiry_idx on flight_search_cache (expires_at);
