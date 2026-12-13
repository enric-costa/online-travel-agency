-- EXPLAIN (ANALYZE, BUFFERS) of the page queries of PostgresResultStore.filteredPageSql, on the
-- largest ready result set. Run through psql by perf/run.sh:
--   psql -U ota -d ota -v ON_ERROR_STOP=1 -f - < perf/sql/explain.sql
-- Each statement has the text of one shape of filteredPageSql with the placeholders replaced by
-- literals (a custom plan, as the first executions of the JDBC statement get). The row limit is the
-- page size plus one. Columns are those of OfferRowMapper.SELECT_COLUMNS.

\set QUIET on
\pset pager off
\timing on

-- The largest ready set, a position at its middle and a price bound at three quarters of it.
select id as big_id, offer_count as big_count, offer_count / 2 as big_half, offer_count * 3 / 4 as big_q3
  from result_set
 where status = 'ready' and offer_count > 0
 order by offer_count desc
 limit 1
\gset

select final_price as pos_price, id as pos_id
  from offer where result_set_id = :'big_id' order by final_price, id offset :big_half limit 1
\gset

select final_price as max_price
  from offer where result_set_id = :'big_id' order by final_price, id offset :big_q3 limit 1
\gset

select (array_agg(carrier_code order by n desc, carrier_code))[1] as carrier1,
       coalesce((array_agg(carrier_code order by n desc, carrier_code))[2],
                (array_agg(carrier_code order by n desc, carrier_code))[1]) as carrier2
  from (select carrier_code, count(*) as n from offer_carrier
         where result_set_id = :'big_id' group by carrier_code) c
\gset

\echo PERF_SET id=:big_id offers=:big_count position=:pos_price/:pos_id max_price=:max_price carriers=:carrier1,:carrier2

\echo
\echo === Key lookup (newest ready set of a search key)
explain (analyze, buffers)
select id from result_set
 where status = 'ready' and search_date = date '2026-12-12' and origin = 'LHR' and destination = 'MAD'
 order by created_at desc limit 1;

\echo
\echo === First Page (no filter, no position)
explain (analyze, buffers)
select id, final_price, base_price, currency, markup_percent, provider, provider_offer_id, segments
  from offer where result_set_id = :'big_id'
 order by final_price, id limit 51;

\echo
\echo === Keyset Page forward (position, no filter)
explain (analyze, buffers)
select id, final_price, base_price, currency, markup_percent, provider, provider_offer_id, segments
  from offer where result_set_id = :'big_id' and (final_price, id) > (:'pos_price'::numeric, :'pos_id')
 order by final_price, id limit 51;

\echo
\echo === Filtered keyset Page: max price, forward from the first Page
explain (analyze, buffers)
select id, final_price, base_price, currency, markup_percent, provider, provider_offer_id, segments
  from offer where result_set_id = :'big_id' and final_price <= :'max_price'::numeric
 order by final_price, id limit 51;

\echo
\echo === Filtered keyset Page: max price, forward from a position
explain (analyze, buffers)
select id, final_price, base_price, currency, markup_percent, provider, provider_offer_id, segments
  from offer where result_set_id = :'big_id' and final_price <= :'max_price'::numeric
   and (final_price, id) > (:'pos_price'::numeric, :'pos_id')
 order by final_price, id limit 51;

\echo
\echo === Filtered keyset Page: max price, backward from a position
explain (analyze, buffers)
select id, final_price, base_price, currency, markup_percent, provider, provider_offer_id, segments
  from offer where result_set_id = :'big_id' and final_price <= :'max_price'::numeric
   and (final_price, id) < (:'pos_price'::numeric, :'pos_id')
 order by final_price desc, id desc limit 51;

\echo
\echo === Filtered keyset Page: one carrier and max price, forward from a position
explain (analyze, buffers)
select o.id, o.final_price, o.base_price, o.currency, o.markup_percent, o.provider, o.provider_offer_id, o.segments
  from (select final_price, offer_id from offer_carrier
         where result_set_id = :'big_id' and carrier_code = :'carrier1' and final_price <= :'max_price'::numeric
           and (final_price, offer_id) > (:'pos_price'::numeric, :'pos_id')
         order by final_price, offer_id limit 51) c
  join offer o on o.result_set_id = :'big_id' and o.id = c.offer_id
 order by c.final_price, c.offer_id;

\echo
\echo === Filtered keyset Page: two carriers and max price, forward from a position
explain (analyze, buffers)
select o.id, o.final_price, o.base_price, o.currency, o.markup_percent, o.provider, o.provider_offer_id, o.segments
  from (select final_price, offer_id from (
          (select final_price, offer_id from offer_carrier
            where result_set_id = :'big_id' and carrier_code = :'carrier1' and final_price <= :'max_price'::numeric
              and (final_price, offer_id) > (:'pos_price'::numeric, :'pos_id')
            order by final_price, offer_id limit 51)
          union
          (select final_price, offer_id from offer_carrier
            where result_set_id = :'big_id' and carrier_code = :'carrier2' and final_price <= :'max_price'::numeric
              and (final_price, offer_id) > (:'pos_price'::numeric, :'pos_id')
            order by final_price, offer_id limit 51)) u
         order by final_price, offer_id limit 51) c
  join offer o on o.result_set_id = :'big_id' and o.id = c.offer_id
 order by c.final_price, c.offer_id;
