package com.ota.infrastructure.cache;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import com.ota.domain.Direction;
import com.ota.domain.FlightProviderPort;
import com.ota.domain.FlightSearch;
import com.ota.domain.FlightSegment;
import com.ota.domain.ItineraryKey;
import com.ota.domain.OfferFilter;
import com.ota.domain.OfferPage;
import com.ota.domain.PageAnchor;
import com.ota.domain.PageRequest;
import com.ota.domain.PagedFlightProviderPort;
import com.ota.domain.ProviderOffer;
import com.ota.domain.SortPosition;

import tools.jackson.databind.json.JsonMapper;

/**
 * Keeps the offers of each search (route and date) in Postgres for a time to live, so the cache survives
 * restarts and is shared by every backend instance, and answers filters and pages in SQL. It wraps a
 * {@link FlightProviderPort} that gives the full, unfiltered set. Neither the filter nor the page reaches it,
 * so every filter and every page share one cache entry.
 *
 * <p>Offers are stored one row per offer, keyed by price then itinerary id. A page is a keyset range scan: the
 * rows after (or before) a position, {@code size + 1} of them, where the extra row tells that another page
 * exists. Its cost does not depend on how deep the page is, and ties on price are safe because the itinerary id
 * is unique. Because a position is a price and an id, not a row number, a cursor still works if the search is
 * fetched again after it expired.
 *
 * <p>The first read of a search that is not cached stores the full set, and then every answer, including that
 * one, is read from SQL, so there is a single implementation of the filter and the order. Only successful
 * answers are stored. A database failure propagates. Expired searches are deleted on the next write.
 *
 * <p>Stampede prevention: identical searches that miss together share one flight ({@link SingleFlight}), so the
 * providers are called once. That holds inside one backend instance. Across instances each one may fetch, and
 * the second write of the same search is dropped as a duplicate key. When a flight fails, everyone waiting
 * gets the same error and nothing is stored, so the next request tries again.
 */
public final class PostgresCachedFlightProvider implements PagedFlightProviderPort {

    private static final String OFFERS = "flight_search_cache_offer";

    private final FlightProviderPort delegate;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final Duration timeToLive;
    private final Clock clock;
    private final JsonMapper json = JsonMapper.builder().build();
    private final SingleFlight<FlightSearch> singleFlight = new SingleFlight<>();

    public PostgresCachedFlightProvider(FlightProviderPort delegate, JdbcTemplate jdbc,
                                        TransactionTemplate transaction, Duration timeToLive, Clock clock) {
        if (timeToLive == null || timeToLive.isZero() || timeToLive.isNegative()) {
            throw new IllegalArgumentException("timeToLive must be positive but was " + timeToLive);
        }
        this.delegate = delegate;
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.timeToLive = timeToLive;
        this.clock = clock;
    }

    @Override
    public OfferPage search(FlightSearch search, OfferFilter filter, PageRequest page) {
        if (!isCached(search, clock.instant())) {
            fillCache(search);
        }
        return readPage(search, filter, page);
    }

    /**
     * One request at a time fills the cache of a search. The others that arrive meanwhile wait for it and then
     * read what it stored, or fail with the same error if it failed. The check is repeated inside the flight,
     * because the search may have been stored between the first check and the start of this flight.
     */
    private void fillCache(FlightSearch search) {
        singleFlight.run(search, () -> {
            Instant now = clock.instant();
            if (!isCached(search, now)) {
                store(search, now);
            }
        });
    }

