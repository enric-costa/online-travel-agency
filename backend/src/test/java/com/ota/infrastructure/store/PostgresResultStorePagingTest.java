package com.ota.infrastructure.store;

import static org.assertj.core.api.Assertions.assertThat;

import com.ota.domain.OfferFilter;
import com.ota.domain.Direction;
import com.ota.domain.FlightSegment;
import com.ota.domain.Markup;
import com.ota.domain.Money;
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
import java.time.ZoneOffset;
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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Adapter tests of spec 013 against a real Postgres: properties 1 to 3 and the paging examples. */
@Testcontainers
class PostgresResultStorePagingTest {

    private static final int CASES = 100;
    private static final SearchKey KEY = new SearchKey(LocalDate.of(2030, 1, 1), "MAD", "BCN");
    private static final Instant T0 = Instant.parse("2030-01-01T10:00:00Z");
    private static final Instant EXPIRES = T0.plus(Duration.ofMinutes(10));
    // Mixed case and punctuation: a locale collation would order these differently from byte order.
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

    // ---- Properties ----

    /**
     * <b>Validates: Requirements 2.1, 2.3, 4.2, 4.3, 4.6, 5.1, 5.2, 5.3</b>
     */
    @DisplayName("Feature: 013_keyset_pagination, Property 1: Forward traversal is complete and ordered")
    @ParameterizedTest(name = "Feature: 013_keyset_pagination, Property 1: Forward traversal is complete and ordered "
            + "[seed={0}]")
    @MethodSource("seeds")
    void forwardTraversalIsCompleteAndOrdered(long seed) {
        Random random = new Random(seed);
        List<PricedItinerary> offers = randomOffers(random, random.nextInt(130));
        int pageSize = 1 + random.nextInt(30);
        ReadySetRef set = saved(offers);

        List<StoredPage> pages = forward(set, pageSize);

        List<PricedItinerary> expected = sorted(offers);
        assertThat(ids(pages.stream().flatMap(p -> p.offers().stream()).toList()))
                .as("every offer once, in order (seed %d, page size %d)", seed, pageSize)
                .isEqualTo(ids(expected));
        assertThat(pages).as("page count (seed %d)", seed)
                .hasSize(Math.max(1, (expected.size() + pageSize - 1) / pageSize));
        pages.subList(0, pages.size() - 1).forEach(p -> {
            assertThat(p.offers()).hasSize(pageSize);
            assertThat(p.hasMore()).isTrue();
        });
        assertThat(pages.getLast().hasMore()).as("last page has no next (seed %d)", seed).isFalse();
        assertThat(pages.getLast().offers().size()).isBetween(expected.isEmpty() ? 0 : 1, pageSize);
    }

    /**
     * <b>Validates: Requirements 4.4, 4.5, 4.7, 4.8, 5.4</b>
     */
    @DisplayName("Feature: 013_keyset_pagination, Property 2: Backward traversal mirrors forward")
    @ParameterizedTest(name = "Feature: 013_keyset_pagination, Property 2: Backward traversal mirrors forward "
            + "[seed={0}]")
    @MethodSource("seeds")
    void backwardTraversalMirrorsForward(long seed) {
        Random random = new Random(seed);
        List<PricedItinerary> offers = randomOffers(random, 1 + random.nextInt(130));
        int pageSize = 1 + random.nextInt(30);
        ReadySetRef set = saved(offers);
        List<StoredPage> forwardPages = forward(set, pageSize);

        List<StoredPage> backwardPages = new ArrayList<>();
        Optional<SortPosition> from = Optional.of(SortPosition.of(forwardPages.getLast().offers().getFirst()));
        boolean more = true;
        while (more) {
            StoredPage page = store.readPage(set, OfferFilter.NONE, Direction.BACKWARD, from, pageSize);
            if (!page.offers().isEmpty()) {
                backwardPages.add(page);
            }
            more = page.hasMore();
            from = page.offers().isEmpty() ? from : Optional.of(SortPosition.of(page.offers().getFirst()));
        }

        List<List<String>> expected = forwardPages.subList(0, forwardPages.size() - 1).stream()
                .map(p -> ids(p.offers()))
                .collect(Collectors.toCollection(ArrayList::new));
        Collections.reverse(expected);
        assertThat(backwardPages.stream().map(p -> ids(p.offers())).toList())
                .as("same pages in reverse order (seed %d, page size %d)", seed, pageSize)
                .isEqualTo(expected);
        backwardPages.forEach(p -> assertThat(p.offers()).isSortedAccordingTo(OfferOrder.BY_PRICE_THEN_ID));
        assertThat(backwardPages.stream().map(StoredPage::hasMore).toList())
                .as("only the first page has nothing before it (seed %d)", seed)
                .isEqualTo(IntStream.range(0, backwardPages.size())
                        .mapToObj(i -> i < backwardPages.size() - 1)
                        .toList());
    }

    /**
     * <b>Validates: Requirements 5.5</b>
     */
    @DisplayName("Feature: 013_keyset_pagination, Property 3: Cursors are repeatable")
    @ParameterizedTest(name = "Feature: 013_keyset_pagination, Property 3: Cursors are repeatable [seed={0}]")
    @MethodSource("seeds")
    void cursorsAreRepeatable(long seed) {
        Random random = new Random(seed);
        List<PricedItinerary> offers = randomOffers(random, 1 + random.nextInt(130));
        int pageSize = 1 + random.nextInt(30);
        ReadySetRef set = saved(offers);
        SortPosition position = SortPosition.of(offers.get(random.nextInt(offers.size())));

        for (Direction direction : Direction.values()) {
            Optional<SortPosition> from = Optional.of(position);
            StoredPage first = store.readPage(set, OfferFilter.NONE, direction, from, pageSize);
            StoredPage second = store.readPage(set, OfferFilter.NONE, direction, from, pageSize);
            assertThat(second).as("%s from %s (seed %d)", direction, position, seed).isEqualTo(first);
        }
    }

