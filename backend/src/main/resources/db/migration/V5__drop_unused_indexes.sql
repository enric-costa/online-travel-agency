-- Index review (spec 016, task 8.4, docs/performance/index-review.md).
-- The primary key of offer_carrier (result_set_id, offer_id, carrier_code) is read by no query: carrier pages
-- scan offer_carrier_keyset_idx, and the delete trigger of V4 reads by result_set_id, which both indexes lead
-- with. It only enforced uniqueness, and the writer already inserts distinct carriers per offer
-- (OfferRowMapper.carriersOf), once, from a deduplicated set. Maintaining it on 3.3M rows costs about 3 s of
-- the ready statement and ~0.2 GB of WAL.
alter table offer_carrier drop constraint offer_carrier_pkey;
