package com.ota.infrastructure.store;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import javax.sql.DataSource;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.ota.domain.Direction;
import com.ota.domain.OfferFilter;
import com.ota.domain.PricedItinerary;
import com.ota.domain.ProviderId;
import com.ota.domain.ProviderOutcome;
import com.ota.domain.ReadySetRef;
import com.ota.domain.ResultSet;
import com.ota.domain.ResultStore;
import com.ota.domain.SearchKey;
import com.ota.domain.SortPosition;
import com.ota.domain.StoredPage;

/**
 * Postgres implementation of {@link ResultStore}.
 *
 * <p>A set is saved as {@code building}, its rows are inserted in chunks (one transaction per
 * chunk), and only then is it marked {@code ready}. A {@code building} set is never read. If a step
 * fails the set is deleted best effort; whatever remains is removed by {@link #deleteExpired}
 * through {@code expires_at}.
 */
public class PostgresResultStore implements ResultStore {

    static final int CHUNK_SIZE = 1000;
    static final int MAX_CARRIERS = 10;

    private static final Logger LOG = Logger.getLogger(PostgresResultStore.class.getName());

    private final JdbcClient jdbc;
    private final JdbcTemplate template;
    private final TransactionTemplate transactions;
    private final OfferRowMapper rows = new OfferRowMapper();

    public PostgresResultStore(DataSource dataSource) {
        this.template = new JdbcTemplate(dataSource);
        this.jdbc = JdbcClient.create(template);
        this.transactions = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
    }

    @Override
    public Optional<ReadySetRef> findReady(SearchKey key, Instant now) {
        return jdbc.sql("""
                        select id, offer_count, expires_at from result_set
                        where search_date = ? and origin = ? and destination = ?
                          and status = 'ready' and expires_at > ?
                        order by created_at desc
                        limit 1""")
                .param(key.date())
                .param(key.origin())
                .param(key.destination())
                .param(utc(now))
                .query((rs, n) -> new ReadySetRef(
                        rs.getObject("id", UUID.class),
                        List.of(),
                        rs.getInt("offer_count"),
                        rs.getObject("expires_at", OffsetDateTime.class).toInstant()))
                .optional()
                .map(ref -> new ReadySetRef(ref.id(), outcomesOf(ref.id()), ref.offerCount(), ref.expiresAt()));
    }

    @Override
    public Optional<ReadySetRef> findStale(SearchKey key, Instant now, Duration window) {
        return jdbc.sql("""
                        select id, offer_count, expires_at from result_set
                        where search_date = ? and origin = ? and destination = ?
                          and status = 'ready' and expires_at <= ? and expires_at > ?
                        order by created_at desc
                        limit 1""")
                .param(key.date())
                .param(key.origin())
                .param(key.destination())
                .param(utc(now))
                .param(utc(now.minus(window)))
                .query((rs, n) -> new ReadySetRef(
                        rs.getObject("id", UUID.class),
                        List.of(),
                        rs.getInt("offer_count"),
                        rs.getObject("expires_at", OffsetDateTime.class).toInstant()))
                .optional()
                .map(ref -> new ReadySetRef(ref.id(), outcomesOf(ref.id()), ref.offerCount(), ref.expiresAt()));
    }

    @Override
    public Optional<ReadySetRef> findReadyById(UUID id, Instant now) {
        return jdbc.sql("""
                        select id, offer_count, expires_at from result_set
                        where id = ? and status = 'ready' and expires_at > ?""")
                .param(id)
                .param(utc(now))
                .query((rs, n) -> new ReadySetRef(
                        rs.getObject("id", UUID.class),
                        List.of(),
                        rs.getInt("offer_count"),
                        rs.getObject("expires_at", OffsetDateTime.class).toInstant()))
                .optional()
                .map(ref -> new ReadySetRef(ref.id(), outcomesOf(ref.id()), ref.offerCount(), ref.expiresAt()));
    }

    @Override
    public StoredPage readPage(ReadySetRef set, OfferFilter filter, Direction direction, Optional<SortPosition> from, int limit) {
        if (limit <= 0) {
            throw new IllegalArgumentException("limit must be positive but was " + limit);
        }
        boolean forward = direction == Direction.FORWARD;
        if (!forward && from.isEmpty()) {
            throw new IllegalArgumentException("a backward read requires a position");
        }
        List<String> carriers = List.copyOf(filter.carriers());
        if (carriers.size() > MAX_CARRIERS) {
            throw new IllegalArgumentException("at most " + MAX_CARRIERS + " carriers but was " + carriers.size());
        }
        List<Object> params = new ArrayList<>();
        String sql = filteredPageSql(forward, from.isPresent(), filter.maxPrice().isPresent(), carriers.size());
        bindPageParameters(params, set.id(), filter, carriers, from, limit + 1);
        JdbcClient.StatementSpec statement = jdbc.sql(sql);
        for (Object param : params) {
            statement = statement.param(param);
        }
        List<PricedItinerary> read = statement.query((rs, n) -> rows.fromRow(rs)).list();
        boolean hasMore = read.size() > limit;
        List<PricedItinerary> page = new ArrayList<>(read.subList(0, Math.min(read.size(), limit)));
        if (!forward) {
            Collections.reverse(page);
        }
        return new StoredPage(page, hasMore);
    }