    // ---- Examples ----

    @Test
    void aThousandOffersFillFortyPagesOfTwentyFive() {
        ReadySetRef set = saved(randomOffers(new Random(1), 1000));

        List<StoredPage> pages = forward(set, 25);

        assertThat(pages).hasSize(40);
        assertThat(pages).allSatisfy(p -> assertThat(p.offers()).hasSize(25));
        assertThat(pages.subList(0, 39)).allSatisfy(p -> assertThat(p.hasMore()).isTrue());
        assertThat(pages.getLast().hasMore()).isFalse();
    }

    @Test
    void anExactMultipleOfThePageSizeEndsWithAFullPageAndNothingMore() {
        List<PricedItinerary> offers = randomOffers(new Random(2), 50);
        ReadySetRef set = saved(offers);

        StoredPage first = store.readPage(set, OfferFilter.NONE, Direction.FORWARD, Optional.empty(), 25);
        StoredPage last = store.readPage(set, OfferFilter.NONE, Direction.FORWARD, Optional.of(SortPosition.of(first.offers().getLast())), 25);

        assertThat(first.hasMore()).isTrue();
        assertThat(last.offers()).hasSize(25);
        assertThat(last.hasMore()).isFalse();
        assertThat(store.readPage(set, OfferFilter.NONE, Direction.FORWARD, Optional.of(SortPosition.of(last.offers().getLast())), 25))
                .isEqualTo(new StoredPage(List.of(), false));
    }

    @Test
    void anEmptySetHasAnEmptyPageWithNothingMore() {
        ReadySetRef set = saved(List.of());

        assertThat(store.readPage(set, OfferFilter.NONE, Direction.FORWARD, Optional.empty(), 25))
                .isEqualTo(new StoredPage(List.of(), false));
        assertThat(store.readPage(set, OfferFilter.NONE, Direction.BACKWARD, Optional.of(new SortPosition(BigDecimal.TEN, "x")), 25))
                .isEqualTo(new StoredPage(List.of(), false));
    }

    @Test
    void aBuildingSetIsNotFoundById() {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        insert into result_set
                            (id, search_date, origin, destination, status, partial, offer_count, created_at, expires_at)
                        values (?, ?, ?, ?, 'building', false, 0, ?, ?)""")
                .param(id)
                .param(KEY.date())
                .param(KEY.origin())
                .param(KEY.destination())
                .param(T0.atOffset(ZoneOffset.UTC))
                .param(EXPIRES.atOffset(ZoneOffset.UTC))
                .update();

        assertThat(store.findReadyById(id, T0.plusSeconds(1))).isEmpty();
    }

    @Test
    void aReadySetIsFoundByIdUntilItExpires() {
        ReadySetRef saved = saved(randomOffers(new Random(3), 4));

        assertThat(store.findReadyById(saved.id(), EXPIRES.minusMillis(1))).hasValueSatisfying(ref -> {
            assertThat(ref.id()).isEqualTo(saved.id());
            assertThat(ref.offerCount()).isEqualTo(4);
        });
        assertThat(store.findReadyById(saved.id(), EXPIRES)).isEmpty();
        assertThat(store.findReadyById(saved.id(), EXPIRES.plusSeconds(1))).isEmpty();
        assertThat(store.findReadyById(UUID.randomUUID(), T0)).isEmpty();
    }

    // ---- Helpers ----

    private static ReadySetRef saved(List<PricedItinerary> offers) {
        UUID id = store.save(new ResultSet(KEY, offers, outcomes(), T0, EXPIRES));
        return store.findReadyById(id, T0).orElseThrow();
    }

    private static List<StoredPage> forward(ReadySetRef set, int pageSize) {
        List<StoredPage> pages = new ArrayList<>();
        Optional<SortPosition> from = Optional.empty();
        boolean more = true;
        while (more) {
            StoredPage page = store.readPage(set, OfferFilter.NONE, Direction.FORWARD, from, pageSize);
            pages.add(page);
            more = page.hasMore();
            from = page.offers().isEmpty() ? from : Optional.of(SortPosition.of(page.offers().getLast()));
        }
        return pages;
    }

    private static List<PricedItinerary> sorted(List<PricedItinerary> offers) {
        return offers.stream().sorted(OfferOrder.BY_PRICE_THEN_ID).toList();
    }

    private static List<String> ids(List<PricedItinerary> offers) {
        return offers.stream().map(PricedItinerary::itineraryId).toList();
    }

    private static List<ProviderOutcome> outcomes() {
        return Stream.of(ProviderId.values())
                .map(p -> new ProviderOutcome(p, ProviderOutcome.Status.SUCCESS, Duration.ofMillis(10)))
                .toList();
    }

    /** Offers with unique ids and very few distinct prices, so most positions are decided by the id. */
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
        FlightSegment segment = new FlightSegment(
                "AA", "Carrier AA", "AA" + (100 + random.nextInt(900)), "MAD", "BCN",
                departure, departure.plus(Duration.ofHours(2)));
        Money base = new Money(BigDecimal.valueOf(10_000L * (1 + random.nextInt(distinctPrices)), 2), "EUR");
        ProviderOffer offer = new ProviderOffer(
                ProviderId.values()[random.nextInt(ProviderId.values().length)], "offer-" + id, List.of(segment), base);
        return new PricedItinerary(id, offer, base, markup.percent(), new Money(BigDecimal.ZERO, "EUR"), markup.applyTo(base));
    }
}
