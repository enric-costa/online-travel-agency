package com.ota.infrastructure.store;

import static org.assertj.core.api.Assertions.assertThat;

import com.ota.domain.CheapestOffers;
import com.ota.domain.Direction;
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
import com.ota.domain.SearchKey;
import com.ota.domain.StoredOfferIntake;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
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
 * Feature: 016_performance_tuning_and_validation, Property 4: the set stored through the Postgres writer
 * equals the Cheapest_Rule reference whatever the arrival order. One container is reused and the store is
 * emptied between seeds.
 */
@Testcontainers
class StagedSetCheapestRulePropertyTest {

    private static final int CASES = 100;
    private static final SearchKey KEY = new SearchKey(LocalDate.of(2030, 1, 1), "MAD", "BCN");
    private static final Instant T0 = Instant.parse("2030-01-01T10:00:00Z");
    private static final List<String> CARRIERS = List.of("AA", "BB", "CC", "DD");
    private static final List<String> AIRPORTS = List.of("MAD", "BCN", "LHR", "CDG", "FRA");
    private static final int READ_LIMIT = 10_000;

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    private static DataSource dataSource;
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

    @BeforeEach
    void emptyStore() {
        jdbc.sql("delete from result_set").update();
    }

    static LongStream seeds() {
        return LongStream.rangeClosed(1, CASES);
    }

    /**
     * <b>Validates: Requirements 5.2, 5.4</b>
     */
    @DisplayName("Feature: 016_performance_tuning_and_validation, Property 4: The stored set equals the "
            + "Cheapest_Rule reference, whatever the arrival order")
    @ParameterizedTest(name = "Feature: 016_performance_tuning_and_validation, Property 4 [seed={0}]")
    @MethodSource("seeds")
    void theStoredSetEqualsTheCheapestRuleReference(long seed) {
        Random random = new Random(seed);
        BigDecimal percent = BigDecimal.valueOf(random.nextInt(10_001), 2).stripTrailingZeros();
        Markup markup = new Markup(percent.scale() < 0 ? percent.setScale(0) : percent);
        int chunkSize = 1 + random.nextInt(12);
        Map<ProviderId, List<ProviderOffer>> perProvider = offersPerProvider(random);

        PostgresResultStore store = new PostgresResultStore(dataSource, chunkSize);
        ResultSetWriter writer = store.begin(KEY, T0);
        Map<ProviderId, StoredOfferIntake> intakes = new EnumMap<>(ProviderId.class);
        Stream.of(ProviderId.values()).forEach(p -> intakes.put(p, writer.open(p)));
        arrivalOrder(random, perProvider).forEach(offer ->
                intakes.get(offer.provider()).accept(PricedItinerary.of(offer, markup)));
        intakes.values().forEach(StoredOfferIntake::commit);
        List<ProviderOutcome> outcomes = Stream.of(ProviderId.values())
                .map(p -> new ProviderOutcome(p, ProviderOutcome.Status.SUCCESS, Duration.ofMillis(5)))
                .toList();
        ReadySetRef ref = writer.complete(outcomes, T0, T0.plus(Duration.ofMinutes(10)));

        List<PricedItinerary> expected = CheapestOffers.select(
                        perProvider.values().stream().flatMap(List::stream).toList())
                .stream()
                .map(offer -> PricedItinerary.of(offer, markup))
                .sorted(BY_PRICE_THEN_ID)
                .toList();
        List<PricedItinerary> stored = store
                .readPage(ref, OfferFilter.NONE, Direction.FORWARD, Optional.empty(), READ_LIMIT)
                .offers();

        assertThat(stored).isEqualTo(expected);
        assertThat(ref.offerCount()).isEqualTo(expected.size());
        assertThat(jdbc.sql("select count(*) from offer_staging").query(Integer.class).single()).isZero();
    }

    private static final Comparator<PricedItinerary> BY_PRICE_THEN_ID =
            Comparator.comparing((PricedItinerary o) -> o.finalPrice().amount())
                    .thenComparing(PricedItinerary::itineraryId);

    /**
     * Itineraries drawn from a small pool so Providers collide, with few distinct prices so prices tie.
     * A Provider may also repeat an itinerary. Carrier name and arrival differ between Providers, since
     * they are not part of the itinerary key.
     */
    private static Map<ProviderId, List<ProviderOffer>> offersPerProvider(Random random) {
        int pool = 1 + random.nextInt(25);
        List<List<FlightSegment>> templates = IntStream.range(0, pool)
                .mapToObj(i -> template(random, i))
                .toList();
        Map<ProviderId, List<ProviderOffer>> result = new EnumMap<>(ProviderId.class);
        for (ProviderId provider : ProviderId.values()) {
            int count = random.nextInt(40);
            List<ProviderOffer> offers = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                List<FlightSegment> segments = templates.get(random.nextInt(pool)).stream()
                        .map(s -> new FlightSegment(
                                s.carrierCode(), s.carrierName() + " " + provider, s.flightNumber(), s.origin(),
                                s.destination(), s.departure(), s.arrival().plusSeconds(60L * random.nextInt(3))))
                        .toList();
                Money price = new Money(BigDecimal.valueOf(10_000L * (1 + random.nextInt(4)) + random.nextInt(3), 2), "EUR");
                offers.add(new ProviderOffer(provider, provider + "-" + i, segments, price));
            }
            result.put(provider, offers);
        }
        return result;
    }

    private static List<FlightSegment> template(Random random, int index) {
        int segmentCount = 1 + random.nextInt(3);
        return IntStream.range(0, segmentCount)
                .mapToObj(i -> {
                    String carrier = CARRIERS.get(random.nextInt(CARRIERS.size()));
                    Instant departure = T0.plus(Duration.ofHours(24 + 6L * i)).plusSeconds(60L * index);
                    return new FlightSegment(
                            carrier, "Carrier " + carrier, carrier + (100 + random.nextInt(900)),
                            AIRPORTS.get(i), AIRPORTS.get(i + 1), departure, departure.plus(Duration.ofHours(2)));
                })
                .toList();
    }

    /** A random interleaving that keeps the arrival order within each Provider. */
    private static List<ProviderOffer> arrivalOrder(Random random, Map<ProviderId, List<ProviderOffer>> perProvider) {
        Map<ProviderId, Integer> next = new EnumMap<>(ProviderId.class);
        perProvider.keySet().forEach(p -> next.put(p, 0));
        List<ProviderOffer> order = new ArrayList<>();
        while (true) {
            List<ProviderId> open = perProvider.entrySet().stream()
                    .filter(e -> next.get(e.getKey()) < e.getValue().size())
                    .map(Map.Entry::getKey)
                    .toList();
            if (open.isEmpty()) {
                return order;
            }
            ProviderId pick = open.get(random.nextInt(open.size()));
            order.add(perProvider.get(pick).get(next.merge(pick, 1, Integer::sum) - 1));
        }
    }
}
