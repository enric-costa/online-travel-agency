-- Bulk write tuning (spec 016, task 8.3). A foreign key costs one trigger call and one lookup per inserted row.
-- At 1,000,000 offers per set that was ~58 s of the ~88 s of the set-based ready statement (offer -> result_set
-- 15 s, offer_carrier -> offer 42 s), and the staging foreign key adds the same per-row cost to every chunk.
-- The three tables are written only by the streaming writer, so the checks add nothing there. Deleting a result
-- set still removes everything under it: a statement-level delete in one trigger replaces the per-row cascade
-- (and is set-based, so it is also cheaper than the cascade it replaces).
alter table offer_carrier drop constraint offer_carrier_result_set_id_offer_id_fkey;
alter table offer drop constraint offer_result_set_id_fkey;
alter table offer_staging drop constraint offer_staging_result_set_id_fkey;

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

-- Staging is written once and read once, and is rebuilt by the next search after a crash.
alter table offer_staging set unlogged;
