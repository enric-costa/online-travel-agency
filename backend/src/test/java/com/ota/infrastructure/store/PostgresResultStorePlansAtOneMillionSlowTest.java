package com.ota.infrastructure.store;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.logging.Logger;
import java.util.stream.IntStream;

import javax.sql.DataSource;

import static org.assertj.core.api.Assertions.assertThat;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import com.ota.domain.FlightSegment;
import com.ota.domain.Markup;
import com.ota.domain.Money;
import com.ota.domain.PricedItinerary;
import com.ota.domain.ProviderId;
import com.ota.domain.ProviderOffer;
import com.ota.domain.ProviderOutcome;
import com.ota.domain.ReadySetRef;
import com.ota.domain.ResultSetWriter;
import com.ota.domain.SearchKey;
import com.ota.domain.StoredOfferIntake;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Task 8.2 of spec 016: one ready set of 1,000,000 offers written through the real
 * {@code begin} / intake / {@code complete} path. Without {@code ANALYZE}, the first read after
 * {@code complete} must already use the intended indexes, with no sort step and no sequential scan of
 * {@code offer}. Every plan and its execution time is logged. Run with {@code mvn test -Pslow}.
 *
 * <p><b>Validates: Requirements 7.1, 7.2, 7.3, 7.4, 7.5</b>
 */
@Tag("slow")
@Testcontainers
class PostgresResultStorePlansAtOneMillionSlowTest {

    private static final Logger LOG = Logger.getLogger(PostgresResultStorePlansAtOneMillionSlowTest.class.getName());

    private static final int OFFERS = 1_000_000;
    private static final int ROW_LIMIT = 51;
    private static final String KEYSET_INDEX = "offer_keyset_idx";
    private static final String CARRIER_INDEX = "offer_carrier_keyset_idx";
    private static final String PRIMARY_KEY = "offer_pkey";
    private static final List<String> CARRIERS =
            List.of("IB", "VY", "FR", "U2", "BA", "LH", "AF", "KL", "TP", "SN", "LX", "AZ");
    private static final List<String> AIRPORTS = List.of("MAD", "CDG", "FRA", "BCN");
    static final Instant T0 = Instant.parse("2030-01-01T10:00:00Z");
    private static final SearchKey KEY = new SearchKey(LocalDate.of(2030, 1, 15), "MAD", "BCN");

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    private static JdbcClient jdbc;
    private static ReadySetRef ready;
    private static BigDecimal middlePrice;
    private static BigDecimal maxPrice;
    private static final String POSITION_ID = "AA";

    @BeforeAll
    static void fillOneMillionOffersThroughTheWriter() {
        Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .load()
                .migrate();
        DataSource dataSource = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        jdbc = JdbcClient.create(dataSource);

        Random random = new Random(42);
        Markup markup = new Markup(new BigDecimal("10"));
        int[] baseCents = new int[OFFERS];
        long started = System.nanoTime();
        PostgresResultStore store = new PostgresResultStore(dataSource);
        ResultSetWriter writer = store.begin(KEY, T0);
        List<ProviderId> providers = List.of(ProviderId.values());
        int next = 0;
        for (int p = 0; p < providers.size(); p++) {
            ProviderId provider = providers.get(p);
            int share = p == providers.size() - 1 ? OFFERS - next : OFFERS / providers.size();
            StoredOfferIntake intake = writer.open(provider);
            for (int i = 0; i < share; i++, next++) {
                ProviderOffer offer = offer(random, provider, next);
                baseCents[next] = offer.price().amount().movePointRight(2).intValueExact();
                intake.accept(PricedItinerary.of(offer, markup));
            }
            intake.commit();
        }
        long staged = System.nanoTime();
        List<ProviderOutcome> outcomes = providers.stream()
                .map(p -> new ProviderOutcome(p, ProviderOutcome.Status.SUCCESS, Duration.ofMillis(5)))
                .toList();
        ready = writer.complete(outcomes, T0, T0.plus(Duration.ofHours(1)));
        long done = System.nanoTime();
        LOG.info("write of %d offers: staging %d ms, complete %d ms"
                .formatted(OFFERS, (staged - started) / 1_000_000, (done - staged) / 1_000_000));

        Arrays.sort(baseCents);
        middlePrice = finalPrice(baseCents[OFFERS / 2]);
        maxPrice = finalPrice(baseCents[OFFERS * 3 / 4]);
    }

