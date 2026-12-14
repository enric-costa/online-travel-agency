package com.ota.infrastructure.store;

import java.sql.Array;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import com.ota.domain.PricedItinerary;
import com.ota.domain.ProviderId;
import com.ota.domain.ProviderOutcome;
import com.ota.domain.ReadySetRef;
import com.ota.domain.ResultSetWriter;
import com.ota.domain.StoredOfferIntake;

/**
 * Streaming write of one result set. Each Provider's intake buffers up to {@code chunkSize} rows and
 * writes them to {@code offer_staging} in one transaction per chunk. {@link #complete} then keeps the
 * cheapest row per itinerary of the Providers that succeeded (Cheapest_Rule order: base price, provider
 * rank, arrival sequence), fills {@code offer} and {@code offer_carrier}, stores the provider statuses on the set,
 * marks the set ready and empties the staging, all in one transaction. {@link #abort} deletes the set.
 */
final class PostgresResultSetWriter implements ResultSetWriter {

    private static final Logger LOG = Logger.getLogger(PostgresResultSetWriter.class.getName());

    private static final String DEDUPLICATED = """
            select distinct on (id) result_set_id, id, final_price, base_price, currency, markup_percent,
                   provider, provider_offer_id, segments, carriers
              from offer_staging
             where result_set_id = ? and provider = any (?)
             order by id, base_price, provider_rank, seq""";

    private final UUID setId;
    private final int chunkSize;
    private final JdbcTemplate template;
    private final TransactionTemplate transactions;
    private final OfferRowMapper rows;

    PostgresResultSetWriter(
            UUID setId, int chunkSize, JdbcTemplate template,
            TransactionTemplate transactions, OfferRowMapper rows) {
        if (chunkSize < 1) {
            throw new IllegalArgumentException("chunkSize must be at least 1 but was " + chunkSize);
        }
        this.setId = setId;
        this.chunkSize = chunkSize;
        this.template = template;
        this.transactions = transactions;
        this.rows = rows;
    }

    @Override
    public StoredOfferIntake open(ProviderId provider) {
        return new Intake(provider);
    }

    @Override
    public ReadySetRef complete(List<ProviderOutcome> outcomes, Instant createdAt, Instant expiresAt) {
        Set<ProviderId> succeeded = outcomes.stream()
                .filter(o -> o.status() == ProviderOutcome.Status.SUCCESS)
                .map(ProviderOutcome::provider)
                .collect(java.util.stream.Collectors.toSet());
        return complete(succeeded, outcomes, createdAt, expiresAt);
    }

    /** Same as {@link #complete(List, Instant, Instant)} with the Providers to read named explicitly. */
    ReadySetRef complete(
            Collection<ProviderId> providers, List<ProviderOutcome> outcomes, Instant createdAt, Instant expiresAt) {
        String[] names = providers.stream().map(ProviderId::name).distinct().toArray(String[]::new);
        boolean partial = isPartial(outcomes);
        long[] ms = new long[3];
        int count = transactions.execute(status -> {
            long t0 = System.nanoTime();
            // One statement, one deduplication: the winners are computed once (one sort of the staging rows)
            // and feed both tables. The carrier rows reference offer rows inserted by the same statement,
            // which the foreign key accepts because it is checked when the statement ends.
            template.update("with winner as materialized (" + DEDUPLICATED + "), "
                    + "inserted_offer as (insert into offer (result_set_id, id, final_price, base_price, currency, "
                    + "markup_percent, provider, provider_offer_id, segments) "
                    + "select result_set_id, id, final_price, base_price, currency, markup_percent, "
                    + "provider, provider_offer_id, segments from winner) "
                    + "insert into offer_carrier (result_set_id, offer_id, carrier_code, final_price) "
                    + "select w.result_set_id, w.id, c.code, w.final_price from winner w "
                    + "cross join lateral unnest(w.carriers) as c(code)",
                    ps -> bindSetAndProviders(ps, names));
            long t1 = System.nanoTime();
            ms[0] = millis(t1 - t0);
            int offers = template.queryForObject(
                    "select count(*) from offer where result_set_id = ?", Integer.class, setId);
            template.update("update result_set set status = 'ready', offer_count = ?, partial = ?, "
                    + "created_at = ?, expires_at = ?, provider_statuses = ?::jsonb where id = ?",
                    offers, partial, utc(createdAt), utc(expiresAt), statusesJson(outcomes), setId);
            long t3 = System.nanoTime();
            ms[1] = millis(t3 - t1);
            template.update("delete from offer_staging where result_set_id = ?", setId);
            ms[2] = millis(System.nanoTime() - t3);
            return offers;
        });
        LOG.log(Level.INFO, "Ready set %s dedup_insert_ms=%d status_ms=%d staging_delete_ms=%d"
                .formatted(setId, ms[0], ms[1], ms[2]));
        return new ReadySetRef(setId, outcomes, count, expiresAt);
    }

