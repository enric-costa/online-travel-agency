package com.ota.mock.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.SplittableRandom;
import java.util.stream.LongStream;
import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import com.ota.mock.domain.DailyVolume;

class MockVolumeRangePropertyTest {

    private static final long MASTER_SEED = 20260505L;
    private static final int CASES = 150;
    private static final int UPPER = 1_000_000;
    private static final String MIN_VAR = "MOCK_MIN_ITINERARIES_PER_DAY";
    private static final String MAX_VAR = "MOCK_MAX_ITINERARIES_PER_DAY";
    private static final List<Integer> INTERESTING = List.of(Integer.MIN_VALUE, Integer.MIN_VALUE + 1, -1_000_000,
            -1, 0, 1, 2, 10, 999_999, UPPER, UPPER + 1, 1_000_002, 2_000_000, Integer.MAX_VALUE - 1,
            Integer.MAX_VALUE);

    /** A seed and the generated (min, max) pair; the string form names the test and appears in messages. */
    record Case(long seed, int min, int max) {
        @Override
        public String toString() {
            return "seed=" + seed + ", min=" + min + ", max=" + max;
        }
    }

    static Stream<Case> cases() {
        SplittableRandom master = new SplittableRandom(MASTER_SEED);
        return LongStream.generate(master::nextLong).limit(CASES).mapToObj(seed -> {
            SplittableRandom random = new SplittableRandom(seed);
            return new Case(seed, value(random), value(random));
        });
    }

    private static int value(SplittableRandom random) {
        return switch (random.nextInt(4)) {
            case 0 -> INTERESTING.get(random.nextInt(INTERESTING.size()));
            case 1 -> random.nextInt(-5, 6);
            case 2 -> random.nextInt(UPPER - 5, UPPER + 6);
            default -> random.nextInt();
        };
    }

    /**
     * Feature: 005_configurable_mock_volume, Property 7: Only well-formed ranges are accepted
     *
     * <p><b>Validates: Requirements 1.4, 1.5, 1.6, 1.7</b>
     */
    @ParameterizedTest(name = "Feature: 005_configurable_mock_volume, Property 7: Only well-formed ranges are accepted [{0}]")
    @MethodSource("cases")
    void onlyWellFormedRangesAreAccepted(Case c) {
        String context = c.toString();
        boolean wellFormed = 1 <= c.min() && c.min() <= c.max() && c.max() <= UPPER;

        if (wellFormed) {
            assertThat(MockConfiguration.parseVolume(Integer.toString(c.min()), Integer.toString(c.max())))
                    .as(context)
                    .isEqualTo(new DailyVolume(c.min(), c.max()));
            return;
        }

        // Design check order: minimum bound, then max below min, then maximum bound.
        assertThatThrownBy(() -> MockConfiguration.parseVolume(Integer.toString(c.min()), Integer.toString(c.max())))
                .as(context)
                .isInstanceOf(IllegalStateException.class)
                .satisfies(e -> {
                    String message = e.getMessage();
                    if (c.min() < 1) {
                        assertThat(message).as(context).contains(MIN_VAR);
                    } else if (c.max() < c.min()) {
                        assertThat(message).as(context).contains(MIN_VAR, MAX_VAR);
                    } else {
                        assertThat(message).as(context).contains(MAX_VAR);
                    }
                });
    }
}