    @DisplayName("Feature: 016_performance_tuning_and_validation, the first read after complete uses the intended "
            + "indexes with no sort and no sequential scan of offer, without ANALYZE")
    @Test
    void theFirstReadAfterCompleteHasTheIntendedPlans() {
        assertThat(ready.offerCount()).isEqualTo(OFFERS);
        assertThat(jdbc.sql("select count(*) from offer_staging").query(Integer.class).single()).isZero();
        assertThat(jdbc.sql("select reltuples from pg_class where relname = 'offer'").query(Float.class).single())
                .as("the set was not analysed before the first read").isLessThanOrEqualTo(0f);

        UUID id = ready.id();
        BigDecimal mid = middlePrice;
        String pos = POSITION_ID;
        List<Shape> shapes = List.of(
                new Shape("first Page", true, false, false, List.of(), List.of(id, ROW_LIMIT), KEYSET_INDEX),
                new Shape("keyset forward", true, true, false, List.of(),
                        List.of(id, mid, pos, ROW_LIMIT), KEYSET_INDEX),
                new Shape("keyset backward", false, true, false, List.of(),
                        List.of(id, mid, pos, ROW_LIMIT), KEYSET_INDEX),
                new Shape("max price, first", true, false, true, List.of(),
                        List.of(id, maxPrice, ROW_LIMIT), KEYSET_INDEX),
                new Shape("max price, forward", true, true, true, List.of(),
                        List.of(id, maxPrice, mid, pos, ROW_LIMIT), KEYSET_INDEX),
                new Shape("max price, backward", false, true, true, List.of(),
                        List.of(id, maxPrice, mid, pos, ROW_LIMIT), KEYSET_INDEX),
                carrierShape("one carrier, first", true, false, false, List.of("IB"), mid, pos),
                carrierShape("one carrier + max price, forward", true, true, true, List.of("IB"), mid, pos),
                carrierShape("one carrier + max price, backward", false, true, true, List.of("IB"), mid, pos),
                carrierShape("two carriers, first", true, false, false, List.of("IB", "VY"), mid, pos),
                carrierShape("two carriers + max price, forward", true, true, true, List.of("IB", "VY"), mid, pos),
                carrierShape("two carriers + max price, backward", false, true, true, List.of("IB", "VY"), mid, pos));

        List<String> failures = checkPlans("BEFORE ANALYZE", shapes);
        assertThat(failures).as("plans of the first read after complete, no ANALYZE").isEmpty();

        // Informational comparison for the record: the same shapes once the set has statistics.
        jdbc.sql("analyze offer").update();
        jdbc.sql("analyze offer_carrier").update();
        assertThat(checkPlans("AFTER ANALYZE", shapes)).as("plans after ANALYZE").isEmpty();
    }

    /**
     * Explains every shape, logs plan and time, and returns the violations: no Seq Scan on offer, the
     * expected indexes, and no Sort. The one allowed Sort is the bounded one of the several-carrier
     * shape (union of at most carriers x row limit rows), which never reads {@code offer}.
     */
    private static List<String> checkPlans(String label, List<Shape> shapes) {
        List<String> failures = new ArrayList<>();
        shapes.forEach(shape -> {
            JsonNode root = explain(shape.sql(), shape.binds());
            JsonNode plan = root.get("Plan");
            List<JsonNode> nodes = nodes(plan);
            List<String> indexes = nodes.stream().map(n -> n.path("Index Name").asString("")).toList();
            LOG.info("PLAN %s %-36s %8.2f ms  %s".formatted(label, shape.name(), root.get("Execution Time").asDouble(),
                    nodes.stream().map(PostgresResultStorePlansAtOneMillionSlowTest::describe)
                            .filter(d -> !d.isEmpty()).toList()));
            nodes.stream()
                    .filter(n -> n.get("Node Type").asString().contains("Sort"))
                    .filter(n -> shape.carriers().size() < 2
                            || n.path("Actual Rows").asLong() > (long) shape.carriers().size() * ROW_LIMIT)
                    .findFirst()
                    .ifPresent(n -> failures.add(label + " " + shape.name() + ": Sort node in\n" + plan));
            if (nodes.stream().anyMatch(n -> n.get("Node Type").asString().equals("Seq Scan")
                    && n.path("Relation Name").asString("").equals("offer"))) {
                failures.add(label + " " + shape.name() + ": Seq Scan on offer in\n" + plan);
            }
            shape.indexes().forEach(index -> {
                if (!indexes.contains(index)) {
                    failures.add(label + " " + shape.name() + ": missing index " + index + " in\n" + plan);
                }
            });
        });
        return failures;
    }

