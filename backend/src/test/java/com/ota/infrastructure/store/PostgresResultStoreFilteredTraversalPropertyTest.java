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
import java.util.TreeSet;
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

/** Property 8 of spec 014 against a real Postgres: filtered forward traversal. */
@Testcontainers
class PostgresResultStoreFilteredTraversalPropertyTest {

    private static final int CASES = 150;
    private static final SearchKey KEY = new SearchKey(LocalDate.of(2030, 1, 1), "MAD", "BCN");
    private static final Instant T0 = Instant.parse("2030-01-01T10:00:00Z");
    private static final Instant EXPIRES = T0.plus(Duration.ofMinutes(10));
    private static final List<String> CARRIERS = List.of("AA", "BB", "CC", "DD", "E1", "F2");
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
     * <b>Validates: Requirements 5.1, 5.2, 5.3</b>
     */
    @DisplayName("Feature: 014_search_filters_and_ui, Property 8: Filtered forward traversal is complete, ordered and full")
    @ParameterizedTest(name = "Feature: 014_search_filters_and_ui, Property 8: Filtered forward traversal is complete, "
            + "ordered and full [seed={0}]")
    @MethodSource("seeds")
    void filteredForwardTraversalIsCompleteOrderedAndFull(long seed) {
        Random random = new Random(seed);
        List<PricedItinerary> offers = randomOffers(random, random.nextInt(130));
        OfferFilter filter = randomFilter(random);
        int pageSize = 1 + random.nextInt(30);
        ReadySetRef set = saved(offers);

        List<StoredPage> pages = forward(set, filter, pageSize);

        List<PricedItinerary> expected = offers.stream()
                .filter(filter::matches)
                .sorted(OfferOrder.BY_PRICE_THEN_ID)
                .toList();
        List<PricedItinerary> returned = pages.stream().flatMap(p -> p.offers().stream()).toList();
        String context = "seed %d, filter %s, page size %d".formatted(seed, filter, pageSize);

        assertThat(returned.stream().map(PricedItinerary::itineraryId).toList())
                .as("every matching offer once, in order, none other (%s)", context)
                .isEqualTo(expected.stream().map(PricedItinerary::itineraryId).toList());
        assertThat(returned).as("no non-matching offer (%s)", context).allMatch(filter::matches);
        assertThat(pages).as("page count (%s)", context)
                .hasSize(Math.max(1, (expected.size() + pageSize - 1) / pageSize));
        pages.subList(0, pages.size() - 1).forEach(p -> {
            assertThat(p.offers()).as("full page (%s)", context).hasSize(pageSize);
            assertThat(p.hasMore()).isTrue();
        });
        assertThat(pages.getLast().hasMore()).as("last page has no next (%s)", context).isFalse();
    }

    private static ReadySetRef saved(List<PricedItinerary> offers) {
        UUIDHolder holder = new UUIDHolder(store.save(new ResultSet(KEY, offers, outcomes(), T0, EXPIRES)));
        return store.findReadyById(holder.id(), T0).orElseThrow();
    }

    private record UUIDHolder(java.util.UUID id) {}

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

    /** No filter, a max price, carriers, or both; carriers from none to several. */
    private static OfferFilter randomFilter(Random random) {
        Optional<BigDecimal> max = random.nextBoolean()
                ? Optional.of(BigDecimal.valueOf(10_000L * random.nextInt(6), 2))
                : Optional.empty();
        Set<String> carriers = random.nextBoolean()
                ? Set.of()
                : IntStream.range(0, 1 + random.nextInt(4))
                        .mapToObj(i -> CARRIERS.get(random.nextInt(CARRIERS.size())))
                        .collect(Collectors.toCollection(TreeSet::new));
        return new OfferFilter(max, carriers);
    }

    /** Unique ids, very few distinct prices, and one to three segments from a small carrier pool. */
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
        int segmentCount = 1 + random.nextInt(3);
        Instant departure = T0.plus(Duration.ofHours(24));
        List<FlightSegment> segments = new ArrayList<>();
        for (int i = 0; i < segmentCount; i++) {
            String carrier = CARRIERS.get(random.nextInt(CARRIERS.size()));
            Instant arrival = departure.plus(Duration.ofHours(2));
            segments.add(new FlightSegment(
                    carrier, "Carrier " + carrier, carrier + (100 + random.nextInt(900)),
                    i == 0 ? "MAD" : "PAR", i == segmentCount - 1 ? "BCN" : "PAR",
                    departure, arrival));
            departure = arrival.plus(Duration.ofHours(2));
        }
        Money base = new Money(BigDecimal.valueOf(10_000L * (1 + random.nextInt(distinctPrices)), 2), "EUR");
        ProviderOffer offer = new ProviderOffer(
                ProviderId.values()[random.nextInt(ProviderId.values().length)], "offer-" + id, segments, base);
        return new PricedItinerary(id, offer, base, markup.percent(), new Money(BigDecimal.ZERO, "EUR"), markup.applyTo(base));
    }
}
