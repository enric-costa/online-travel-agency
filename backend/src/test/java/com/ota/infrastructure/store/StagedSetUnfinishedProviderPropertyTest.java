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
 * Feature: 016_performance_tuning_and_validation, Property 5: a Provider that does not finish contributes
 * nothing. Each Provider randomly commits, discards (failed or timed out) or is abandoned (neither commit
 * nor discard, as when the whole set is aborted), after any number of accepted offers. When at least one
 * Provider commits the set is completed and compared with the Cheapest_Rule reference over the committed
 * Providers only; otherwise the set is aborted and nothing remains. Staging is always empty at the end.
 */
@Testcontainers
class StagedSetUnfinishedProviderPropertyTest {

    private static final int CASES = 100;
    private static final SearchKey KEY = new SearchKey(LocalDate.of(2030, 1, 1), "MAD", "BCN");
    private static final Instant T0 = Instant.parse("2030-01-01T10:00:00Z");
    private static final List<String> CARRIERS = List.of("AA", "BB", "CC", "DD");
    private static final List<String> AIRPORTS = List.of("MAD", "BCN", "LHR", "CDG", "FRA");
    private static final int READ_LIMIT = 10_000;

    private enum Fate { COMMIT, DISCARD_FAILED, DISCARD_TIMED_OUT, ABANDON }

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
     * <b>Validates: Requirements 5.3, 10.2</b>
     */
    @DisplayName("Feature: 016_performance_tuning_and_validation, Property 5: A Provider that does not "
            + "finish contributes nothing")
    @ParameterizedTest(name = "Feature: 016_performance_tuning_and_validation, Property 5 [seed={0}]")
    @MethodSource("seeds")
    void aProviderThatDoesNotFinishContributesNothing(long seed) {
        Random random = new Random(seed);
        BigDecimal percent = BigDecimal.valueOf(random.nextInt(10_001), 2).stripTrailingZeros();
        Markup markup = new Markup(percent.scale() < 0 ? percent.setScale(0) : percent);
        int chunkSize = 1 + random.nextInt(12);
        Map<ProviderId, List<ProviderOffer>> offered = offersPerProvider(random);
        Map<ProviderId, Fate> fates = new EnumMap<>(ProviderId.class);
        Stream.of(ProviderId.values()).forEach(p -> fates.put(p, Fate.values()[random.nextInt(Fate.values().length)]));
        // Unfinished Providers stop after a random number of accepted offers, possibly none or all.
        Map<ProviderId, List<ProviderOffer>> accepted = new EnumMap<>(ProviderId.class);
        offered.forEach((p, offers) -> accepted.put(
                p, fates.get(p) == Fate.COMMIT ? offers : offers.subList(0, random.nextInt(offers.size() + 1))));

        PostgresResultStore store = new PostgresResultStore(dataSource, chunkSize);
        ResultSetWriter writer = store.begin(KEY, T0);
        Map<ProviderId, StoredOfferIntake> intakes = new EnumMap<>(ProviderId.class);
        Stream.of(ProviderId.values()).forEach(p -> intakes.put(p, writer.open(p)));
        arrivalOrder(random, accepted).forEach(offer ->
                intakes.get(offer.provider()).accept(PricedItinerary.of(offer, markup)));
        fates.forEach((p, fate) -> {
            switch (fate) {
                case COMMIT -> intakes.get(p).commit();
                case DISCARD_FAILED, DISCARD_TIMED_OUT -> intakes.get(p).discard();
                case ABANDON -> { }
            }
        });

        List<ProviderOffer> committedOffers = fates.entrySet().stream()
                .filter(e -> e.getValue() == Fate.COMMIT)
                .flatMap(e -> offered.get(e.getKey()).stream())
                .toList();

        if (fates.values().stream().noneMatch(f -> f == Fate.COMMIT)) {
            writer.abort();
            assertThat(jdbc.sql("select count(*) from result_set").query(Integer.class).single()).isZero();
        } else {
            List<ProviderOutcome> outcomes = Stream.of(ProviderId.values())
                    .map(p -> new ProviderOutcome(p, statusOf(fates.get(p)), Duration.ofMillis(5)))
                    .toList();
            ReadySetRef ref = writer.complete(outcomes, T0, T0.plus(Duration.ofMinutes(10)));

            List<PricedItinerary> expected = CheapestOffers.select(committedOffers).stream()
                    .map(offer -> PricedItinerary.of(offer, markup))
                    .sorted(BY_PRICE_THEN_ID)
                    .toList();
            List<PricedItinerary> stored = store
                    .readPage(ref, OfferFilter.NONE, Direction.FORWARD, Optional.empty(), READ_LIMIT)
                    .offers();

            assertThat(stored).isEqualTo(expected);
            assertThat(ref.offerCount()).isEqualTo(expected.size());
            assertThat(jdbc.sql("select count(*) from offer where provider <> all (?)")
                    .param(committedNames(fates))
                    .query(Integer.class)
                    .single()).isZero();
        }
        assertThat(jdbc.sql("select count(*) from offer_staging").query(Integer.class).single()).isZero();
    }

    private static String[] committedNames(Map<ProviderId, Fate> fates) {
        String[] names = fates.entrySet().stream()
                .filter(e -> e.getValue() == Fate.COMMIT)
                .map(e -> e.getKey().name())
                .toArray(String[]::new);
        return names.length == 0 ? new String[] {"NONE"} : names;
    }

    private static ProviderOutcome.Status statusOf(Fate fate) {
        return switch (fate) {
            case COMMIT -> ProviderOutcome.Status.SUCCESS;
            case DISCARD_TIMED_OUT -> ProviderOutcome.Status.TIMED_OUT;
            case DISCARD_FAILED, ABANDON -> ProviderOutcome.Status.FAILED;
        };
    }

    private static final Comparator<PricedItinerary> BY_PRICE_THEN_ID =
            Comparator.comparing((PricedItinerary o) -> o.finalPrice().amount())
                    .thenComparing(PricedItinerary::itineraryId);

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
