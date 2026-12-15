package com.ota.infrastructure.store;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.stream.IntStream;
import java.util.stream.LongStream;

import javax.sql.DataSource;

import static org.assertj.core.api.Assertions.assertThat;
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

/**
 * Property 5 of spec 018 against a real Postgres: the store keeps the applied markup of each offer.
 * The schema is unchanged (no migration): {@code markup_percent numeric(7,3)} holds 5 and 12.
 */
@Testcontainers
class OfferMarkupPropertyTest {

    private static final int CASES = 100;
    private static final SearchKey KEY = new SearchKey(LocalDate.of(2030, 1, 1), "MAD", "BCN");
    private static final Instant T0 = Instant.parse("2030-01-01T10:00:00Z");
    private static final List<String> CARRIERS = List.of("IB", "FR", "VY", "BA", "LH");
    private static final List<String> AIRPORTS = List.of("MAD", "BCN", "LHR", "CDG", "FRA");
    private static final int PAGE_SIZE = 7;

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
     * <b>Validates: Requirements 6.1, 6.2, 6.3, 6.4</b>
     */
    @DisplayName("Feature: 018_budget_carrier_markup, Property 5: The store keeps the applied markup of each offer")
    @ParameterizedTest(name = "Feature: 018_budget_carrier_markup, Property 5: The store keeps the applied markup "
            + "of each offer [seed={0}]")
    @MethodSource("seeds")
    void storeKeepsTheAppliedMarkup(long seed) {
        Random random = new Random(seed);
        List<PricedItinerary> offers = randomOffers(random, 1 + random.nextInt(40));
        store.save(new ResultSet(KEY, offers, outcomes(), T0, T0.plus(Duration.ofMinutes(10))));
        ReadySetRef set = store.findReady(KEY, T0.plusSeconds(1)).orElseThrow();

        List<PricedItinerary> sorted = offers.stream()
                .sorted(Comparator.comparing((PricedItinerary o) -> o.finalPrice().amount())
                        .thenComparing(PricedItinerary::itineraryId))
                .toList();

        assertSameMarkups("unfiltered", sorted, readAll(set, OfferFilter.NONE), seed);

        BigDecimal maxPrice = sorted.get(random.nextInt(sorted.size())).finalPrice().amount();
        OfferFilter byPrice = new OfferFilter(Optional.of(maxPrice), Set.of());
        assertSameMarkups("maxPrice", sorted.stream().filter(byPrice::matches).toList(), readAll(set, byPrice), seed);

        OfferFilter byCarrier = new OfferFilter(Optional.empty(), Set.of(CARRIERS.get(random.nextInt(CARRIERS.size()))));
        assertSameMarkups("carrier", sorted.stream().filter(byCarrier::matches).toList(), readAll(set, byCarrier), seed);
    }

    private static void assertSameMarkups(String label, List<PricedItinerary> expected, List<PricedItinerary> actual,
            long seed) {
        assertThat(actual).as("%s: same offers in order (seed %d)", label, seed)
                .extracting(PricedItinerary::itineraryId)
                .containsExactlyElementsOf(expected.stream().map(PricedItinerary::itineraryId).toList());
        IntStream.range(0, expected.size()).forEach(i -> {
            assertThat(actual.get(i).markupPercent()).as("%s: markupPercent of %s (seed %d)", label,
                    expected.get(i).itineraryId(), seed).isEqualTo(expected.get(i).markupPercent());
            assertThat(actual.get(i).finalPrice()).as("%s: finalPrice of %s (seed %d)", label,
                    expected.get(i).itineraryId(), seed).isEqualTo(expected.get(i).finalPrice());
        });
    }

    private static List<PricedItinerary> readAll(ReadySetRef set, OfferFilter filter) {
        List<PricedItinerary> all = new ArrayList<>();
        Optional<SortPosition> from = Optional.empty();
        StoredPage page;
        do {
            page = store.readPage(set, filter, Direction.FORWARD, from, PAGE_SIZE);
            all.addAll(page.offers());
            from = page.offers().isEmpty() ? from : Optional.of(SortPosition.of(page.offers().getLast()));
        } while (page.hasMore());
        return all;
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

    /** One to three segments, a base price with cents, a 5 or 12 percent markup and an optional surcharge. */
    private static PricedItinerary pricedOffer(Random random, String id) {
        List<FlightSegment> segments = IntStream.range(0, 1 + random.nextInt(3))
                .mapToObj(i -> {
                    String carrier = CARRIERS.get(random.nextInt(CARRIERS.size()));
                    Instant departure = T0.plus(Duration.ofHours(24 + 6L * i));
                    return new FlightSegment(carrier, "Carrier " + carrier, carrier + (100 + random.nextInt(900)),
                            AIRPORTS.get(i), AIRPORTS.get(i + 1), departure, departure.plus(Duration.ofHours(2)));
                })
                .toList();
        Money base = new Money(BigDecimal.valueOf(1_000L + random.nextInt(50_000), 2), "EUR");
        Money surcharge = new Money(random.nextBoolean() ? BigDecimal.ZERO : new BigDecimal("45.00"), "EUR");
        BigDecimal percent = BigDecimal.valueOf(random.nextBoolean() ? 5 : 12);
        ProviderOffer offer = new ProviderOffer(
                ProviderId.values()[random.nextInt(ProviderId.values().length)], "offer-" + id, segments, base);
        Markup markup = new Markup(percent);
        // Built directly so that the generated id stays unique; the price follows the same formula as of().
        return new PricedItinerary(id, offer, base, markup.percent(), surcharge,
                markup.applyTo(base).plus(surcharge));
    }
}
