package com.ota.infrastructure.store;

import static org.assertj.core.api.Assertions.assertThat;

import com.ota.domain.AggregatedResult;
import com.ota.domain.CachedFlightSearch;
import com.ota.domain.FlightSearch;
import com.ota.domain.FlightSearcher;
import com.ota.domain.FlightSegment;
import com.ota.domain.Markup;
import com.ota.domain.Money;
import com.ota.domain.OfferFilter;
import com.ota.domain.PricedItinerary;
import com.ota.domain.ProviderId;
import com.ota.domain.ProviderOffer;
import com.ota.domain.ProviderOutcome;
import com.ota.domain.ReadySetRef;
import com.ota.domain.ResultSetWriter;
import com.ota.domain.ResultTtl;
import com.ota.domain.SearchKey;
import com.ota.domain.SearchPage;
import com.ota.domain.StoredOfferIntake;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Spec 016 adapter examples against a real Postgres: a Total_Failure leaves nothing behind, staging is empty
 * once a set is ready, and the cleanup removes an abandoned building set with its staging rows
 * (requirements 5.5, 6.4, 6.5, 6.6, 12.3).
 */
@Testcontainers
class StreamingStoreAdapterTest {

    private static final SearchKey KEY = new SearchKey(LocalDate.of(2030, 1, 1), "MAD", "BCN");
    private static final FlightSearch REQUEST = new FlightSearch("MAD", "BCN", LocalDate.of(2030, 1, 1));
    private static final Instant T0 = Instant.parse("2030-01-01T10:00:00Z");
    private static final ResultTtl TTL = new ResultTtl(Duration.ofMinutes(5), Duration.ofSeconds(30));

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    private static JdbcClient jdbc;
    private static PostgresResultStore store;

    @BeforeAll
    static void migrate() {
        Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .load()
                .migrate();
        DataSource dataSource =
                new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        jdbc = JdbcClient.create(dataSource);
        // A chunk of 2 makes every Provider flush to staging before the set completes.
        store = new PostgresResultStore(dataSource, 2);
    }

    @BeforeEach
    void emptyStore() {
        jdbc.sql("delete from result_set").update();
    }

    @Test
    void aTotalFailureAfterStagingLeavesNoSetAndNoStagingRows() {
        FlightSearcher failing = new StreamingSearcher(false, ProviderOutcome.Status.FAILED);
        CachedFlightSearch cached = cached(failing);

        SearchPage page = cached.firstPage(REQUEST, OfferFilter.NONE);

        assertThat(page.offers()).isEmpty();
        assertThat(page.outcomes()).extracting(ProviderOutcome::status).containsOnly(ProviderOutcome.Status.FAILED);
        assertThat(count("result_set")).isZero();
        assertThat(count("offer_staging")).isZero();
        assertThat(count("offer")).isZero();
    }

    @Test
    void stagingIsEmptyOnceTheSetIsReady() {
        CachedFlightSearch cached = cached(new StreamingSearcher(true, ProviderOutcome.Status.SUCCESS));

        SearchPage page = cached.firstPage(REQUEST, OfferFilter.NONE);

        assertThat(page.offers()).isNotEmpty();
        assertThat(jdbc.sql("select count(*) from result_set where status = 'ready'").query(Long.class).single())
                .isEqualTo(1);
        assertThat(count("offer")).isEqualTo(5);
        assertThat(count("offer_staging")).isZero();
    }

    @Test
    void anAbandonedBuildingSetAndItsStagingRowsAreRemovedByDeleteExpired() {
        ResultSetWriter writer = store.begin(KEY, T0);
        StoredOfferIntake intake = writer.open(ProviderId.ALPHA);
        offers(ProviderId.ALPHA, 5).forEach(intake::accept);
        // Neither commit nor complete: the process died while the set was building.
        assertThat(count("offer_staging")).as("chunks of 2 reached staging").isPositive();
        assertThat(store.findReady(KEY, T0.plusSeconds(1))).isEmpty();

        int deleted = store.deleteExpired(T0.plus(Duration.ofHours(1)));

        assertThat(deleted).isEqualTo(1);
        assertThat(count("result_set")).isZero();
        assertThat(count("offer_staging")).isZero();
    }

    @Test
    void abortRemovesTheBuildingSetAndItsStagingRows() {
        ResultSetWriter writer = store.begin(KEY, T0);
        StoredOfferIntake intake = writer.open(ProviderId.BETA);
        offers(ProviderId.BETA, 3).forEach(intake::accept);
        intake.commit();

        writer.abort();

        assertThat(count("result_set")).isZero();
        assertThat(count("offer_staging")).isZero();
    }

    private CachedFlightSearch cached(FlightSearcher searcher) {
        return new CachedFlightSearch(searcher, store, TTL, 25, Clock.fixed(T0, ZoneOffset.UTC));
    }

    private static long count(String table) {
        return jdbc.sql("select count(*) from " + table).query(Long.class).single();
    }

    private static List<PricedItinerary> offers(ProviderId provider, int count) {
        Markup markup = new Markup(BigDecimal.TEN);
        return IntStream.range(0, count).mapToObj(i -> {
            Instant departure = T0.plus(Duration.ofHours(24));
            FlightSegment segment = new FlightSegment("AA", "Carrier AA", "AA" + (100 + i), "MAD", "BCN",
                    departure, departure.plus(Duration.ofHours(2)));
            Money base = new Money(BigDecimal.valueOf(10_000L + i, 2), "EUR");
            String id = provider.name() + "-" + i;
            return new PricedItinerary(id, new ProviderOffer(provider, "offer-" + id, List.of(segment), base),
                    base, markup.percent(), markup.applyTo(base));
        }).toList();
    }

    /**
     * Streams offers of every Provider into the writer, as the engine does, and reports one outcome per
     * Provider with the given status. With {@code commit == false} the intakes are discarded, as for failed
     * Providers.
     */
    private static final class StreamingSearcher implements FlightSearcher {

        private final boolean commit;
        private final ProviderOutcome.Status status;

        StreamingSearcher(boolean commit, ProviderOutcome.Status status) {
            this.commit = commit;
            this.status = status;
        }

        @Override
        public AggregatedResult search(FlightSearch search) {
            throw new UnsupportedOperationException("the streaming path is expected");
        }

        @Override
        public List<ProviderOutcome> searchInto(FlightSearch search, ResultSetWriter writer) {
            return Stream.of(ProviderId.values()).map(provider -> {
                StoredOfferIntake intake = writer.open(provider);
                offers(provider, provider == ProviderId.ALPHA ? 3 : 1).forEach(intake::accept);
                if (commit) {
                    intake.commit();
                } else {
                    intake.discard();
                }
                return new ProviderOutcome(provider, status, Duration.ofMillis(5));
            }).toList();
        }
    }
}
