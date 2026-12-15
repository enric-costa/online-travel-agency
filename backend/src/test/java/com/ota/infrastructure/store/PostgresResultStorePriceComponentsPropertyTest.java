package com.ota.infrastructure.store;

import static org.assertj.core.api.Assertions.assertThat;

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
import com.ota.domain.ResultSet;
import com.ota.domain.SearchKey;
import com.ota.domain.SortPosition;
import com.ota.domain.StoredPage;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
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

/** Property 5 of spec 017 against a real Postgres: a stored offer keeps its price components. */
@Testcontainers
class PostgresResultStorePriceComponentsPropertyTest {

    private static final int CASES = 100;
    private static final SearchKey KEY = new SearchKey(LocalDate.of(2030, 1, 1), "MAD", "BCN");
    private static final Instant T0 = Instant.parse("2030-01-01T10:00:00Z");
    private static final Instant EXPIRES = T0.plus(Duration.ofMinutes(10));
    private static final List<String> CARRIERS = List.of("AA", "BB", "CC");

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
     * <b>Validates: Requirements 6.1, 6.2, 6.6</b>
     */
    @DisplayName("Feature: 017_dynamic_fuel_surcharge_blocklist, Property 5: The store round trip keeps the price components")
    @ParameterizedTest(name = "Feature: 017_dynamic_fuel_surcharge_blocklist, Property 5: The store round trip keeps "
            + "the price components [seed={0}]")
    @MethodSource("seeds")
    void roundTripKeepsThePriceComponents(long seed) {
        Random random = new Random(seed);
        List<PricedItinerary> offers = randomOffers(random, 1 + random.nextInt(30));
        UUIDHolder saved = new UUIDHolder(store.save(new ResultSet(KEY, offers, outcomes(), T0, EXPIRES)));
        ReadySetRef set = store.findReadyById(saved.id(), T0).orElseThrow();
        Map<String, PricedItinerary> expected =
                offers.stream().collect(Collectors.toMap(PricedItinerary::itineraryId, Function.identity()));

        int pageSize = 1 + random.nextInt(8);
        List<PricedItinerary> read = new ArrayList<>();
        read.addAll(readForward(set, OfferFilter.NONE, pageSize));
        read.addAll(readForward(set, randomFilter(random), pageSize));

        PricedItinerary anchor = offers.get(random.nextInt(offers.size()));
        for (Direction direction : Direction.values()) {
            StoredPage keyset = store.readPage(
                    set, OfferFilter.NONE, direction, Optional.of(SortPosition.of(anchor)), pageSize);
            read.addAll(keyset.offers());
        }

        assertThat(readForward(set, OfferFilter.NONE, pageSize))
                .as("an unfiltered traversal returns every offer (seed %d)", seed)
                .hasSize(offers.size());
        assertThat(read).as("offers were read (seed %d)", seed).isNotEmpty();
        read.forEach(actual -> assertSameComponents(actual, expected.get(actual.itineraryId()), seed));
    }

    private static void assertSameComponents(PricedItinerary actual, PricedItinerary original, long seed) {
        assertThat(original).as("read offer %s was saved (seed %d)", actual.itineraryId(), seed).isNotNull();
        assertThat(actual.basePrice()).as("basePrice (seed %d)", seed).isEqualTo(original.basePrice());
        assertThat(actual.markupPercent()).as("markupPercent (seed %d)", seed)
                .isEqualByComparingTo(original.markupPercent());
        assertThat(actual.surcharge()).as("surcharge (seed %d)", seed).isEqualTo(original.surcharge());
        assertThat(actual.finalPrice()).as("finalPrice (seed %d)", seed).isEqualTo(original.finalPrice());
    }

    private static List<PricedItinerary> readForward(ReadySetRef set, OfferFilter filter, int pageSize) {
        List<PricedItinerary> all = new ArrayList<>();
        Optional<SortPosition> from = Optional.empty();
        boolean more = true;
        while (more) {
            StoredPage page = store.readPage(set, filter, Direction.FORWARD, from, pageSize);
            all.addAll(page.offers());
            more = page.hasMore();
            from = page.offers().isEmpty() ? from : Optional.of(SortPosition.of(page.offers().getLast()));
        }
        return all;
    }

    private static OfferFilter randomFilter(Random random) {
        Optional<BigDecimal> max = random.nextBoolean()
                ? Optional.of(BigDecimal.valueOf(100L * (1 + random.nextInt(600))))
                : Optional.empty();
        Set<String> carriers = CARRIERS.stream().filter(c -> random.nextBoolean()).collect(Collectors.toSet());
        return new OfferFilter(max, carriers);
    }

    private static List<ProviderOutcome> outcomes() {
        return List.of(new ProviderOutcome(ProviderId.values()[0], ProviderOutcome.Status.SUCCESS,
                Duration.ofMillis(10)));
    }

    private static List<PricedItinerary> randomOffers(Random random, int count) {
        Set<String> ids = new HashSet<>();
        return IntStream.range(0, count)
                .mapToObj(i -> {
                    String id;
                    do {
                        id = "o" + random.nextInt(1_000_000);
                    } while (!ids.add(id));
                    return pricedOffer(random, id);
                })
                .toList();
    }

    /** Half of the offers carry a surcharge. Markup has up to two decimals, so the percent scale is exercised. */
    private static PricedItinerary pricedOffer(Random random, String id) {
        String carrier = CARRIERS.get(random.nextInt(CARRIERS.size()));
        Instant departure = T0.plus(Duration.ofHours(24));
        FlightSegment segment = new FlightSegment(carrier, "Carrier " + carrier, carrier + (100 + random.nextInt(900)),
                "MAD", "BCN", departure, departure.plus(Duration.ofHours(2)));
        Money base = new Money(BigDecimal.valueOf(random.nextInt(50_000), 2), "EUR");
        ProviderOffer offer = new ProviderOffer(
                ProviderId.values()[random.nextInt(ProviderId.values().length)], "offer-" + id, List.of(segment), base);
        Markup markup = new Markup(BigDecimal.valueOf(random.nextInt(10_001), 2));
        Money surcharge = random.nextBoolean()
                ? new Money(BigDecimal.valueOf(random.nextInt(100_000), 2), "EUR")
                : new Money(BigDecimal.ZERO, "EUR");
        return new PricedItinerary(id, offer, base, markup.percent(), surcharge, markup.applyTo(base).plus(surcharge));
    }

    private record UUIDHolder(java.util.UUID id) {}
}
