-- Carrier filter support (spec 014). The offer price is copied into each carrier row so a
-- one-carrier page is an ordered range scan of offer_carrier_keyset_idx.

alter table offer_carrier add column final_price numeric(12, 2);

update offer_carrier c
   set final_price = o.final_price
  from offer o
 where o.result_set_id = c.result_set_id
   and o.id = c.offer_id;

alter table offer_carrier alter column final_price set not null;

create index offer_carrier_keyset_idx
    on offer_carrier (result_set_id, carrier_code, final_price, offer_id);