    @Override
    public long countMatching(ReadySetRef set, OfferFilter filter) {
        if (filter.isEmpty()) {
            return set.offerCount();
        }
        List<String> carriers = List.copyOf(filter.carriers());
        if (carriers.size() > MAX_CARRIERS) {
            throw new IllegalArgumentException("at most " + MAX_CARRIERS + " carriers but was " + carriers.size());
        }
        String price = filter.maxPrice().isPresent() ? " and final_price <= ?" : "";
        List<Object> params = new ArrayList<>();
        params.add(set.id());
        String sql;
        if (carriers.isEmpty()) {
            sql = "select count(*) from offer where result_set_id = ?" + price;
        } else {
            // One row per distinct carrier of an offer: with one carrier each offer counts once, so a plain
            // count is exact. With several, an offer flown by two of them has two rows and is counted once.
            String marks = carriers.stream().map(c -> "?").collect(Collectors.joining(", "));
            String count = carriers.size() == 1 ? "count(*)" : "count(distinct offer_id)";
            sql = "select " + count + " from offer_carrier where result_set_id = ? and carrier_code in ("
                    + marks + ")" + price;
            params.addAll(carriers);
        }
        filter.maxPrice().ifPresent(params::add);
        JdbcClient.StatementSpec statement = jdbc.sql(sql);
        for (Object param : params) {
            statement = statement.param(param);
        }
        return statement.query(Long.class).single();
    }

    /**
     * The page query. Parameters, in order: the set id, then (when {@code positioned}) the price and
     * the itinerary id of the position, then the row limit. Package-private so the plan test explains
     * exactly this text.
     */
    static String pageSql(boolean forward, boolean positioned) {
        String condition = positioned ? " and (final_price, id) " + (forward ? ">" : "<") + " (?, ?)" : "";
        String order = forward ? "final_price, id" : "final_price desc, id desc";
        return "select " + OfferRowMapper.SELECT_COLUMNS
                + " from offer where result_set_id = ?" + condition + " order by " + order + " limit ?";
    }

    /**
     * The page query for a filter. The text depends only on the shape (direction, whether a position
     * and a price bound are present, and how many carriers), never on a filter value. Three shapes:
     * no carrier (keyset query on {@code offer}), one carrier (ordered scan of the carrier index
     * joined to {@code offer} by primary key) and several carriers (one bounded ordered branch per
     * carrier, {@code union}, order, limit, join). Package-private for the plan tests.
     */
    static String filteredPageSql(boolean forward, boolean positioned, boolean priceBound, int carrierCount) {
        if (carrierCount == 0) {
            String price = priceBound ? " and final_price <= ?" : "";
            String condition = positioned ? " and (final_price, id) " + (forward ? ">" : "<") + " (?, ?)" : "";
            String order = forward ? "final_price, id" : "final_price desc, id desc";
            return "select " + OfferRowMapper.SELECT_COLUMNS
                    + " from offer where result_set_id = ?" + price + condition + " order by " + order + " limit ?";
        }
        String order = forward ? "final_price, offer_id" : "final_price desc, offer_id desc";
        String branch = "select final_price, offer_id from offer_carrier where result_set_id = ? and carrier_code = ?"
                + (priceBound ? " and final_price <= ?" : "")
                + (positioned ? " and (final_price, offer_id) " + (forward ? ">" : "<") + " (?, ?)" : "")
                + " order by " + order + " limit ?";
        String candidates = carrierCount == 1
                ? branch
                : "select final_price, offer_id from ("
                        + IntStream.range(0, carrierCount).mapToObj(i -> "(" + branch + ")")
                                .collect(java.util.stream.Collectors.joining(" union "))
                        + ") u order by " + order + " limit ?";
        String columns = java.util.Arrays.stream(OfferRowMapper.SELECT_COLUMNS.split(", "))
                .map(c -> "o." + c)
                .collect(java.util.stream.Collectors.joining(", "));
        return "select " + columns + " from (" + candidates + ") c"
                + " join offer o on o.result_set_id = ? and o.id = c.offer_id"
                + " order by " + (forward ? "c.final_price, c.offer_id" : "c.final_price desc, c.offer_id desc");
    }

    /** Binds the values of {@link #filteredPageSql} in the order its placeholders appear. */
    private static void bindPageParameters(
            List<Object> params, UUID setId, OfferFilter filter, List<String> carriers,
            Optional<SortPosition> from, int rowLimit) {
        if (carriers.isEmpty()) {
            params.add(setId);
            filter.maxPrice().ifPresent(params::add);
            from.ifPresent(p -> { params.add(p.price()); params.add(p.itineraryId()); });
            params.add(rowLimit);
            return;
        }
        carriers.forEach(carrier -> {
            params.add(setId);
            params.add(carrier);
            filter.maxPrice().ifPresent(params::add);
            from.ifPresent(p -> { params.add(p.price()); params.add(p.itineraryId()); });
            params.add(rowLimit);
        });
        if (carriers.size() > 1) {
            params.add(rowLimit);
        }
        params.add(setId);
    }

