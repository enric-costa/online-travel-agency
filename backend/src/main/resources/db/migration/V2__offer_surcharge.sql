-- Fuel surcharge of an offer, in the offer currency. It is the surcharge already included in
-- final_price, kept so a stored offer can be read back with its price breakdown.
-- Rows written before this migration have no surcharge, so they default to 0 and read back as
-- offers without a surcharge. The column is never negative.
alter table offer add column surcharge numeric(12, 2) not null default 0 check (surcharge >= 0);
