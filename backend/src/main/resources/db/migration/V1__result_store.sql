-- Result store. A result set is the aggregation output of one search, kept until expires_at.
-- Deleting a result set removes everything under it (see the trigger at the end).
--
-- The history of this schema (separate migrations for the carrier price, the streaming staging table,
-- the removal of per-row foreign keys and the removal of an unused index) was squashed into this file
-- because the schema was never deployed. The reasons for each choice are in docs/adr/0009-result-store.md
-- and docs/adr/0014-large-volume-miss-path.md.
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

-- The three tables below are bulk-written by one writer, so they carry no per-row foreign keys
-- (at 1M offers the checks cost more than half of the write). The delete trigger keeps them consistent.
create table offer (
    result_set_id     uuid          not null,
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
-- No primary key: nothing reads it, and the writer inserts distinct carriers per offer.
create table offer_carrier (
    result_set_id uuid             not null,
    offer_id      text collate "C" not null,
    carrier_code  text             not null,
    final_price   numeric(12, 2)   not null
);

create index offer_carrier_keyset_idx
    on offer_carrier (result_set_id, carrier_code, final_price, offer_id);

-- Streaming write: providers write their priced offers here in chunks while the set is building.
-- One set-based statement keeps the cheapest row per itinerary and moves it to offer, then the
-- staging rows of the set are deleted. No index (written once, read once) and unlogged (rebuilt by
-- the next search after a crash).
create unlogged table offer_staging (
    result_set_id     uuid             not null,
    provider          text             not null,
    provider_rank     smallint         not null,     -- ProviderId ordinal: ties go to the lowest
    seq               bigint           not null,     -- arrival order within the provider
    id                text collate "C" not null,      -- Itinerary_Id
    final_price       numeric(12, 2)   not null,
    base_price        numeric(12, 2)   not null,
    currency          char(3)          not null,
    markup_percent    numeric(7, 3)    not null,
    provider_offer_id text             not null,
    segments          jsonb            not null,
    carriers          text[]           not null
);

create function delete_result_set_rows() returns trigger language plpgsql as $$
begin
    delete from offer_carrier where result_set_id = old.id;
    delete from offer where result_set_id = old.id;
    delete from offer_staging where result_set_id = old.id;
    return old;
end $$;

create trigger result_set_delete_rows
    before delete on result_set
    for each row execute function delete_result_set_rows();