    @Override
    public UUID save(ResultSet set) {
        UUID id = UUID.randomUUID();
        try {
            insertBuilding(id, set);
            List<PricedItinerary> offers = set.offers();
            IntStream.range(0, (offers.size() + CHUNK_SIZE - 1) / CHUNK_SIZE)
                    .mapToObj(i -> offers.subList(i * CHUNK_SIZE, Math.min(offers.size(), (i + 1) * CHUNK_SIZE)))
                    .forEach(chunk -> transactions.executeWithoutResult(status -> insertChunk(id, chunk)));
            transactions.executeWithoutResult(status -> markReady(id, offers.size(), set.outcomes()));
            return id;
        } catch (RuntimeException e) {
            deleteQuietly(id, e);
            throw e;
        }
    }

    /** Deletes the sets that expired at or before {@code now}, with their rows. Returns how many sets. */
    public int deleteExpired(Instant now) {
        return jdbc.sql("delete from result_set where expires_at <= ?").param(utc(now)).update();
    }

    private void insertBuilding(UUID id, ResultSet set) {
        jdbc.sql("""
                        insert into result_set
                            (id, search_date, origin, destination, status, partial, offer_count, created_at, expires_at)
                        values (?, ?, ?, ?, 'building', ?, 0, ?, ?)""")
                .param(id)
                .param(set.key().date())
                .param(set.key().origin())
                .param(set.key().destination())
                .param(set.isPartial())
                .param(utc(set.createdAt()))
                .param(utc(set.expiresAt()))
                .update();
    }

    private void insertChunk(UUID id, List<PricedItinerary> chunk) {
        template.batchUpdate("""
                        insert into offer
                            (result_set_id, id, final_price, base_price, currency, markup_percent,
                             surcharge, provider, provider_offer_id, segments)
                        values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb)""",
                chunk,
                chunk.size(),
                (ps, o) -> {
                    ps.setObject(1, id);
                    ps.setString(2, o.itineraryId());
                    ps.setBigDecimal(3, o.finalPrice().amount());
                    ps.setBigDecimal(4, o.basePrice().amount());
                    ps.setString(5, o.finalPrice().currency());
                    ps.setBigDecimal(6, o.markupPercent());
                    ps.setBigDecimal(7, o.surcharge().amount());
                    ps.setString(8, o.offer().provider().name());
                    ps.setString(9, o.offer().offerId());
                    ps.setString(10, rows.segmentsJson(o.offer().segments()));
                });
        List<Object[]> carriers = chunk.stream()
                .flatMap(o -> rows.carriersOf(o).stream()
                        .map(c -> new Object[] {o.itineraryId(), c, o.finalPrice().amount()}))
                .toList();
        template.batchUpdate(
                "insert into offer_carrier (result_set_id, offer_id, carrier_code, final_price) values (?, ?, ?, ?)",
                carriers,
                carriers.size(),
                (ps, c) -> {
                    ps.setObject(1, id);
                    ps.setString(2, (String) c[0]);
                    ps.setString(3, (String) c[1]);
                    ps.setBigDecimal(4, (java.math.BigDecimal) c[2]);
                });
    }

    /** The provider statuses as the JSON array kept in {@code result_set.provider_statuses}. */
    private static String statusesJson(List<ProviderOutcome> outcomes) {
        return outcomes.stream()
                .map(o -> "{\"provider\":\"%s\",\"status\":\"%s\",\"elapsedMs\":%d}"
                        .formatted(o.provider().name(), o.status().name(), o.elapsed().toMillis()))
                .collect(Collectors.joining(",", "[", "]"));
    }

    private void markReady(UUID id, int offerCount, List<ProviderOutcome> outcomes) {
        jdbc.sql("update result_set set status = 'ready', offer_count = ?, provider_statuses = ?::jsonb where id = ?")
                .param(offerCount)
                .param(statusesJson(outcomes))
                .param(id)
                .update();
    }

    private List<ProviderOutcome> outcomesOf(UUID id) {
        return jdbc.sql("select e ->> 'provider' as provider, e ->> 'status' as status, "
                        + "(e ->> 'elapsedMs')::bigint as elapsed_ms "
                        + "from result_set, jsonb_array_elements(provider_statuses) as e "
                        + "where id = ? order by 1")
                .param(id)
                .query((rs, n) -> new ProviderOutcome(
                        ProviderId.valueOf(rs.getString("provider")),
                        ProviderOutcome.Status.valueOf(rs.getString("status")),
                        Duration.ofMillis(rs.getLong("elapsed_ms"))))
                .list();
    }

    private void deleteQuietly(UUID id, RuntimeException cause) {
        try {
            jdbc.sql("delete from result_set where id = ?").param(id).update();
        } catch (RuntimeException cleanupFailure) {
            LOG.log(Level.WARNING, "could not remove the incomplete result set " + id
                    + "; the cleanup job will remove it after it expires", cleanupFailure);
            cause.addSuppressed(cleanupFailure);
        }
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
