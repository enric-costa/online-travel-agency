package com.ota.infrastructure.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ota.domain.OfferFilter;
import com.ota.domain.AggregatedResult;
import com.ota.domain.CachedFlightSearch;
import com.ota.domain.FlightSearch;
import com.ota.domain.FlightSearcher;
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
import com.ota.domain.SearchPage;
import com.ota.domain.ResultTtl;
import com.ota.domain.SearchKey;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import java.util.stream.Stream;
import javax.sql.DataSource;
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

/** Adapter tests of spec 012 against a real Postgres: properties 3 and 6 and the store examples. */
@Testcontainers
class PostgresResultStoreTest {

    private static final int CASES = 100;
    private static final SearchKey KEY = new SearchKey(LocalDate.of(2030, 1, 1), "MAD", "BCN");
    private static final Instant T0 = Instant.parse("2030-01-01T10:00:00Z");
    private static final ResultTtl TTL = new ResultTtl(Duration.ofMinutes(5), Duration.ofSeconds(30));
    private static final List<String> CARRIERS = List.of("AA", "BB", "CC", "DD");
    private static final List<String> AIRPORTS = List.of("MAD", "BCN", "LHR", "CDG", "FRA");
    private static final String ID_CHARS = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789|-_";

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    private static DataSource dataSource;
    private static JdbcClient jdbc;
    private static PostgresResultStore store;

