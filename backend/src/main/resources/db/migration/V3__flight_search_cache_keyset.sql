-- Keyset pagination. Offers are read in price then itinerary id order, so the offer table is keyed by that
-- order and the position column of V2 goes away. The cache holds disposable data, so the stored searches
-- and their offers are dropped and not migrated.
drop table flight_search_cache_offer;
delete from flight_search_cache;

create table flight_search_cache_offer (
    origin        varchar(3)       not null,
    destination   varchar(3)       not null,
    flight_date   date             not null,
    -- Final price, the one the maximum price filter compares and the first sort key.
    price         numeric(12, 2)   not null check (price >= 0),
    -- Text form of the itinerary key, unique within a search. Byte order ("C") so SQL order equals the order
    -- of String.compareTo in the code.
    itinerary_id  text collate "C" not null,
    -- Distinct carrier codes of the segments, upper case. The carrier filter matches any of them.
    carriers      text[]           not null,
    offer         jsonb            not null,
    -- The primary key is the keyset index: a page is a range scan from a position, and the price filter
    -- uses its prefix.
    primary key (origin, destination, flight_date, price, itinerary_id),
    foreign key (origin, destination, flight_date)
        references flight_search_cache (origin, destination, flight_date) on delete cascade
);
