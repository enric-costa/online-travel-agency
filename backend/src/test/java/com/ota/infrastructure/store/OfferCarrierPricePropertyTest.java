package com.ota.infrastructure.store;

import static org.assertj.core.api.Assertions.assertThat;

import com.ota.domain.FlightSegment;
import com.ota.domain.Markup;
import com.ota.domain.Money;
import com.ota.domain.PricedItinerary;
import com.ota.domain.ProviderId;
import com.ota.domain.ProviderOffer;
import com.ota.domain.ProviderOutcome;
import com.ota.domain.ResultSet;
import com.ota.domain.SearchKey;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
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

/** Property 10 of spec 014 against a real Postgres: carrier rows keep the price of their offer. */
@Testcontainers
class OfferCarrierPricePropertyTest {

    private static final int CASES = 100;
    private static final SearchKey KEY = new SearchKey(LocalDate.of(2030, 1, 1), "MAD", "BCN");
    private static final Instant T0 = Instant.parse("2030-01-01T10:00:00Z");
    private static final List<String> CARRIERS = List.of("AA", "BB", "CC", "DD", "EE");
    private static final List<String> AIRPORTS = List.of("MAD", "BCN", "LHR", "CDG", "FRA");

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
     * <b>Validates: Requirements 8.2, 8.4</b>
     */
    @DisplayName("Feature: 014_search_filters_and_ui, Property 10: Carrier rows keep the offer price")
    @ParameterizedTest(name = "Feature: 014_search_filters_and_ui, Property 10: Carrier rows keep the offer price "
            + "[seed={0}]")
    @MethodSource("seeds")
    void carrierRowsKeepTheOfferPrice(long seed) {
        Random random = new Random(seed);
        List<PricedItinerary> offers = randomOffers(random, 1 + random.nextInt(40));
        store.save(new ResultSet(KEY, offers, providerOutcomes(), T0, T0.plus(Duration.ofMinutes(10))));

        record CarrierRow(String offerId, String carrier, BigDecimal price) {}
        List<CarrierRow> rows = jdbc.sql("select offer_id, carrier_code, final_price from offer_carrier")
                .query((rs, n) -> new CarrierRow(rs.getString(1), rs.getString(2), rs.getBigDecimal(3)))
                .list();

        Map<String, BigDecimal> expectedPrice = offers.stream()
                .collect(Collectors.toMap(PricedItinerary::itineraryId, o -> o.finalPrice().amount()));
        assertThat(rows).as("carrier rows exist (seed %d)", seed).isNotEmpty();
        assertThat(rows).as("every carrier row holds its offer's final price (seed %d)", seed)
                .allSatisfy(row -> assertThat(row.price()).isEqualByComparingTo(expectedPrice.get(row.offerId())));

        Map<String, Set<String>> storedCarriers = rows.stream()
                .collect(Collectors.groupingBy(CarrierRow::offerId,
                        Collectors.mapping(CarrierRow::carrier, Collectors.toSet())));
        Map<String, Set<String>> expectedCarriers = offers.stream()
                .collect(Collectors.toMap(PricedItinerary::itineraryId, o -> o.offer().segments().stream()
                        .map(FlightSegment::carrierCode)
                        .collect(Collectors.toSet())));
        assertThat(storedCarriers).as("carriers equal the distinct segment carriers (seed %d)", seed)
                .isEqualTo(expectedCarriers);
        assertThat(rows).as("no duplicate carrier rows (seed %d)", seed)
                .hasSize(storedCarriers.values().stream().mapToInt(Set::size).sum());
    }

    private static List<ProviderOutcome> providerOutcomes() {
        return List.of(new ProviderOutcome(ProviderId.values()[0], ProviderOutcome.Status.SUCCESS,
                Duration.ofMillis(10)));
    }

    /** Offers with unique ids, few distinct prices (ties) and one to three segments of random carriers. */
    private static List<PricedItinerary> randomOffers(Random random, int count) {
        Markup markup = new Markup(BigDecimal.valueOf(random.nextInt(31)));
        Set<String> ids = new HashSet<>();
        return IntStream.range(0, count)
                .mapToObj(i -> {
                    String id;
                    do {
                        id = "o" + random.nextInt(1_000_000);
                    } while (!ids.add(id));
                    return pricedOffer(random, id, markup);
                })
                .toList();
    }

    private static PricedItinerary pricedOffer(Random random, String id, Markup markup) {
        List<FlightSegment> segments = IntStream.range(0, 1 + random.nextInt(3))
                .mapToObj(i -> {
                    String carrier = CARRIERS.get(random.nextInt(CARRIERS.size()));
                    Instant departure = T0.plus(Duration.ofHours(24 + 6L * i));
                    return new FlightSegment(carrier, "Carrier " + carrier, carrier + (100 + random.nextInt(900)),
                            AIRPORTS.get(i), AIRPORTS.get(i + 1), departure, departure.plus(Duration.ofHours(2)));
                })
                .toList();
        Money base = new Money(BigDecimal.valueOf(10_000L * (1 + random.nextInt(5)) + random.nextInt(3), 2), "EUR");
        ProviderOffer offer = new ProviderOffer(
                ProviderId.values()[random.nextInt(ProviderId.values().length)], "offer-" + id, segments, base);
        return new PricedItinerary(id, offer, base, markup.percent(), new Money(BigDecimal.ZERO, "EUR"), markup.applyTo(base));
    }
}
