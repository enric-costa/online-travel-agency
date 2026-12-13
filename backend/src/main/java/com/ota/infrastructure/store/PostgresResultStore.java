package com.ota.infrastructure.store;

import com.ota.domain.Direction;
import com.ota.domain.PricedItinerary;
import com.ota.domain.ProviderId;
import com.ota.domain.ProviderOutcome;
import com.ota.domain.ReadySetRef;
import com.ota.domain.ResultSet;
import com.ota.domain.ResultStore;
import com.ota.domain.SearchKey;
import com.ota.domain.SortPosition;
import com.ota.domain.StoredPage;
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
import java.util.stream.IntStream;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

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
    public StoredPage readPage(ReadySetRef set, Direction direction, Optional<SortPosition> from, int limit) {
        if (limit <= 0) {
            throw new IllegalArgumentException("limit must be positive but was " + limit);
        }
        boolean forward = direction == Direction.FORWARD;
        if (!forward && from.isEmpty()) {
            throw new IllegalArgumentException("a backward read requires a position");
        }
        JdbcClient.StatementSpec statement = jdbc.sql(pageSql(forward, from.isPresent()));
        statement = statement.param(set.id());
        if (from.isPresent()) {
            statement = statement.param(from.get().price()).param(from.get().itineraryId());
        }
        List<PricedItinerary> read = statement.param(limit + 1).query((rs, n) -> rows.fromRow(rs)).list();
        boolean hasMore = read.size() > limit;
        List<PricedItinerary> page = new ArrayList<>(read.subList(0, Math.min(read.size(), limit)));
        if (!forward) {
            Collections.reverse(page);
        }
        return new StoredPage(page, hasMore);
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

    @Override
    public UUID save(ResultSet set) {
        UUID id = UUID.randomUUID();
        try {
            insertBuilding(id, set);
            List<PricedItinerary> offers = set.offers();
            IntStream.range(0, (offers.size() + CHUNK_SIZE - 1) / CHUNK_SIZE)
                    .mapToObj(i -> offers.subList(i * CHUNK_SIZE, Math.min(offers.size(), (i + 1) * CHUNK_SIZE)))
                    .forEach(chunk -> transactions.executeWithoutResult(status -> insertChunk(id, chunk)));
            transactions.executeWithoutResult(status -> {
                insertOutcomes(id, set.outcomes());
                markReady(id, offers.size());
            });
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
                             provider, provider_offer_id, segments)
                        values (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb)""",
                chunk,
                chunk.size(),
                (ps, o) -> {
                    ps.setObject(1, id);
                    ps.setString(2, o.itineraryId());
                    ps.setBigDecimal(3, o.finalPrice().amount());
                    ps.setBigDecimal(4, o.basePrice().amount());
                    ps.setString(5, o.finalPrice().currency());
                    ps.setBigDecimal(6, o.markupPercent());
                    ps.setString(7, o.offer().provider().name());
                    ps.setString(8, o.offer().offerId());
                    ps.setString(9, rows.segmentsJson(o.offer().segments()));
                });
        List<String[]> carriers = chunk.stream()
                .flatMap(o -> rows.carriersOf(o).stream().map(c -> new String[] {o.itineraryId(), c}))
                .toList();
        template.batchUpdate(
                "insert into offer_carrier (result_set_id, offer_id, carrier_code) values (?, ?, ?)",
                carriers,
                carriers.size(),
                (ps, c) -> {
                    ps.setObject(1, id);
                    ps.setString(2, c[0]);
                    ps.setString(3, c[1]);
                });
    }

    private void insertOutcomes(UUID id, List<ProviderOutcome> outcomes) {
        template.batchUpdate(
                "insert into provider_status (result_set_id, provider, status, elapsed_ms) values (?, ?, ?, ?)",
                outcomes,
                outcomes.size(),
                (ps, o) -> {
                    ps.setObject(1, id);
                    ps.setString(2, o.provider().name());
                    ps.setString(3, o.status().name());
                    ps.setLong(4, o.elapsed().toMillis());
                });
    }

    private void markReady(UUID id, int offerCount) {
        jdbc.sql("update result_set set status = 'ready', offer_count = ? where id = ?")
                .param(offerCount)
                .param(id)
                .update();
    }

    private List<ProviderOutcome> outcomesOf(UUID id) {
        return jdbc.sql("select provider, status, elapsed_ms from provider_status "
                        + "where result_set_id = ? order by provider")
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
