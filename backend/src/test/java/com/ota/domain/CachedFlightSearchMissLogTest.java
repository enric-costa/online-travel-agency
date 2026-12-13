package com.ota.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The miss line of {@link CachedFlightSearch}: one INFO line per streamed miss in a stable key=value format. */
class CachedFlightSearchMissLogTest {

    private static final Instant START = Instant.parse("2030-01-01T00:00:00Z");
    private static final FlightSearch SEARCH = new FlightSearch("mad", "bcn", LocalDate.of(2030, 2, 1));

    private final List<ResultSet> saved = new ArrayList<>();
    private final List<UUID> ids = new ArrayList<>();

    @Test
    @DisplayName("a miss logs the key, offers received per Provider, offers stored and the phase durations; a hit logs no miss line")
    void logsOneMissLine() {
        List<PricedItinerary> offers = List.of(itinerary("I-1", ProviderId.ALPHA), itinerary("I-2", ProviderId.ALPHA),
                itinerary("I-3", ProviderId.GAMMA));
        FlightSearcher live = new FlightSearcher() {
            @Override
            public AggregatedResult search(FlightSearch search) {
                return new AggregatedResult(offers, List.of(
                        outcome(ProviderId.ALPHA), outcome(ProviderId.BETA), outcome(ProviderId.GAMMA)));
            }
        };
        CachedFlightSearch cached = new CachedFlightSearch(live, new Store(), new ResultTtl(Duration.ofMinutes(5),
                Duration.ofSeconds(30)), 10, Clock.fixed(START, ZoneOffset.UTC));

        List<String> lines = capturedInfo(() -> {
            cached.firstPage(SEARCH, OfferFilter.NONE);
            cached.firstPage(SEARCH, OfferFilter.NONE);
        });

        List<String> misses = lines.stream().filter(m -> m.startsWith("Search miss ")).toList();
        assertThat(misses).hasSize(1);
        assertThat(misses.getFirst()).matches("Search miss key=2030-02-01:MAD-BCN received_alpha=2 received_beta=0 "
                + "received_gamma=1 stored=3 fetch_staging_ms=\\d+ dedup_ready_ms=\\d+ first_page_ms=\\d+");
        assertThat(lines.stream().filter(m -> m.startsWith("Search answered source=")).toList()).hasSize(2);
    }

    private static List<String> capturedInfo(Runnable action) {
        Logger logger = Logger.getLogger(CachedFlightSearch.class.getName());
        List<LogRecord> records = new CopyOnWriteArrayList<>();
        Handler handler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                records.add(record);
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        Level previous = logger.getLevel();
        logger.setLevel(Level.ALL);
        logger.addHandler(handler);
        try {
            action.run();
        } finally {
            logger.removeHandler(handler);
            logger.setLevel(previous);
        }
        return records.stream().filter(r -> r.getLevel() == Level.INFO).map(LogRecord::getMessage).toList();
    }

    private static ProviderOutcome outcome(ProviderId provider) {
        return new ProviderOutcome(provider, ProviderOutcome.Status.SUCCESS, Duration.ofMillis(10));
    }

    private static PricedItinerary itinerary(String id, ProviderId provider) {
        FlightSegment segment = new FlightSegment("IB", "Iberia", "IB100", "MAD", "BCN",
                Instant.parse("2030-02-01T08:00:00Z"), Instant.parse("2030-02-01T10:00:00Z"));
        Money base = new Money(BigDecimal.valueOf(100, 2), "EUR");
        ProviderOffer offer = new ProviderOffer(provider, "o-" + id, List.of(segment), base);
        return new PricedItinerary(id, offer, base, BigDecimal.ZERO, base);
    }

    /** Minimal store: ready sets by key, pages are the whole set. */
    private final class Store implements ResultStore {

        @Override
        public Optional<ReadySetRef> findReady(SearchKey key, Instant now) {
            for (int i = saved.size() - 1; i >= 0; i--) {
                ResultSet set = saved.get(i);
                if (set.key().equals(key) && now.isBefore(set.expiresAt())) {
                    return Optional.of(new ReadySetRef(ids.get(i), set.outcomes(), set.offers().size(), set.expiresAt()));
                }
            }
            return Optional.empty();
        }

        @Override
        public Optional<ReadySetRef> findStale(SearchKey key, Instant now, Duration window) {
            return Optional.empty();
        }

        @Override
        public Optional<ReadySetRef> findReadyById(UUID id, Instant now) {
            return Optional.empty();
        }

        @Override
        public StoredPage readPage(ReadySetRef set, OfferFilter filter, Direction direction,
                Optional<SortPosition> from, int limit) {
            return new StoredPage(OfferOrder.firstOf(saved.get(ids.indexOf(set.id())).offers(), limit), false);
        }

        @Override
        public UUID save(ResultSet set) {
            saved.add(set);
            UUID id = UUID.randomUUID();
            ids.add(id);
            return id;
        }

        @Override
        public ResultSetWriter begin(SearchKey key, Instant now) {
            return new BufferingResultSetWriter(key, this::save);
        }
    }
}
