package com.ota.infrastructure.store;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.OptionalInt;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import com.ota.domain.FlightProvider;
import com.ota.domain.FlightSearch;
import com.ota.domain.FlightSegment;
import com.ota.domain.Markup;
import com.ota.domain.Money;
import com.ota.domain.ProviderCommunicationException;
import com.ota.domain.ProviderId;
import com.ota.domain.ProviderOffer;
import com.ota.domain.ProviderOutcome;
import com.ota.domain.ReadySetRef;
import com.ota.domain.ResultSetWriter;
import com.ota.domain.SearchFlights;
import com.ota.domain.SearchKey;
import com.ota.domain.TestValidators;

/**
 * Spec 016, requirements 10.1 and 10.2: a Provider past the shared deadline is cancelled, reported
 * {@code TIMED_OUT} and its staging rows are removed, while the Provider that finished is stored.
 *
 * <p><b>Validates: Requirements 10.1, 10.2</b>
 */
@Testcontainers
class ProviderTimeoutStagingTest {

    private static final FlightSearch SEARCH = new FlightSearch("BCN", "LHR", LocalDate.of(2030, 1, 15));
    private static final SearchKey KEY = new SearchKey(SEARCH.date(), SEARCH.origin(), SEARCH.destination());
    private static final Instant NOW = Instant.parse("2030-01-01T00:00:00Z");
    private static final int CHUNK_SIZE = 2;

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    private static DriverManagerDataSource dataSource;
    private static JdbcClient jdbc;

    @BeforeAll
    static void migrate() {
        Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .load()
                .migrate();
        dataSource = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        jdbc = JdbcClient.create(dataSource);
    }

    @Test
    @DisplayName("a Provider past the deadline is TIMED_OUT with its staging rows removed")
    void timedOutProviderLeavesNoStagingRows() throws Exception {
        PostgresResultStore store = new PostgresResultStore(dataSource, CHUNK_SIZE);
        ResultSetWriter writer = store.begin(KEY, NOW);
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            SearchFlights engine = new SearchFlights(
                    List.of(finishing(ProviderId.ALPHA, 3), blockedAfterStaging(ProviderId.BETA, 5)),
                    executor, Duration.ofSeconds(2), new Markup(BigDecimal.ZERO), TestValidators.acceptAll());

            List<ProviderOutcome> outcomes = engine.searchInto(SEARCH, writer);

            assertThat(outcomes.stream().map(ProviderOutcome::status).toList())
                    .containsExactly(ProviderOutcome.Status.SUCCESS, ProviderOutcome.Status.TIMED_OUT);
            awaitNoStagingRows(ProviderId.BETA);
            assertThat(stagingRows(ProviderId.BETA)).as("rows of the timed-out Provider").isZero();
            assertThat(stagingRows(ProviderId.ALPHA)).as("rows of the finished Provider stay until ready").isEqualTo(3);

            ReadySetRef ready = writer.complete(outcomes, NOW, NOW.plusSeconds(300));

            assertThat(ready.offerCount()).isEqualTo(3);
            assertThat(jdbc.sql("select count(*) from offer where provider = 'BETA'").query(Long.class).single())
                    .isZero();
            assertThat(jdbc.sql("select count(*) from offer_staging").query(Long.class).single()).isZero();
        }
    }

    private static long stagingRows(ProviderId provider) {
        return jdbc.sql("select count(*) from offer_staging where provider = ?")
                .param(provider.name()).query(Long.class).single();
    }

    /** The discard of a timed-out Provider runs on its own thread, so give it a moment. */
    private static void awaitNoStagingRows(ProviderId provider) throws InterruptedException {
        long end = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (stagingRows(provider) > 0 && System.nanoTime() < end) {
            Thread.sleep(20);
        }
    }

    private static FlightProvider finishing(ProviderId id, int count) {
        return new TestProvider(id, count, false);
    }

    /** Streams {@code count} offers (several Chunks reach the staging), then blocks until interrupted. */
    private static FlightProvider blockedAfterStaging(ProviderId id, int count) {
        return new TestProvider(id, count, true);
    }

    private record TestProvider(ProviderId id, int count, boolean block) implements FlightProvider {

        @Override
        public List<ProviderOffer> search(FlightSearch search) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void stream(FlightSearch search, Consumer<ProviderOffer> sink) {
            IntStream.range(0, count).mapToObj(n -> offer(id, n)).forEach(sink);
            if (block) {
                try {
                    Thread.sleep(Duration.ofSeconds(60));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new ProviderCommunicationException(id, OptionalInt.empty(), "interrupted", e);
                }
            }
        }
    }

    private static ProviderOffer offer(ProviderId id, int n) {
        return new ProviderOffer(id, id + "-" + n, List.of(new FlightSegment(
                "IB", "Iberia", "IB" + (100 + id.ordinal() * 10 + n), "BCN", "LHR",
                Instant.parse("2030-01-15T08:00:00Z"), Instant.parse("2030-01-15T10:00:00Z"))),
                new Money(BigDecimal.valueOf(100 + n + id.ordinal() * 50), "EUR"));
    }
}
