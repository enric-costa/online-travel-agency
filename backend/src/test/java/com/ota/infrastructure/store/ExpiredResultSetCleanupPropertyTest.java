package com.ota.infrastructure.store;

import static org.assertj.core.api.Assertions.assertThat;

import com.ota.domain.FlightSegment;
import com.ota.domain.Money;
import com.ota.domain.PricedItinerary;
import com.ota.domain.ProviderId;
import com.ota.domain.ProviderOffer;
import com.ota.domain.ProviderOutcome;
import com.ota.domain.ResultSet;
import com.ota.domain.SearchKey;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.stream.LongStream;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Property 7 of spec 015 against a real Postgres, through {@link ExpiredResultSetCleanup}. */
@Testcontainers
class ExpiredResultSetCleanupPropertyTest {

    private static final int CASES = 100;
    private static final SearchKey KEY = new SearchKey(LocalDate.of(2030, 1, 1), "MAD", "BCN");
    private static final Instant T0 = Instant.parse("2030-01-01T10:00:00Z");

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
        store = new PostgresResultStore(dataSource);
    }

    @BeforeEach
    void emptyStore() {
        jdbc.sql("delete from result_set").update();
    }

    static LongStream seeds() {
        return LongStream.rangeClosed(1, CASES);
    }

    /**
     * <b>Validates: Requirements 5.1, 5.2</b>
     */
    @DisplayName("Feature: 015_cache_stampede_and_stale_policy, Property 7: Retention equals expiry plus window")
    @ParameterizedTest(name = "Feature: 015_cache_stampede_and_stale_policy, Property 7: Retention equals expiry "
            + "plus window [seed={0}]")
    @MethodSource("seeds")
    void retentionEqualsExpiryPlusWindow(long seed) {
        Random random = new Random(seed);
        Instant now = T0.plusMillis(random.nextInt(1_000_000));
        Duration window = Duration.ofMillis(seed % 10 == 0 ? 0 : random.nextInt(600_000));
        // Expiries at and around the retention boundary (now - window), and some far from it.
        Instant boundary = now.minus(window);
        List<Instant> expiries = List.of(
                boundary.minusMillis(1),
                boundary,
                boundary.plusMillis(1),
                boundary.minusMillis(random.nextInt(600_000)),
                boundary.plusMillis(random.nextInt(600_000)));
        runCase(expiries, now, window);
    }

    @Test
    void zeroWindowDeletesExactlyTheSetsExpiredAtOrBeforeNow() {
        runCase(List.of(T0.minusMillis(1), T0, T0.plusMillis(1)), T0, Duration.ZERO);
    }

    private void runCase(List<Instant> expiries, Instant now, Duration window) {
        jdbc.sql("delete from result_set").update();
        List<ResultSet> sets = expiries.stream().map(this::save).toList();
        List<Boolean> expectedDeleted = expiries.stream()
                .map(expiry -> !expiry.plus(window).isAfter(now))
                .toList();

        new ExpiredResultSetCleanup(store, Clock.fixed(now, ZoneOffset.UTC), window).run();

        long expectedRemaining = expectedDeleted.stream().filter(deleted -> !deleted).count();
        assertThat(count("result_set")).as("remaining sets, now %s window %s expiries %s", now, window, expiries)
                .isEqualTo(expectedRemaining);
        assertThat(count("offer")).as("rows of remaining sets").isEqualTo(expectedRemaining);
        assertThat(count("provider_status")).isEqualTo(expectedRemaining * ProviderId.values().length);
        for (int i = 0; i < sets.size(); i++) {
            long present = jdbc.sql("select count(*) from result_set where expires_at = ?")
                    .param(expiries.get(i).atOffset(ZoneOffset.UTC)).query(Long.class).single();
            assertThat(present > 0)
                    .as("set expiring %s kept with now %s window %s", expiries.get(i), now, window)
                    .isEqualTo(!expectedDeleted.get(i));
        }
    }

    private ResultSet save(Instant expiresAt) {
        ResultSet set = new ResultSet(KEY, List.of(offer("o-" + expiresAt.toEpochMilli())), outcomes(),
                expiresAt.minusSeconds(60), expiresAt);
        store.save(set);
        return set;
    }

    private static PricedItinerary offer(String id) {
        Instant departure = T0.plus(Duration.ofHours(24));
        FlightSegment segment = new FlightSegment("AA", "Carrier AA", "AA100", "MAD", "BCN",
                departure, departure.plus(Duration.ofHours(2)));
        Money base = new Money(BigDecimal.valueOf(10_000, 2), "EUR");
        ProviderOffer offer = new ProviderOffer(ProviderId.values()[0], "offer-" + id, List.of(segment), base);
        return new PricedItinerary(id, offer, base, BigDecimal.TEN, new Money(BigDecimal.valueOf(11_000, 2), "EUR"));
    }

    private static List<ProviderOutcome> outcomes() {
        return Stream.of(ProviderId.values())
                .map(p -> new ProviderOutcome(p, ProviderOutcome.Status.SUCCESS, Duration.ofMillis(100)))
                .collect(java.util.stream.Collectors.toCollection(ArrayList::new));
    }

    private static long count(String table) {
        return jdbc.sql("select count(*) from " + table).query(Long.class).single();
    }
}
