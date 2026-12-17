-- One row per offer instead of one JSON array per search, so the filters (maximum price, carriers) run in
-- the database. The cache holds disposable data, so the V1 table is dropped and not migrated.
drop table flight_search_cache;

create table flight_search_cache (
    origin       varchar(3)  not null,
    destination  varchar(3)  not null,
    flight_date  date        not null,
    expires_at   timestamptz not null,
    primary key (origin, destination, flight_date)
);

-- Lets the cleanup of expired searches find them without reading the table.
create index flight_search_cache_expiry_idx on flight_search_cache (expires_at);

create table flight_search_cache_offer (
    origin       varchar(3)     not null,
    destination  varchar(3)     not null,
    flight_date  date           not null,
    -- Order in which the business rules returned the offers. Reads keep it.
    position     integer        not null,
    -- Final price, the one the maximum price filter compares.
    price        numeric(12, 2) not null check (price >= 0),
    -- Distinct carrier codes of the segments, upper case. The carrier filter matches any of them.
    carriers     text[]         not null,
    offer        jsonb          not null,
    primary key (origin, destination, flight_date, position),
    foreign key (origin, destination, flight_date)
        references flight_search_cache (origin, destination, flight_date) on delete cascade
);

-- Serves the maximum price filter within one search.
create index flight_search_cache_offer_price_idx
    on flight_search_cache_offer (origin, destination, flight_date, price);
