-- Streaming write of a result set (spec 016). Providers write their priced offers here in chunks
-- while the set is building; one set-based statement keeps the cheapest row per itinerary and
-- moves it to offer, then the staging rows of the set are deleted.
-- No index: the table is written once and read once, and the deduplication sorts it.
create table offer_staging (
    result_set_id     uuid             not null references result_set (id) on delete cascade,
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
