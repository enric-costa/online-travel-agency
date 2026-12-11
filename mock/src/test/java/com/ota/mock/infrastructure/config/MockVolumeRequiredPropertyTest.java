package com.ota.mock.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.SplittableRandom;
import java.util.stream.LongStream;
import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class MockVolumeRequiredPropertyTest {

    private static final long MASTER_SEED = 20260506L;
    private static final int CASES = 150;
    private static final String MIN_VAR = "MOCK_MIN_ITINERARIES_PER_DAY";
    private static final String MAX_VAR = "MOCK_MAX_ITINERARIES_PER_DAY";
    private static final List<String> MISSING = java.util.Arrays.asList(null, "", " ", "   ", "\t", "\n", " \t\n ");

    /** A seed and the generated pair, where a null or blank value means missing. */
    record Case(long seed, String min, String max) {
        @Override
        public String toString() {
            return "seed=" + seed + ", min=" + show(min) + ", max=" + show(max);
        }

        private static String show(String value) {
            return value == null ? "null" : "'" + value.replace("\t", "\\t").replace("\n", "\\n") + "'";
        }
    }

    static Stream<Case> cases() {
        SplittableRandom master = new SplittableRandom(MASTER_SEED);
        return LongStream.generate(master::nextLong).limit(CASES).mapToObj(seed -> {
            SplittableRandom random = new SplittableRandom(seed);
            // 0: only min missing, 1: only max missing, 2: both missing
            int shape = random.nextInt(3);
            String min = shape == 1 ? present(random) : missing(random);
            String max = shape == 0 ? present(random) : missing(random);
            return new Case(seed, min, max);
        });
    }

    private static String missing(SplittableRandom random) {
        return MISSING.get(random.nextInt(MISSING.size()));
    }

    private static String present(SplittableRandom random) {
        String value = Integer.toString(random.nextInt(1, 1_000_001));
        return random.nextBoolean() ? value : " " + value + "\t";
    }

    private static boolean isMissing(String value) {
        return value == null || value.isBlank();
    }

    /**
     * Feature: 005_configurable_mock_volume, Property 1: Both settings are required
     *
     * <p><b>Validates: Requirements 1.1, 1.2, 1.3</b>
     */
    @ParameterizedTest(name = "Feature: 005_configurable_mock_volume, Property 1: Both settings are required [{0}]")
    @MethodSource("cases")
    void bothSettingsAreRequired(Case c) {
        String context = c.toString();

        assertThatThrownBy(() -> MockConfiguration.parseVolume(c.min(), c.max()))
                .as(context)
                .isInstanceOf(IllegalStateException.class)
                .satisfies(e -> {
                    String message = e.getMessage();
                    assertThat(message.contains(MIN_VAR)).as(context + ": names min").isEqualTo(isMissing(c.min()));
                    assertThat(message.contains(MAX_VAR)).as(context + ": names max").isEqualTo(isMissing(c.max()));
                });
    }
}