    private boolean isCached(FlightSearch search, Instant now) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                        select exists (select 1 from flight_search_cache
                                       where origin = ? and destination = ? and flight_date = ? and expires_at > ?)""",
                Boolean.class, search.origin(), search.destination(), search.date(), utc(now)));
    }

    private void store(FlightSearch search, Instant now) {
        List<ProviderOffer> offers = delegate.search(search);
        try {
            transaction.executeWithoutResult(status -> {
                jdbc.update("delete from flight_search_cache where expires_at <= ?", utc(now));
                jdbc.update("""
                                delete from flight_search_cache
                                where origin = ? and destination = ? and flight_date = ?""",
                        search.origin(), search.destination(), search.date());
                jdbc.update("""
                                insert into flight_search_cache (origin, destination, flight_date, expires_at)
                                values (?, ?, ?, ?)""",
                        search.origin(), search.destination(), search.date(), utc(now.plus(timeToLive)));
                jdbc.batchUpdate("insert into " + OFFERS + """
                                 (origin, destination, flight_date, price, itinerary_id, carriers, offer)
                                values (?, ?, ?, ?, ?, ?, ?::jsonb)""",
                        offers.stream().map(offer -> row(search, offer)).toList());
            });
        } catch (DuplicateKeyException e) {
            // Another request stored the same search first. Its rows are the ones to read.
            if (!isCached(search, now)) {
                throw e;
            }
        }
    }

    private Object[] row(FlightSearch search, ProviderOffer offer) {
        String[] carriers = offer.segments().stream().map(FlightSegment::carrierCode).distinct().toArray(String[]::new);
        return new Object[] {search.origin(), search.destination(), search.date(), offer.price().amount(),
                ItineraryKey.of(offer).asText(), carriers, json.writeValueAsString(offer)};
    }

    private OfferPage readPage(FlightSearch search, OfferFilter filter, PageRequest page) {
        Where where = where(search, filter);
        Optional<PageAnchor> anchor = page.anchor();
        boolean backward = anchor.map(a -> a.direction() == Direction.BACKWARD).orElse(false);

        StringBuilder sql = new StringBuilder("select offer::text, price, itinerary_id from " + OFFERS + " where ")
                .append(where.sql());
        List<Object> arguments = new ArrayList<>(where.arguments());
        anchor.ifPresent(a -> {
            sql.append(backward ? " and (price, itinerary_id) < (?, ?)" : " and (price, itinerary_id) > (?, ?)");
            arguments.add(a.position().price());
            arguments.add(a.position().itineraryId());
        });
        sql.append(backward ? " order by price desc, itinerary_id desc" : " order by price, itinerary_id");
        sql.append(" limit ?");
        arguments.add(page.size() + 1);

        List<Row> rows = new ArrayList<>(jdbc.query(sql.toString(),
                (rs, n) -> new Row(json.readValue(rs.getString(1), ProviderOffer.class),
                        new SortPosition(rs.getBigDecimal(2), rs.getString(3))),
                arguments.toArray()));
        boolean more = rows.size() > page.size();
        List<Row> pageRows = new ArrayList<>(rows.subList(0, Math.min(rows.size(), page.size())));
        if (backward) {
            pageRows = new ArrayList<>(pageRows.reversed());
        }

        Optional<PageAnchor> first = pageRows.stream().findFirst()
                .map(row -> new PageAnchor(Direction.BACKWARD, row.position()));
        Optional<PageAnchor> last = pageRows.stream().reduce((a, b) -> b)
                .map(row -> new PageAnchor(Direction.FORWARD, row.position()));
        // Moving in a direction proves the other side exists. The extra row proves the side being read.
        Optional<PageAnchor> next = backward ? last : (more ? last : Optional.empty());
        Optional<PageAnchor> previous = anchor.isEmpty() ? Optional.empty() : (backward ? (more ? first : Optional.empty()) : first);
        OptionalLong total = anchor.isEmpty() ? OptionalLong.of(count(where)) : OptionalLong.empty();
        return new OfferPage(pageRows.stream().map(Row::offer).toList(), next, previous, total);
    }

    private long count(Where where) {
        Long count = jdbc.queryForObject("select count(*) from " + OFFERS + " where " + where.sql(), Long.class,
                where.arguments().toArray());
        return count == null ? 0 : count;
    }

    private static Where where(FlightSearch search, OfferFilter filter) {
        StringBuilder sql = new StringBuilder("origin = ? and destination = ? and flight_date = ?");
        List<Object> arguments = new ArrayList<>(List.of(search.origin(), search.destination(), search.date()));
        filter.maxPrice().ifPresent(max -> {
            sql.append(" and price <= ?");
            arguments.add(max);
        });
        if (!filter.carriers().isEmpty()) {
            sql.append(" and carriers && ?::text[]");
            arguments.add(filter.carriers().toArray(String[]::new));
        }
        return new Where(sql.toString(), arguments);
    }

    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    /** The conditions of a query: the search and the filter. */
    private record Where(String sql, List<Object> arguments) {
    }

    private record Row(ProviderOffer offer, SortPosition position) {
    }
}
