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
import java.util.Collections;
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

/** Property 9 of spec 014 against a real Postgres: filtered backward traversal mirrors forward. */
@Testcontainers
class PostgresResultStoreFilteredBackwardPropertyTest {

    private static final int CASES = 100;
    private static final SearchKey KEY = new SearchKey(LocalDate.of(2030, 1, 1), "MAD", "BCN");
    private static final Instant T0 = Instant.parse("2030-01-01T10:00:00Z");
    private static final Instant EXPIRES = T0.plus(Duration.ofMinutes(10));
    private static final String ID_CHARS = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789|-_";
    private static final List<String> CARRIERS = List.of("AA", "BB", "CC", "DD", "EE");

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
     * <b>Validates: Requirements 5.4</b>
     */
    @DisplayName("Feature: 014_search_filters_and_ui, Property 9: Filtered backward traversal mirrors forward")
    @ParameterizedTest(name = "Feature: 014_search_filters_and_ui, Property 9: Filtered backward traversal mirrors "
            + "forward [seed={0}]")
    @MethodSource("seeds")
    void filteredBackwardTraversalMirrorsForward(long seed) {
        Random random = new Random(seed);
        List<PricedItinerary> offers = randomOffers(random, 1 + random.nextInt(130));
        OfferFilter filter = randomFilter(random);
        int pageSize = 1 + random.nextInt(30);
        ReadySetRef set = saved(offers);

        List<StoredPage> forwardPages = forward(set, filter, pageSize);

        List<List<String>> expected = forwardPages.subList(0, forwardPages.size() - 1).stream()
                .map(p -> ids(p.offers()))
                .collect(Collectors.toCollection(ArrayList::new));
        Collections.reverse(expected);

        List<List<String>> actual = new ArrayList<>();
        if (!forwardPages.getLast().offers().isEmpty()) {
            Optional<SortPosition> from = Optional.of(SortPosition.of(forwardPages.getLast().offers().getFirst()));
            boolean more = true;
            while (more) {
                StoredPage page = store.readPage(set, filter, Direction.BACKWARD, from, pageSize);
                if (!page.offers().isEmpty()) {
                    actual.add(ids(page.offers()));
                    from = Optional.of(SortPosition.of(page.offers().getFirst()));
                }
                more = page.hasMore();
            }
        }

        assertThat(actual)
                .as("same pages in reverse order (seed %d, filter %s, page size %d)", seed, filter, pageSize)
                .isEqualTo(expected);
        actual.stream().flatMap(List::stream).forEach(id -> assertThat(matching(offers, filter)).contains(id));
    }

    private static Set<String> matching(List<PricedItinerary> offers, OfferFilter filter) {
        return offers.stream().filter(filter::matches).map(PricedItinerary::itineraryId).collect(Collectors.toSet());
    }

    private static OfferFilter randomFilter(Random random) {
        Optional<BigDecimal> max = random.nextBoolean()
                ? Optional.empty()
                : Optional.of(BigDecimal.valueOf(10_000L * (1 + random.nextInt(5)) + random.nextInt(3) * 5_000L, 2));
        Set<String> carriers = CARRIERS.stream()
                .filter(c -> random.nextInt(3) == 0)
                .collect(Collectors.toSet());
        return new OfferFilter(max, carriers);
    }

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

    private static List<String> ids(List<PricedItinerary> offers) {
        return offers.stream().map(PricedItinerary::itineraryId).toList();
    }

    private static List<ProviderOutcome> outcomes() {
        return Stream.of(ProviderId.values())
                .map(p -> new ProviderOutcome(p, ProviderOutcome.Status.SUCCESS, Duration.ofMillis(10)))
                .toList();
    }

    /** Offers with unique ids, few distinct prices (many ties) and one to three carriers each. */
    private static List<PricedItinerary> randomOffers(Random random, int count) {
        Markup markup = new Markup(BigDecimal.valueOf(random.nextInt(21)));
        int distinctPrices = 1 + random.nextInt(5);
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
                .mapToObj(i -> {
                    String carrier = CARRIERS.get(random.nextInt(CARRIERS.size()));
                    Instant start = departure.plus(Duration.ofHours(4L * i));
                    return new FlightSegment(carrier, "Carrier " + carrier, carrier + (100 + random.nextInt(900)),
                            "MAD", "BCN", start, start.plus(Duration.ofHours(2)));
                })
                .toList();
        Money base = new Money(BigDecimal.valueOf(10_000L * (1 + random.nextInt(distinctPrices)), 2), "EUR");
        ProviderOffer offer = new ProviderOffer(
                ProviderId.values()[random.nextInt(ProviderId.values().length)], "offer-" + id, segments, base);
        return new PricedItinerary(id, offer, base, markup.percent(), new Money(BigDecimal.ZERO, "EUR"), markup.applyTo(base));
    }
}
