package com.ota.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;
import java.util.stream.LongStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Property 5 of spec 015 on the in-memory store used by the domain tests. It pins the semantics the fake must keep
 * to stay a faithful stand-in for the Postgres adapter.
 */
class FakeStoreStaleEligibilityPropertyTest {

    private static final int CASES = 150;
    private static final SearchKey KEY = new SearchKey(LocalDate.of(2030, 1, 1), "MAD", "BCN");
    private static final Instant T0 = Instant.parse("2030-01-01T10:00:00Z");
    private static final List<ProviderOutcome> OUTCOMES = List.of(
            new ProviderOutcome(ProviderId.ALPHA, ProviderOutcome.Status.SUCCESS, Duration.ofMillis(10)));

    static LongStream seeds() {
        return LongStream.rangeClosed(1, CASES);
    }

    /**
     * <b>Validates: Requirements 4.2, 4.6, 4.8, 5.3</b>
     */
    @DisplayName("Feature: 015_cache_stampede_and_stale_policy, Property 5: Stale eligibility follows the window")
    @ParameterizedTest(name = "Feature: 015_cache_stampede_and_stale_policy, Property 5: Stale eligibility "
            + "follows the window (fake store) [seed={0}]")
    @MethodSource("seeds")
    void staleEligibilityFollowsTheWindow(long seed) {
        Random random = new Random(seed);
        Duration window = Duration.ofMillis(seed % 10 == 0 ? 0 : random.nextInt(900_000));
        Instant now = T0.plusMillis(random.nextInt(1_000_000));
        List<Duration> offsets = List.of(
                Duration.ZERO, Duration.ofMillis(1), Duration.ofMillis(-1),
                window.negated(), window.negated().plusMillis(1), window.negated().minusMillis(1),
                Duration.ofMillis(random.nextInt(2_000_000) - 1_000_000));

        offsets.forEach(offset -> {
            Instant expiry = now.plus(offset);
            FakeStore store = new FakeStore();
            store.save(new ResultSet(KEY, List.of(), OUTCOMES, expiry.minus(Duration.ofHours(1)), expiry));

            boolean expected = !expiry.isAfter(now) && expiry.isAfter(now.minus(window));
            assertThat(store.findStale(KEY, now, window).isPresent())
                    .as("expiry %s, now %s, window %s (seed %d)", expiry, now, window, seed)
                    .isEqualTo(expected);
            if (expiry.isAfter(now)) {
                assertThat(store.findStale(KEY, now, window)).as("within TTL (seed %d)", seed).isEmpty();
            }
        });
    }

    /** Minimal in-memory store: only the lookups of this property are meaningful. */
    private static final class FakeStore implements ResultStore {
        private final List<ResultSet> saved = new ArrayList<>();
        private final List<UUID> ids = new ArrayList<>();

        @Override
        public Optional<ReadySetRef> findReady(SearchKey key, Instant now) {
            return newest(key, set -> now.isBefore(set.expiresAt()));
        }

        @Override
        public Optional<ReadySetRef> findStale(SearchKey key, Instant now, Duration window) {
            return newest(key, set -> !now.isBefore(set.expiresAt()) && set.expiresAt().isAfter(now.minus(window)));
        }

        private Optional<ReadySetRef> newest(SearchKey key, java.util.function.Predicate<ResultSet> eligible) {
            for (int i = saved.size() - 1; i >= 0; i--) {
                ResultSet set = saved.get(i);
                if (set.key().equals(key) && eligible.test(set)) {
                    return Optional.of(new ReadySetRef(ids.get(i), set.outcomes(), set.offers().size(),
                            set.expiresAt()));
                }
            }
            return Optional.empty();
        }

        @Override
        public Optional<ReadySetRef> findReadyById(UUID id, Instant now) {
            throw new UnsupportedOperationException();
        }

        @Override
        public StoredPage readPage(ReadySetRef set, OfferFilter filter, Direction direction,
                Optional<SortPosition> from, int limit) {
            throw new UnsupportedOperationException();
        }

        @Override
        public ResultSetWriter begin(SearchKey key, java.time.Instant now) {
            return new BufferingResultSetWriter(key, this::save);
        }

        @Override
        public UUID save(ResultSet set) {
            saved.add(set);
            UUID id = UUID.randomUUID();
            ids.add(id);
            return id;
        }
    }
}
