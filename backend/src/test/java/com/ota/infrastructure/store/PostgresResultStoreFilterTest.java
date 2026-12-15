package com.ota.infrastructure.store;

import static org.assertj.core.api.Assertions.assertThat;

import com.ota.domain.Direction;
import com.ota.domain.FlightSegment;
import com.ota.domain.Money;
import com.ota.domain.OfferFilter;
import com.ota.domain.PricedItinerary;
import com.ota.domain.ProviderId;
import com.ota.domain.ProviderOffer;
import com.ota.domain.ProviderOutcome;
import com.ota.domain.ReadySetRef;
import com.ota.domain.ResultSet;
import com.ota.domain.SearchKey;
import com.ota.domain.StoredPage;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Adapter examples of spec 014 for the filtered page query, against a real Postgres. */
@Testcontainers
class PostgresResultStoreFilterTest {

    private static final SearchKey KEY = new SearchKey(LocalDate.of(2030, 1, 1), "MAD", "BCN");
    private static final Instant T0 = Instant.parse("2030-01-01T10:00:00Z");
    private static final Instant EXPIRES = T0.plus(Duration.ofMinutes(10));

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

    /** <b>Validates: Requirements 2.3, 3.3, 13.1</b> */
    @DisplayName("Feature: 014_search_filters_and_ui, max price is inclusive")
    @Test
    void maxPriceKeepsOffersAtOrBelowIt() {
        ReadySetRef set = saved(
                offer("a", "100.00", "AA"), offer("b", "200.00", "AA"), offer("c", "300.00", "AA"));

        assertThat(ids(read(set, new OfferFilter(Optional.of(new BigDecimal("200")), Set.of()))))
                .containsExactly("a", "b");
    }

    /** <b>Validates: Requirements 3.3, 13.1</b> */
    @DisplayName("Feature: 014_search_filters_and_ui, a carrier matches on any segment")
    @Test
    void carrierMatchesAnySegment() {
        ReadySetRef set = saved(
                offer("first", "100.00", "AA", "BB"),
                offer("second", "110.00", "CC", "AA"),
                offer("other", "120.00", "CC"));

        assertThat(ids(read(set, carriers("AA")))).containsExactly("first", "second");
        assertThat(ids(read(set, carriers("BB")))).containsExactly("first");
    }

    /** <b>Validates: Requirements 3.4, 13.1</b> */
    @DisplayName("Feature: 014_search_filters_and_ui, an offer matching two requested carriers is returned once")
    @Test
    void offerMatchingTwoCarriersIsReturnedOnce() {
        ReadySetRef set = saved(
                offer("both", "100.00", "AA", "BB"),
                offer("aa", "110.00", "AA"),
                offer("bb", "120.00", "BB"),
                offer("cc", "130.00", "CC"));

        StoredPage page = store.readPage(set, carriers("AA", "BB"), Direction.FORWARD, Optional.empty(), 10);

        assertThat(ids(page)).containsExactly("both", "aa", "bb");
        assertThat(page.hasMore()).isFalse();
    }

    /** <b>Validates: Requirements 2.3, 2.6, 13.1</b> */
    @DisplayName("Feature: 014_search_filters_and_ui, max price 0 keeps only free offers")
    @Test
    void maxPriceZeroKeepsOnlyFreeOffers() {
        ReadySetRef set = saved(offer("free", "0.00", "AA"), offer("paid", "0.01", "AA"));

        assertThat(ids(read(set, new OfferFilter(Optional.of(BigDecimal.ZERO), Set.of()))))
                .containsExactly("free");
        ReadySetRef onlyPaid = saved(offer("paid", "0.01", "AA"));
        assertThat(ids(read(onlyPaid, new OfferFilter(Optional.of(BigDecimal.ZERO), Set.of())))).isEmpty();
    }

    /** <b>Validates: Requirements 4.3, 13.1</b> */
    @DisplayName("Feature: 014_search_filters_and_ui, a filter matching nothing gives an empty page")
    @Test
    void filterMatchingNothingGivesEmptyPage() {
        ReadySetRef set = saved(offer("a", "100.00", "AA"));

        for (OfferFilter filter : List.of(
                carriers("ZZ"),
                carriers("ZZ", "YY"),
                new OfferFilter(Optional.of(new BigDecimal("99.99")), Set.of()),
                new OfferFilter(Optional.of(new BigDecimal("500")), Set.of("ZZ")))) {
            for (Direction direction : Direction.values()) {
                Optional<com.ota.domain.SortPosition> from = direction == Direction.FORWARD
                        ? Optional.empty()
                        : Optional.of(new com.ota.domain.SortPosition(new BigDecimal("1000.00"), "zzz"));
                assertThat(store.readPage(set, filter, direction, from, 10))
                        .as("%s %s", direction, filter)
                        .isEqualTo(new StoredPage(List.of(), false));
            }
        }
    }

    // ---- Helpers ----

    private static OfferFilter carriers(String... codes) {
        return new OfferFilter(Optional.empty(), Set.of(codes));
    }

    private static StoredPage read(ReadySetRef set, OfferFilter filter) {
        return store.readPage(set, filter, Direction.FORWARD, Optional.empty(), 50);
    }

    private static List<String> ids(StoredPage page) {
        return page.offers().stream().map(PricedItinerary::itineraryId).toList();
    }

    private static ReadySetRef saved(PricedItinerary... offers) {
        List<ProviderOutcome> outcomes = Stream.of(ProviderId.values())
                .map(p -> new ProviderOutcome(p, ProviderOutcome.Status.SUCCESS, Duration.ofMillis(10)))
                .toList();
        UUID id = store.save(new ResultSet(KEY, List.of(offers), outcomes, T0, EXPIRES));
        return store.findReadyById(id, T0).orElseThrow();
    }

    private static PricedItinerary offer(String id, String price, String... carrierCodes) {
        Instant departure = T0.plus(Duration.ofHours(24));
        List<FlightSegment> segments = Stream.of(carrierCodes)
                .map(c -> new FlightSegment(c, "Carrier " + c, c + "100", "MAD", "BCN",
                        departure, departure.plus(Duration.ofHours(2))))
                .toList();
        Money money = new Money(new BigDecimal(price), "EUR");
        ProviderOffer offer = new ProviderOffer(ProviderId.values()[0], "offer-" + id, segments, money);
        return new PricedItinerary(id, offer, money, BigDecimal.ZERO, new Money(BigDecimal.ZERO, "EUR"), money);
    }
}
