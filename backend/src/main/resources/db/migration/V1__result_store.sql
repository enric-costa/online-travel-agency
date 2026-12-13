-- Result store (spec 012). A result set is the aggregation output of one search,
-- kept until expires_at. Deleting a result set removes everything under it.

create table result_set (
    id          uuid        primary key,
    search_date date        not null,
    origin      char(3)     not null,
    destination char(3)     not null,
    status      text        not null check (status in ('building', 'ready')),
    partial     boolean     not null,
    offer_count integer     not null default 0 check (offer_count >= 0),
    created_at  timestamptz not null,
    expires_at  timestamptz not null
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

-- One row per distinct carrier of an offer, so spec 014 can filter on any carrier.
create table offer_carrier (
    result_set_id uuid not null,
    offer_id      text collate "C" not null,
    carrier_code  text not null,
    primary key (result_set_id, offer_id, carrier_code),
    foreign key (result_set_id, offer_id) references offer (result_set_id, id) on delete cascade
);

create table provider_status (
    result_set_id uuid   not null references result_set (id) on delete cascade,
    provider      text   not null,
    status        text   not null,
    elapsed_ms    bigint not null,
    primary key (result_set_id, provider)
);