    @BeforeAll
    static void migrate() {
        Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .load()
                .migrate();
        dataSource = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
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

    // ---- Property 3 ----

    /**
     * <b>Validates: Requirements 3.5, 4.2</b>
     */
    @DisplayName("Feature: 012_cached_search_results, Property 3: Readability follows the clock")
    @ParameterizedTest(name = "Feature: 012_cached_search_results, Property 3: Readability follows the clock "
            + "[seed={0}]")
    @MethodSource("seeds")
    void readabilityFollowsTheClock(long seed) {
        Random random = new Random(seed);
        Instant createdAt = T0.plusMillis(random.nextInt(1_000_000));
        Instant expiresAt = createdAt.plusMillis(1 + random.nextInt(600_000));
        ResultSet set = new ResultSet(KEY, randomOffers(random, random.nextInt(4)), outcomes(random), createdAt, expiresAt);
        store.save(set);
        insertBuildingSet(KEY, createdAt, expiresAt);

        // Instants around the expiry (exact boundary included) and some far from it.
        List<Instant> instants = List.of(
                createdAt,
                expiresAt.minusMillis(1),
                expiresAt,
                expiresAt.plusMillis(1),
                expiresAt.minusMillis(random.nextInt(600_000)),
                expiresAt.plusMillis(random.nextInt(600_000)));
        instants.forEach(now -> {
            var found = store.findReady(KEY, now);
            assertThat(found.isPresent())
                    .as("ready set with expiry %s read at %s (seed %d)", expiresAt, now, seed)
                    .isEqualTo(now.isBefore(expiresAt));
            // The only candidate is the ready set: the building one, which has the same key, is never returned.
            found.ifPresent(ref -> assertThat(statusOf(ref.id())).isEqualTo("ready"));
        });
    }

    // ---- Property 6 ----

    /**
     * <b>Validates: Requirements 3.2, 5.2, 5.3, 7.5</b>
     *
     * <p>Markup percents are generated in canonical form (no trailing zeros): {@code OfferRowMapper} reads the
     * {@code numeric(7,3)} column back without its padding zeros, so "5" returns as 5 and not as 5.000.
     * Durations are whole milliseconds because the column stores milliseconds.
     */
    @DisplayName("Feature: 012_cached_search_results, Property 6: Store round trip")
    @ParameterizedTest(name = "Feature: 012_cached_search_results, Property 6: Store round trip [seed={0}]")
    @MethodSource("seeds")
    void storeRoundTrip(long seed) {
        Random random = new Random(seed);
        List<ProviderOutcome> outcomes = outcomes(random);
        // The live search only returns offers of Providers that answered, and the streamed write keeps
        // only those (spec 016), so the generated offers must not come from a failed Provider.
        Set<ProviderId> answered = outcomes.stream()
                .filter(o -> o.status() == ProviderOutcome.Status.SUCCESS)
                .map(ProviderOutcome::provider)
                .collect(Collectors.toSet());
        List<PricedItinerary> offers = randomOffers(random, 1 + random.nextInt(60)).stream()
                .filter(o -> answered.contains(o.offer().provider()))
                .toList();
        AggregatedResult live = new AggregatedResult(offers, outcomes);
        int bound = 1 + random.nextInt(40);
        AtomicInteger liveCalls = new AtomicInteger();
        FlightSearcher liveSearch = search -> {
            liveCalls.incrementAndGet();
            return live;
        };
        Clock clock = Clock.fixed(T0, ZoneOffset.UTC);
        CachedFlightSearch cached = new CachedFlightSearch(liveSearch, store, TTL, bound, clock);
        FlightSearch request = new FlightSearch("MAD", "BCN", LocalDate.of(2030, 1, 1));

        SearchPage first = cached.firstPage(request, OfferFilter.NONE);
        SearchPage second = cached.firstPage(request, OfferFilter.NONE);

        assertThat(liveCalls).as("second answer comes from the store (seed %d)", seed).hasValue(1);
        assertThat(second.offers())
                .as("same first %d offers in the same order (seed %d)", bound, seed)
                .isEqualTo(first.offers())
                .isEqualTo(OfferOrder.firstOf(offers, bound));
        assertThat(second.outcomes()).as("provider statuses (seed %d)", seed).isEqualTo(first.outcomes());

        Map<String, Set<String>> storedCarriers = jdbc.sql("select offer_id, carrier_code from offer_carrier")
                .query((rs, n) -> Map.entry(rs.getString(1), rs.getString(2)))
                .list()
                .stream()
                .collect(Collectors.groupingBy(Map.Entry::getKey,
                        Collectors.mapping(Map.Entry::getValue, Collectors.toSet())));
        Map<String, Set<String>> expectedCarriers = offers.stream()
                .collect(Collectors.toMap(PricedItinerary::itineraryId, o -> o.offer().segments().stream()
                        .map(FlightSegment::carrierCode)
                        .collect(Collectors.toSet())));
        assertThat(storedCarriers).as("stored carriers equal distinct segment carriers (seed %d)", seed)
                .isEqualTo(expectedCarriers);
    }

    // ---- Examples ----

    /** Requirement 8.4: every carrier row carries the final price of its offer. */
    @Test
    void savedCarrierRowsHoldTheOfferFinalPrice() {
        Random random = new Random(17);
        List<PricedItinerary> offers = randomOffers(random, 30);
        store.save(new ResultSet(KEY, offers, outcomes(random), T0, T0.plus(Duration.ofMinutes(10))));

        Map<String, BigDecimal> expected = offers.stream()
                .collect(Collectors.toMap(PricedItinerary::itineraryId, o -> o.finalPrice().amount()));
        List<Map.Entry<String, BigDecimal>> rows = jdbc.sql("select offer_id, final_price from offer_carrier")
                .query((rs, n) -> Map.entry(rs.getString(1), rs.getBigDecimal(2)))
                .list();

        assertThat(rows).isNotEmpty();
        assertThat(rows).allSatisfy(row -> assertThat(row.getValue())
                .isEqualByComparingTo(expected.get(row.getKey())));
    }

    @Test
    void aBuildingSetIsNotFound() {
        insertBuildingSet(KEY, T0, T0.plus(Duration.ofHours(1)));

        assertThat(store.findReady(KEY, T0.plusSeconds(1))).isEmpty();
    }

    @Test
    void theNewestReadySetWins() {
        Random random = new Random(7);
        List<PricedItinerary> older = randomOffers(random, 3);
        List<PricedItinerary> newer = randomOffers(random, 2);
        store.save(new ResultSet(KEY, older, outcomes(random), T0, T0.plus(Duration.ofMinutes(10))));
        store.save(new ResultSet(KEY, newer, outcomes(random), T0.plusSeconds(5), T0.plus(Duration.ofMinutes(10))));
        // A set for another key is never mixed in, even if it is the newest.
        store.save(new ResultSet(new SearchKey(KEY.date(), "BCN", "MAD"), randomOffers(random, 1),
                outcomes(random), T0.plusSeconds(9), T0.plus(Duration.ofMinutes(10))));

        ReadySetRef ref = store.findReady(KEY, T0.plusSeconds(10)).orElseThrow();

        assertThat(ref.offerCount()).isEqualTo(2);
        assertThat(store.readPage(ref, OfferFilter.NONE, com.ota.domain.Direction.FORWARD, Optional.empty(), 10).offers()).containsExactlyElementsOf(OfferOrder.firstOf(newer, 10));
    }

    @Test
    void deleteExpiredRemovesTheSetsAndTheirRows() {
        Random random = new Random(11);
        store.save(new ResultSet(KEY, randomOffers(random, 3), outcomes(random), T0, T0.plusSeconds(30)));
        store.save(new ResultSet(KEY, randomOffers(random, 3), outcomes(random), T0, T0.plusSeconds(60)));
        insertBuildingSet(KEY, T0, T0.plusSeconds(30));
        store.save(new ResultSet(KEY, randomOffers(random, 2), outcomes(random), T0, T0.plusSeconds(300)));

        int deleted = store.deleteExpired(T0.plusSeconds(60));

        assertThat(deleted).as("two ready sets and the abandoned building set").isEqualTo(3);
        assertThat(count("result_set")).isEqualTo(1);
        assertThat(count("offer")).isEqualTo(2);
        assertThat(count("offer_carrier")).isEqualTo(distinctCarrierRows());
        assertThat(jdbc.sql("select count(*) from result_set where status = 'ready' "
                        + "and jsonb_array_length(provider_statuses) = 0").query(Long.class).single()).isZero();
        assertThat(jdbc.sql("select count(*) from offer where result_set_id not in "
                        + "(select id from result_set)").query(Long.class).single()).isZero();
    }

    // ---- Spec 015 examples: stale lookup and retention at the window boundaries ----

    private static final Duration WINDOW = Duration.ofMinutes(10);

    @Test
    void findStaleBoundariesAreInclusiveAtExpiryAndExclusiveAtTheWindowEnd() {
        Random random = new Random(21);
        Instant now = T0.plus(Duration.ofHours(1));
        Instant[] expiries = {now.plusMillis(1), now, now.minus(WINDOW).plusMillis(1), now.minus(WINDOW),
                now.minus(WINDOW).minusMillis(1)};
        boolean[] stale = {false, true, true, false, false};

        for (int i = 0; i < expiries.length; i++) {
            jdbc.sql("delete from result_set").update();
            store.save(new ResultSet(KEY, randomOffers(random, 2), outcomes(random),
                    expiries[i].minusSeconds(60), expiries[i]));

            assertThat(store.findStale(KEY, now, WINDOW).isPresent())
                    .as("set expiring %s, now %s, window %s", expiries[i], now, WINDOW).isEqualTo(stale[i]);
        }
    }

    @Test
    void findStaleIgnoresBuildingSetsAndOtherKeysAndReturnsTheNewestStaleSet() {
        Random random = new Random(22);
        Instant now = T0.plus(Duration.ofHours(1));
        Instant expiry = now.minusSeconds(60);
        store.save(new ResultSet(KEY, randomOffers(random, 3), outcomes(random), now.minusSeconds(400), expiry));
        List<PricedItinerary> newer = randomOffers(random, 2);
        store.save(new ResultSet(KEY, newer, outcomes(random), now.minusSeconds(300), expiry.plusSeconds(10)));
        insertBuildingSet(KEY, now.minusSeconds(100), expiry);
        store.save(new ResultSet(new SearchKey(KEY.date(), "BCN", "MAD"), randomOffers(random, 1), outcomes(random),
                now.minusSeconds(50), expiry));

        ReadySetRef ref = store.findStale(KEY, now, WINDOW).orElseThrow();

        assertThat(ref.offerCount()).isEqualTo(2);
        assertThat(store.readPage(ref, OfferFilter.NONE, com.ota.domain.Direction.FORWARD, Optional.empty(), 10)
                .offers()).containsExactlyElementsOf(OfferOrder.firstOf(newer, 10));
        assertThat(store.findReady(KEY, now)).as("a stale set is not ready").isEmpty();
        assertThat(store.findReadyById(ref.id(), now)).as("a stale set is not served by id").isEmpty();
    }

    @Test
    void deleteExpiredAtNowMinusTheWindowKeepsTheSetsUntilTheirWindowEnds() {
        Random random = new Random(23);
        Instant now = T0.plus(Duration.ofHours(1));
        Instant[] expiries = {now.minus(WINDOW).minusMillis(1), now.minus(WINDOW), now.minus(WINDOW).plusMillis(1),
                now};
        for (Instant expiry : expiries) {
            store.save(new ResultSet(KEY, randomOffers(random, 2), outcomes(random), expiry.minusSeconds(60), expiry));
        }

        int deleted = store.deleteExpired(now.minus(WINDOW));

        assertThat(deleted).as("only the sets whose expiry plus the window is not after now").isEqualTo(2);
        assertThat(count("result_set")).isEqualTo(2);
        assertThat(store.findStale(KEY, now, WINDOW)).as("the newest is stale, expiry equals now").isPresent();
        assertThat(store.findStale(KEY, now.plusMillis(1), WINDOW).orElseThrow().expiresAt())
                .isEqualTo(now.truncatedTo(java.time.temporal.ChronoUnit.MILLIS));
    }

    @Test
    void aFailedSaveLeavesNoReadySetAndNoRows() {
        Random random = new Random(13);
        List<PricedItinerary> offers = new ArrayList<>(randomOffers(random, 3));
        List<ProviderOutcome> outcomes = outcomes(random);
        // Make the last step of the save (marking the set ready) fail, after the offers were written.
        jdbc.sql("create function fail_ready() returns trigger language plpgsql as $$ "
                + "begin raise exception 'forced failure'; end $$").update();
        jdbc.sql("create trigger fail_ready_trigger before update on result_set "
                + "for each row execute function fail_ready()").update();
        try {
            assertThatThrownBy(() -> store.save(new ResultSet(KEY, offers, outcomes, T0, T0.plusSeconds(60))))
                    .isInstanceOf(RuntimeException.class);
        } finally {
            jdbc.sql("drop trigger fail_ready_trigger on result_set").update();
            jdbc.sql("drop function fail_ready()").update();
        }
        assertThat(store.findReady(KEY, T0)).isEmpty();
        assertThat(count("result_set")).isZero();
        assertThat(count("offer")).isZero();
        assertThat(count("offer_carrier")).isZero();
    }
    // ---- Helpers ----

    private static long count(String table) {
        return jdbc.sql("select count(*) from " + table).query(Long.class).single();
    }

    private static long distinctCarrierRows() {
        return jdbc.sql("select count(*) from offer_carrier c join offer o "
                        + "on o.result_set_id = c.result_set_id and o.id = c.offer_id")
                .query(Long.class).single();
    }

    private static String statusOf(UUID id) {
        return jdbc.sql("select status from result_set where id = ?").param(id).query(String.class).single();
    }

    private static void insertBuildingSet(SearchKey key, Instant createdAt, Instant expiresAt) {
        jdbc.sql("""
                        insert into result_set
                            (id, search_date, origin, destination, status, partial, offer_count, created_at, expires_at)
                        values (?, ?, ?, ?, 'building', false, 0, ?, ?)""")
                .param(UUID.randomUUID())
                .param(key.date())
                .param(key.origin())
                .param(key.destination())
                .param(createdAt.atOffset(ZoneOffset.UTC))
                .param(expiresAt.atOffset(ZoneOffset.UTC))
                .update();
    }

    /** Outcomes in provider-name order, with at least one SUCCESS and whole-millisecond durations. */
    private static List<ProviderOutcome> outcomes(Random random) {
        List<ProviderOutcome> outcomes = Stream.of(ProviderId.values())
                .map(p -> new ProviderOutcome(
                        p,
                        ProviderOutcome.Status.values()[random.nextInt(ProviderOutcome.Status.values().length)],
                        Duration.ofMillis(random.nextInt(5000))))
                .collect(Collectors.toCollection(ArrayList::new));
        if (outcomes.stream().noneMatch(o -> o.status() == ProviderOutcome.Status.SUCCESS)) {
            ProviderOutcome first = outcomes.getFirst();
            outcomes.set(0, new ProviderOutcome(first.provider(), ProviderOutcome.Status.SUCCESS, first.elapsed()));
        }
        return outcomes;
    }

    /** Offers with unique ids, few distinct prices (so ties exercise the id order) and several carriers. */
    private static List<PricedItinerary> randomOffers(Random random, int count) {
        Markup markup = new Markup(randomMarkupPercent(random));
        Set<String> ids = new HashSet<>();
        return IntStream.range(0, count)
                .mapToObj(i -> {
                    String id;
                    do {
                        id = random.ints(6 + random.nextInt(8), 0, ID_CHARS.length())
                                .mapToObj(c -> String.valueOf(ID_CHARS.charAt(c)))
                                .collect(Collectors.joining());
                    } while (!ids.add(id));
                    return pricedOffer(random, id, markup);
                })
                .toList();
    }

    private static PricedItinerary pricedOffer(Random random, String id, Markup markup) {
        int segmentCount = 1 + random.nextInt(3);
        List<FlightSegment> segments = IntStream.range(0, segmentCount)
                .mapToObj(i -> {
                    String carrier = CARRIERS.get(random.nextInt(CARRIERS.size()));
                    Instant departure = T0.plus(Duration.ofHours(24 + 6L * i)).plusMillis(random.nextInt(1000));
                    return new FlightSegment(
                            carrier,
                            "Carrier " + carrier,
                            carrier + (100 + random.nextInt(900)),
                            AIRPORTS.get(i),
                            AIRPORTS.get(i + 1),
                            departure,
                            departure.plus(Duration.ofHours(2)));
                })
                .toList();
        Money base = new Money(BigDecimal.valueOf(10_000L * (1 + random.nextInt(5)) + random.nextInt(3), 2), "EUR");
        ProviderOffer offer = new ProviderOffer(
                ProviderId.values()[random.nextInt(ProviderId.values().length)], "offer-" + id, segments, base);
        return new PricedItinerary(id, offer, base, markup.percent(), new Money(BigDecimal.ZERO, "EUR"), markup.applyTo(base));
    }

    /** A percent in 0..100 without trailing zeros, e.g. 0, 5, 7.5, 12.25, 3.125, 100. */
    private static BigDecimal randomMarkupPercent(Random random) {
        int scale = random.nextInt(4);
        BigDecimal percent = BigDecimal.valueOf(random.nextInt(100 * (int) Math.pow(10, scale) + 1), scale);
        BigDecimal stripped = percent.stripTrailingZeros();
        return stripped.scale() < 0 ? stripped.setScale(0) : stripped;
    }
}