    @Override
    public void abort() {
        template.update("delete from result_set where id = ?", setId);
    }

    private void bindSetAndProviders(java.sql.PreparedStatement ps, String[] names) throws java.sql.SQLException {
        ps.setObject(1, setId);
        ps.setArray(2, ps.getConnection().createArrayOf("text", names));
    }

    private static long millis(long nanos) {
        return nanos / 1_000_000L;
    }

    /** The provider statuses as the JSON array kept in {@code result_set.provider_statuses}. */
    private static String statusesJson(List<ProviderOutcome> outcomes) {
        return outcomes.stream()
                .map(o -> "{\"provider\":\"%s\",\"status\":\"%s\",\"elapsedMs\":%d}"
                        .formatted(o.provider().name(), o.status().name(), o.elapsed().toMillis()))
                .collect(java.util.stream.Collectors.joining(",", "[", "]"));
    }

    private static boolean isPartial(List<ProviderOutcome> outcomes) {
        boolean anySuccess = outcomes.stream().anyMatch(o -> o.status() == ProviderOutcome.Status.SUCCESS);
        boolean anyNotSuccess = outcomes.stream().anyMatch(o -> o.status() != ProviderOutcome.Status.SUCCESS);
        return anySuccess && anyNotSuccess;
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }

    /** Buffers the offers of one Provider and writes them in chunks. Used by one thread. */
    private final class Intake implements StoredOfferIntake {

        private final ProviderId provider;
        private final List<PricedItinerary> buffer = new ArrayList<>();
        private long seq;

        Intake(ProviderId provider) {
            this.provider = provider;
        }

        @Override
        public void accept(PricedItinerary offer) {
            buffer.add(offer);
            if (buffer.size() >= chunkSize) {
                flush();
            }
        }

        @Override
        public void commit() {
            flush();
        }

        @Override
        public void discard() {
            buffer.clear();
            // A timed-out Provider is discarded by the thread that was cancelled, so its interrupt flag is
            // set and would make the JDBC connect or the pool wait fail. Clear it for the delete, then restore.
            boolean interrupted = Thread.interrupted();
            try {
                template.update("delete from offer_staging where result_set_id = ? and provider = ?",
                        setId, provider.name());
            } catch (RuntimeException e) {
                // The ready statement reads only Providers that succeeded, so leftover rows are harmless.
                LOG.log(Level.WARNING, "could not remove the staging rows of " + provider + " in set " + setId, e);
            } finally {
                if (interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
        }

        private void flush() {
            if (buffer.isEmpty()) {
                return;
            }
            List<PricedItinerary> chunk = List.copyOf(buffer);
            buffer.clear();
            long first = seq;
            int[] position = {0};
            seq += chunk.size();
            transactions.executeWithoutResult(status -> template.batchUpdate("""
                            insert into offer_staging
                                (result_set_id, provider, provider_rank, seq, id, final_price, base_price,
                                 currency, markup_percent, provider_offer_id, segments, carriers)
                            values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?)""",
                    chunk,
                    chunk.size(),
                    (ps, o) -> {
                        ps.setObject(1, setId);
                        ps.setString(2, provider.name());
                        ps.setShort(3, (short) provider.ordinal());
                        ps.setLong(4, first + position[0]++);
                        ps.setString(5, o.itineraryId());
                        ps.setBigDecimal(6, o.finalPrice().amount());
                        ps.setBigDecimal(7, o.basePrice().amount());
                        ps.setString(8, o.finalPrice().currency());
                        ps.setBigDecimal(9, o.markupPercent());
                        ps.setString(10, o.offer().offerId());
                        ps.setString(11, rows.segmentsJson(o.offer().segments()));
                        Array carriers = ps.getConnection().createArrayOf("text", rows.carriersOf(o).toArray());
                        ps.setArray(12, carriers);
                    }));
        }
    }
}
