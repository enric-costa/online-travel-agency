package com.ota.mock.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.List;
import java.util.SplittableRandom;
import java.util.stream.LongStream;
import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import com.ota.mock.domain.FaultPolicy;

class MockFaultSettingsPropertyTest {

    private static final long MASTER_SEED = 20260509L;
    private static final int CASES = 300;
    private static final String MIN_VAR = "MOCK_MIN_LATENCY_MS";
    private static final String MAX_VAR = "MOCK_MAX_LATENCY_MS";
    private static final String PERCENT_VAR = "MOCK_FAILURE_PERCENT";
    private static final String SEED_VAR = "MOCK_FAULT_SEED";

    private static final List<String> LATENCIES = List.of("", "   ", "0", "1", "100", "59999", "60000", "60001",
            "-1", "-100", " 250 ", "abc", "1.5", "12ms", "9223372036854775808");
    private static final List<String> PERCENTS = List.of("", "  ", "0", "0.0", "0.5", "1", "99.99", "100", "100.0",
            "100.01", "101", "-0.1", "-1", " 12.5 ", "abc", "5%", "1e1", "NaN");
    private static final List<String> SEEDS = List.of("", "  ", "0", "42", "-7", " 123 ", "abc", "1.5",
            "9223372036854775807");

    /** The four generated setting texts; the string form names the test and appears in messages. */
    record Case(long seed, String minLatency, String maxLatency, String percent, String faultSeed) {
        @Override
        public String toString() {
            return "seed=" + seed + ", min='" + minLatency + "', max='" + maxLatency + "', percent='" + percent
                    + "', faultSeed='" + faultSeed + "'";
        }
    }

    static Stream<Case> cases() {
        SplittableRandom master = new SplittableRandom(MASTER_SEED);
        return LongStream.generate(master::nextLong).limit(CASES).mapToObj(seed -> {
            SplittableRandom random = new SplittableRandom(seed);
            // Bias towards well-formed combinations so both outcomes are covered.
            boolean tame = random.nextInt(3) > 0;
            String min = tame ? tameLatency(random, 0, 1_000) : pick(random, LATENCIES);
            String max = tame ? tameLatency(random, 1_000, 60_000) : pick(random, LATENCIES);
            String percent = tame ? tamePercent(random) : pick(random, PERCENTS);
            String faultSeed = tame ? pick(random, List.of("", "0", "42", "-7", " 123 ")) : pick(random, SEEDS);
            return new Case(seed, min, max, percent, faultSeed);
        });
    }

    private static String pick(SplittableRandom random, List<String> values) {
        return values.get(random.nextInt(values.size()));
    }

    private static String tameLatency(SplittableRandom random, int low, int high) {
        return random.nextInt(5) == 0 ? "" : Integer.toString(random.nextInt(low, high + 1));
    }

    private static String tamePercent(SplittableRandom random) {
        return switch (random.nextInt(4)) {
            case 0 -> "";
            case 1 -> Integer.toString(random.nextInt(0, 101));
            case 2 -> random.nextInt(0, 100) + "." + random.nextInt(0, 100);
            default -> pick(random, List.of("0", "100", "100.0", "0.0"));
        };
    }

    private static boolean blank(String value) {
        return value.isBlank();
    }

    private static Long parseLong(String value) {
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static BigDecimal parseDecimal(String value) {
        try {
            return new BigDecimal(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * Feature: 009_mock_latency_and_failures, Property 1: Only well-formed fault settings are accepted
     *
     * <p><b>Validates: Requirements 1.3, 1.4, 1.5, 1.6, 1.7, 1.8, 1.10</b>
     */
    @ParameterizedTest(name = "Feature: 009_mock_latency_and_failures, Property 1: "
            + "Only well-formed fault settings are accepted [{0}]")
    @MethodSource("cases")
    void onlyWellFormedFaultSettingsAreAccepted(Case c) {
        String context = c.toString();
        Long min = blank(c.minLatency()) ? Long.valueOf(0) : parseLong(c.minLatency());
        Long max = blank(c.maxLatency()) ? Long.valueOf(0) : parseLong(c.maxLatency());
        BigDecimal percent = blank(c.percent()) ? BigDecimal.ZERO : parseDecimal(c.percent());
        Long faultSeed = blank(c.faultSeed()) ? Long.valueOf(42) : parseLong(c.faultSeed());

        boolean wellFormed = min != null && max != null && percent != null && faultSeed != null
                && min >= 0 && max >= min && max <= 60_000
                && percent.signum() >= 0 && percent.compareTo(BigDecimal.valueOf(100)) <= 0;

        if (wellFormed) {
            assertThat(MockConfiguration.parseFaultPolicy(c.minLatency(), c.maxLatency(), c.percent(), c.faultSeed()))
                    .as(context)
                    .isEqualTo(new FaultPolicy(min, max, percent, faultSeed));
            return;
        }

        assertThatThrownBy(() -> MockConfiguration.parseFaultPolicy(
                c.minLatency(), c.maxLatency(), c.percent(), c.faultSeed()))
                .as(context)
                .isInstanceOf(IllegalStateException.class)
                .satisfies(e -> {
                    String message = e.getMessage();
                    // Design check order: parse min, parse max, min bound, max below min, max bound, percent, seed.
                    if (min == null || (max != null && min < 0)) {
                        assertThat(message).as(context).contains(MIN_VAR);
                    } else if (max == null) {
                        assertThat(message).as(context).contains(MAX_VAR);
                    } else if (max < min) {
                        assertThat(message).as(context).contains(MIN_VAR, MAX_VAR);
                    } else if (max > 60_000) {
                        assertThat(message).as(context).contains(MAX_VAR);
                    } else if (percent == null || percent.signum() < 0
                            || percent.compareTo(BigDecimal.valueOf(100)) > 0) {
                        assertThat(message).as(context).contains(PERCENT_VAR);
                    } else {
                        assertThat(message).as(context).contains(SEED_VAR);
                    }
                });
    }
}