    // ---- Data ----

    static ProviderOffer offer(Random random, ProviderId provider, int n) {
        double u = random.nextDouble();
        int baseCents = (int) Math.round((60 + 1400 * Math.pow(u, 2.2)) * 100);
        double s = random.nextDouble();
        int segments = s < 0.20 ? 1 : s < 0.75 ? 2 : 3;
        List<FlightSegment> list = IntStream.range(0, segments).mapToObj(i -> {
            String carrier = CARRIERS.get((int) (CARRIERS.size() * Math.pow(random.nextDouble(), 2)));
            Instant departure = T0.plus(Duration.ofHours(24 + 6L * i)).plusSeconds(n % 3600);
            return new FlightSegment(carrier, "Carrier " + carrier, carrier + n, AIRPORTS.get(i), AIRPORTS.get(i + 1),
                    departure, departure.plus(Duration.ofHours(2)));
        }).toList();
        return new ProviderOffer(provider, provider + "-" + n, list, new Money(BigDecimal.valueOf(baseCents, 2), "EUR"));
    }

    private static BigDecimal finalPrice(int baseCents) {
        return BigDecimal.valueOf(baseCents, 2).multiply(new BigDecimal("1.10")).setScale(2, java.math.RoundingMode.HALF_UP);
    }

    // ---- Shapes ----

    private record Shape(String name, boolean forward, boolean positioned, boolean priceBound,
                         List<String> carriers, List<Object> binds, String... expected) {
        String sql() {
            return PostgresResultStore.filteredPageSql(forward, positioned, priceBound, carriers.size());
        }

        List<String> indexes() {
            return List.of(expected);
        }
    }

    /** Binds in the order of {@code PostgresResultStore.bindPageParameters}. */
    private static Shape carrierShape(String name, boolean forward, boolean positioned, boolean priceBound,
                                      List<String> carriers, BigDecimal mid, String pos) {
        List<Object> binds = new ArrayList<>();
        carriers.forEach(carrier -> {
            binds.add(ready.id());
            binds.add(carrier);
            if (priceBound) {
                binds.add(maxPrice);
            }
            if (positioned) {
                binds.add(mid);
                binds.add(pos);
            }
            binds.add(ROW_LIMIT);
        });
        if (carriers.size() > 1) {
            binds.add(ROW_LIMIT);
        }
        binds.add(ready.id());
        return new Shape(name, forward, positioned, priceBound, carriers, binds, CARRIER_INDEX, PRIMARY_KEY);
    }

    // ---- Plan helpers ----

    private static JsonNode explain(String sql, List<Object> binds) {
        JdbcClient.StatementSpec spec = jdbc.sql("explain (analyze, format json) " + sql);
        for (Object bind : binds) {
            spec = spec.param(bind);
        }
        return JsonMapper.builder().build().readTree(spec.query(String.class).single()).get(0);
    }

    private static List<JsonNode> nodes(JsonNode plan) {
        List<JsonNode> into = new ArrayList<>();
        collect(plan, into);
        return into;
    }

    private static void collect(JsonNode plan, List<JsonNode> into) {
        into.add(plan);
        plan.path("Plans").forEach(child -> collect(child, into));
    }

    private static String describe(JsonNode node) {
        String type = node.get("Node Type").asString();
        String index = node.path("Index Name").asString("");
        return index.isEmpty() ? (type.contains("Scan") ? type : "") : type + " " + index;
    }
}
