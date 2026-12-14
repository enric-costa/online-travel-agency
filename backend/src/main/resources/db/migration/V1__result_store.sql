-- Result store. A result set is the aggregation output of one search (already deduplicated, validated
-- and priced with the markup), kept until expires_at. Deleting a result set removes everything under it.
--
-- The history of this schema was squashed into this file because it was never deployed. The reasons for
-- the choices are in docs/adr/0009-result-store.md.
create table result_set (
    id                uuid        primary key,
    search_date       date        not null,
    origin            char(3)     not null,
    destination       char(3)     not null,
    status            text        not null check (status in ('building', 'ready')),
    partial           boolean     not null,
    offer_count       integer     not null default 0 check (offer_count >= 0),
    created_at        timestamptz not null,
    expires_at        timestamptz not null,
    -- One entry per provider: [{"provider": "ALPHA", "status": "SUCCESS", "elapsedMs": 120}, ...].
    -- Written when the set becomes ready. Three small entries per set, always read with the set.
    provider_statuses jsonb       not null default '[]'::jsonb
);

-- Finds the newest ready set of a search key.
create index result_set_lookup_idx
    on result_set (search_date, origin, destination, created_at desc)
    where status = 'ready';

-- Lets the cleanup job find expired sets.
create index result_set_expiry_idx
    on result_set (expires_at);

create table offer (
    result_set_id     uuid          not null references result_set (id) on delete cascade,
    -- Itinerary id. Byte order ("C") so SQL order equals Java String.compareTo order.
    id                text collate "C" not null,
    final_price       numeric(12, 2) not null check (final_price >= 0),
    base_price        numeric(12, 2) not null check (base_price >= 0),
    currency          char(3)       not null,
    markup_percent    numeric(7, 3) not null,
    provider          text          not null,
    provider_offer_id text          not null,
    segments          jsonb         not null,
    primary key (result_set_id, id)
);

-- Keyset index: order by final price then id within a set.
create index offer_keyset_idx
    on offer (result_set_id, final_price, id);

-- One row per distinct carrier of an offer, so a carrier filter is an ordered range scan.
-- The offer price is copied here so a carrier page needs no sort and no join to order.
create table offer_carrier (
    result_set_id uuid             not null,
    offer_id      text collate "C" not null,
    carrier_code  text             not null,
    final_price   numeric(12, 2)   not null,
    primary key (result_set_id, offer_id, carrier_code),
    foreign key (result_set_id, offer_id) references offer (result_set_id, id) on delete cascade
);

create index offer_carrier_keyset_idx
    on offer_carrier (result_set_id, carrier_code, final_price, offer_id);
