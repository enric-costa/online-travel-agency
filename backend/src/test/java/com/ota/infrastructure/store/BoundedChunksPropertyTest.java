package com.ota.infrastructure.store;

import static org.assertj.core.api.Assertions.assertThat;

import com.ota.domain.FlightSegment;
import com.ota.domain.Markup;
import com.ota.domain.Money;
import com.ota.domain.PricedItinerary;
import com.ota.domain.ProviderId;
import com.ota.domain.ProviderOffer;
import com.ota.domain.ResultSetWriter;
import com.ota.domain.SearchKey;
import com.ota.domain.StoredOfferIntake;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import java.util.stream.Stream;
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

/**
 * Feature: 016_performance_tuning_and_validation, Property 3: the Postgres writer never issues a staging
 * insert of more than Chunk_Size rows, and the rows written equal the offers accepted. A recording data
 * source wraps the connections and notes the size of every executed batch of staging inserts.
 */
@Testcontainers
class BoundedChunksPropertyTest {

    private static final int CASES = 100;
    private static final SearchKey KEY = new SearchKey(LocalDate.of(2030, 1, 1), "MAD", "BCN");
    private static final Instant T0 = Instant.parse("2030-01-01T10:00:00Z");
    private static final Markup MARKUP = new Markup(BigDecimal.TEN);

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    private static DataSource plain;
    private static JdbcClient jdbc;

    @BeforeAll
    static void migrate() {
        Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .load()
                .migrate();
        plain = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        jdbc = JdbcClient.create(plain);
    }

    @BeforeEach
    void emptyStore() {
        jdbc.sql("delete from result_set").update();
    }

    static LongStream seeds() {
        return LongStream.rangeClosed(1, CASES);
    }

    /**
     * <b>Validates: Requirements 5.1, 6.1</b>
     */
    @DisplayName("Feature: 016_performance_tuning_and_validation, Property 3: Chunks are bounded")
    @ParameterizedTest(name = "Feature: 016_performance_tuning_and_validation, Property 3 [seed={0}]")
    @MethodSource("seeds")
    void noWriteHoldsMoreThanChunkSizeRows(long seed) {
        Random random = new Random(seed);
        int chunkSize = 1 + random.nextInt(15);
        int offerCount = random.nextInt(120);
        List<Integer> batches = new CopyOnWriteArrayList<>();

        PostgresResultStore store = new PostgresResultStore(recording(plain, batches), chunkSize);
        ResultSetWriter writer = store.begin(KEY, T0);
        Map<ProviderId, StoredOfferIntake> intakes = new EnumMap<>(ProviderId.class);
        Stream.of(ProviderId.values()).forEach(p -> intakes.put(p, writer.open(p)));
        ProviderId[] providers = ProviderId.values();
        IntStream.range(0, offerCount).forEach(i -> {
            ProviderId provider = providers[random.nextInt(providers.length)];
            intakes.get(provider).accept(PricedItinerary.of(offer(provider, i), MARKUP));
        });
        intakes.values().forEach(StoredOfferIntake::commit);

        assertThat(batches).allSatisfy(size -> assertThat(size).isBetween(1, chunkSize));
        assertThat(batches.stream().mapToInt(Integer::intValue).sum()).isEqualTo(offerCount);
        assertThat(jdbc.sql("select count(*) from offer_staging").query(Integer.class).single())
                .isEqualTo(offerCount);
    }

    private static ProviderOffer offer(ProviderId provider, int index) {
        Instant departure = T0.plus(Duration.ofHours(24)).plusSeconds(60L * index);
        FlightSegment segment = new FlightSegment(
                "AA", "Carrier AA", "AA" + (100 + index), "MAD", "BCN", departure, departure.plus(Duration.ofHours(2)));
        return new ProviderOffer(
                provider, provider + "-" + index, List.of(segment), new Money(BigDecimal.valueOf(10_000 + index, 2), "EUR"));
    }

    /** Wraps the data source so each executed batch of staging inserts adds its row count to {@code batches}. */
    private static DataSource recording(DataSource delegate, List<Integer> batches) {
        return (DataSource) Proxy.newProxyInstance(
                DataSource.class.getClassLoader(), new Class<?>[] {DataSource.class}, (proxy, method, args) -> {
                    Object result = invoke(delegate, method, args);
                    return result instanceof Connection connection ? recordingConnection(connection, batches) : result;
                });
    }

    private static Connection recordingConnection(Connection connection, List<Integer> batches) {
        return (Connection) Proxy.newProxyInstance(
                Connection.class.getClassLoader(), new Class<?>[] {Connection.class}, (proxy, method, args) -> {
                    Object result = invoke(connection, method, args);
                    boolean prepares = method.getName().equals("prepareStatement")
                            && args != null && args[0] instanceof String sql && sql.contains("insert into offer_staging");
                    return prepares ? recordingStatement((PreparedStatement) result, batches) : result;
                });
    }

    private static PreparedStatement recordingStatement(PreparedStatement statement, List<Integer> batches) {
        int[] pending = {0};
        InvocationHandler handler = (proxy, method, args) -> {
            switch (method.getName()) {
                case "addBatch" -> pending[0]++;
                case "executeBatch", "executeLargeBatch" -> {
                    batches.add(pending[0]);
                    pending[0] = 0;
                }
                default -> { }
            }
            return invoke(statement, method, args);
        };
        return (PreparedStatement) Proxy.newProxyInstance(
                PreparedStatement.class.getClassLoader(), new Class<?>[] {PreparedStatement.class}, handler);
    }

    private static Object invoke(Object target, Method method, Object[] args) throws Throwable {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException e) {
            throw e.getCause() instanceof SQLException sql ? sql : e.getCause();
        }
    }
}
