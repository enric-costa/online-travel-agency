package com.ota.infrastructure.store;

import static org.assertj.core.api.Assertions.assertThat;

import com.ota.domain.ProviderId;
import com.ota.domain.ProviderOutcome;
import com.ota.domain.ResultSet;
import com.ota.domain.SearchKey;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Random;
import java.util.stream.LongStream;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Property 5 of spec 015 against a real Postgres. */
@Testcontainers
class PostgresResultStoreStaleEligibilityPropertyTest {

    private static final int CASES = 150;
    private static final SearchKey KEY = new SearchKey(LocalDate.of(2030, 1, 1), "MAD", "BCN");
    private static final Instant T0 = Instant.parse("2030-01-01T10:00:00Z");
    private static final List<ProviderOutcome> OUTCOMES = List.of(
            new ProviderOutcome(ProviderId.ALPHA, ProviderOutcome.Status.SUCCESS, Duration.ofMillis(10)));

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
     * <b>Validates: Requirements 4.2, 4.6, 4.8, 5.3</b>
     */
    @DisplayName("Feature: 015_cache_stampede_and_stale_policy, Property 5: Stale eligibility follows the window")
    @ParameterizedTest(name = "Feature: 015_cache_stampede_and_stale_policy, Property 5: Stale eligibility "
            + "follows the window [seed={0}]")
    @MethodSource("seeds")
    void staleEligibilityFollowsTheWindow(long seed) {
        Random random = new Random(seed);
        Duration window = Duration.ofMillis(seed % 10 == 0 ? 0 : random.nextInt(900_000));
        Instant now = T0.plusMillis(random.nextInt(1_000_000));
        // Offsets from now that sit on and around the stale boundaries, plus a random one.
        List<Duration> offsets = List.of(
                Duration.ZERO, Duration.ofMillis(1), Duration.ofMillis(-1),
                window.negated(), window.negated().plusMillis(1), window.negated().minusMillis(1),
                Duration.ofMillis(random.nextInt(2_000_000) - 1_000_000));

        offsets.forEach(offset -> {
            jdbc.sql("delete from result_set").update();
            Instant expiry = now.plus(offset);
            store.save(new ResultSet(KEY, List.of(), OUTCOMES, expiry.minus(Duration.ofHours(1)), expiry));

            boolean expected = !expiry.isAfter(now) && expiry.isAfter(now.minus(window));
            assertThat(store.findStale(KEY, now, window).isPresent())
                    .as("expiry %s, now %s, window %s (seed %d)", expiry, now, window, seed)
                    .isEqualTo(expected);
            if (expected) {
                assertThat(store.findReady(KEY, now)).as("a stale set is not ready (seed %d)", seed).isEmpty();
            }
            if (expiry.isAfter(now)) {
                assertThat(store.findStale(KEY, now, window)).as("within TTL (seed %d)", seed).isEmpty();
            }
        });
    }
}
