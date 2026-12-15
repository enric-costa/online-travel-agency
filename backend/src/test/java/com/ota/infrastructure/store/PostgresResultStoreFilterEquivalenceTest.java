package com.ota.infrastructure.store;

import static org.assertj.core.api.Assertions.assertThat;

import com.ota.domain.Direction;
import com.ota.domain.FlightSegment;
import com.ota.domain.Markup;
import com.ota.domain.Money;
import com.ota.domain.OfferFilter;
import com.ota.domain.OfferOrder;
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
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import java.util.stream.Stream;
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

/** Adapter property of spec 014 against a real Postgres: the SQL filter agrees with {@link OfferFilter#matches}. */
@Testcontainers
class PostgresResultStoreFilterEquivalenceTest {

    private static final int CASES = 100;
    private static final SearchKey KEY = new SearchKey(LocalDate.of(2030, 1, 1), "MAD", "BCN");
    private static final Instant T0 = Instant.parse("2030-01-01T10:00:00Z");
    private static final Instant EXPIRES = T0.plus(Duration.ofMinutes(10));
    private static final List<String> CARRIERS = List.of("AA", "BB", "CC", "DD", "EE");
    private static final String ID_CHARS = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789|-_";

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
        var dataSource = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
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
     * <b>Validates: Requirements 7.5, 3.5, 5.3</b>
     */
    @DisplayName("Feature: 014_search_filters_and_ui, Property 7: The Postgres filter equals the in-memory filter")
    @ParameterizedTest(name = "Feature: 014_search_filters_and_ui, Property 7: "
            + "The Postgres filter equals the in-memory filter [seed={0}]")
    @MethodSource("seeds")
    void postgresFilterEqualsInMemoryFilter(long seed) {
        Random random = new Random(seed);
        List<PricedItinerary> offers = randomOffers(random, random.nextInt(130));
        OfferFilter filter = randomFilter(random, offers);
        int pageSize = 1 + random.nextInt(30);
        ReadySetRef set = saved(offers);

        List<String> fromPostgres = forward(set, filter, pageSize).stream()
                .flatMap(p -> p.offers().stream())
                .map(PricedItinerary::itineraryId)
                .toList();

        List<String> inMemory = offers.stream()
                .filter(filter::matches)
                .sorted(OfferOrder.BY_PRICE_THEN_ID)
                .map(PricedItinerary::itineraryId)
                .toList();
        assertThat(fromPostgres)
                .as("each matching offer once, in order (seed %d, filter %s, page size %d)", seed, filter, pageSize)
                .isEqualTo(inMemory);
        assertThat(store.countMatching(set, filter))
                .as("the count equals the number of matching offers (seed %d, filter %s)", seed, filter)
                .isEqualTo(inMemory.size());
    }

    // ---- Helpers ----

    private static ReadySetRef saved(List<PricedItinerary> offers) {
        UUID id = store.save(new ResultSet(KEY, offers, outcomes(), T0, EXPIRES));
        return store.findReadyById(id, T0).orElseThrow();
    }

    private static List<StoredPage> forward(ReadySetRef set, OfferFilter filter, int pageSize) {
        List<StoredPage> pages = new ArrayList<>();
        Optional<SortPosition> from = Optional.empty();
        boolean more = true;
        while (more) {
            StoredPage page = store.readPage(set, filter, Direction.FORWARD, from, pageSize);
            pages.add(page);
            more = page.hasMore();
            from = page.offers().isEmpty() ? from : Optional.of(SortPosition.of(page.offers().getLast()));
        }
        return pages;
    }

    private static List<ProviderOutcome> outcomes() {
        return Stream.of(ProviderId.values())
                .map(p -> new ProviderOutcome(p, ProviderOutcome.Status.SUCCESS, Duration.ofMillis(10)))
                .toList();
    }

    /** Any mix of no filter, price only, carriers only, or both; the price bound often sits exactly on a price. */
    private static OfferFilter randomFilter(Random random, List<PricedItinerary> offers) {
        Optional<BigDecimal> maxPrice = random.nextInt(3) == 0
                ? Optional.empty()
                : Optional.of(maxPriceFor(random, offers));
        Set<String> carriers = random.nextInt(3) == 0
                ? Set.of()
                : random.ints(1 + random.nextInt(4), 0, CARRIERS.size() + 1)
                        // The extra index yields a carrier that flies no offer.
                        .mapToObj(i -> i < CARRIERS.size() ? CARRIERS.get(i) : "ZZ")
                        .collect(Collectors.toSet());
        return new OfferFilter(maxPrice, carriers);
    }

    private static BigDecimal maxPriceFor(Random random, List<PricedItinerary> offers) {
        if (offers.isEmpty() || random.nextInt(5) == 0) {
            return BigDecimal.valueOf(random.nextInt(60_000), 2);
        }
        BigDecimal price = offers.get(random.nextInt(offers.size())).finalPrice().amount();
        return switch (random.nextInt(3)) {
            case 0 -> price;
            case 1 -> price.subtract(new BigDecimal("0.01")).max(BigDecimal.ZERO);
            default -> price.add(new BigDecimal("0.01"));
        };
    }

    /** Offers with unique ids, very few distinct prices and one to three segments of random carriers. */
    private static List<PricedItinerary> randomOffers(Random random, int count) {
        Markup markup = new Markup(BigDecimal.valueOf(random.nextInt(21)));
        int distinctPrices = 1 + random.nextInt(4);
        Set<String> ids = new HashSet<>();
        return IntStream.range(0, count)
                .mapToObj(i -> {
                    String id;
                    do {
                        id = random.ints(4 + random.nextInt(8), 0, ID_CHARS.length())
                                .mapToObj(c -> String.valueOf(ID_CHARS.charAt(c)))
                                .collect(Collectors.joining());
                    } while (!ids.add(id));
                    return offer(random, id, markup, distinctPrices);
                })
                .toList();
    }

    private static PricedItinerary offer(Random random, String id, Markup markup, int distinctPrices) {
        Instant departure = T0.plus(Duration.ofHours(24));
        List<FlightSegment> segments = IntStream.range(0, 1 + random.nextInt(3))
                .mapToObj(s -> {
                    String carrier = CARRIERS.get(random.nextInt(CARRIERS.size()));
                    Instant leaves = departure.plus(Duration.ofHours(4L * s));
                    return new FlightSegment(
                            carrier, "Carrier " + carrier, carrier + (100 + random.nextInt(900)), "MAD", "BCN",
                            leaves, leaves.plus(Duration.ofHours(2)));
                })
                .toList();
        Money base = new Money(BigDecimal.valueOf(10_000L * (1 + random.nextInt(distinctPrices)), 2), "EUR");
        ProviderOffer offer = new ProviderOffer(
                ProviderId.values()[random.nextInt(ProviderId.values().length)], "offer-" + id, segments, base);
        return new PricedItinerary(id, offer, base, markup.percent(), new Money(BigDecimal.ZERO, "EUR"), markup.applyTo(base));
    }
}
