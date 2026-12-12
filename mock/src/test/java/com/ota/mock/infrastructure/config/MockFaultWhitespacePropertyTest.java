package com.ota.mock.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.SplittableRandom;
import java.util.stream.LongStream;
import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import com.ota.mock.domain.FaultPolicy;

class MockFaultWhitespacePropertyTest {

    private static final long MASTER_SEED = 20260509L;
    private static final int CASES = 150;
    private static final List<String> PERCENTS = List.of("", "0", "100", "0.5", "12.25", "99.99", "100.0", "7");

    /** Four well-formed unpadded settings plus the seed that produced them and their paddings. */
    record Case(long seed, String min, String max, String percent, String faultSeed, String[] pads) {
        @Override
        public String toString() {
            return "seed=" + seed + ", min='" + min + "', max='" + max + "', percent='" + percent
                    + "', faultSeed='" + faultSeed + "'";
        }
    }

    static Stream<Case> cases() {
        SplittableRandom master = new SplittableRandom(MASTER_SEED);
        return LongStream.generate(master::nextLong).limit(CASES).mapToObj(seed -> {
            SplittableRandom random = new SplittableRandom(seed);
            long min = random.nextLong(0, FaultPolicy.MAX_LATENCY_MILLIS + 1);
            long max = random.nextLong(min, FaultPolicy.MAX_LATENCY_MILLIS + 1);
            String minText = random.nextInt(5) == 0 ? "" : Long.toString(min);
            String maxText = random.nextInt(5) == 0 ? "" : Long.toString(max);
            // Blank max defaults to 0, so keep the pair well formed.
            if (maxText.isEmpty()) {
                minText = random.nextBoolean() ? "" : "0";
            }
            String percent = PERCENTS.get(random.nextInt(PERCENTS.size()));
            String faultSeed = random.nextInt(5) == 0 ? "" : Long.toString(random.nextLong());
            String[] pads = new String[8];
            for (int i = 0; i < pads.length; i++) {
                pads[i] = padding(random);
            }
            return new Case(seed, minText, maxText, percent, faultSeed, pads);
        });
    }

    private static String padding(SplittableRandom random) {
        String alphabet = " \t";
        StringBuilder builder = new StringBuilder();
        int length = random.nextInt(0, 5);
        for (int i = 0; i < length; i++) {
            builder.append(alphabet.charAt(random.nextInt(alphabet.length())));
        }
        return builder.toString();
    }

    /**
     * Feature: 009_mock_latency_and_failures, Property 2: Whitespace around fault settings is ignored
     *
     * <p><b>Validates: Requirements 1.9</b>
     */
    @ParameterizedTest(name = "Feature: 009_mock_latency_and_failures, Property 2: Whitespace around fault settings is ignored [{0}]")
    @MethodSource("cases")
    void whitespaceAroundFaultSettingsIsIgnored(Case c) {
        FaultPolicy unpadded = MockConfiguration.parseFaultPolicy(c.min(), c.max(), c.percent(), c.faultSeed());

        FaultPolicy padded = MockConfiguration.parseFaultPolicy(
                c.pads()[0] + c.min() + c.pads()[1],
                c.pads()[2] + c.max() + c.pads()[3],
                c.pads()[4] + c.percent() + c.pads()[5],
                c.pads()[6] + c.faultSeed() + c.pads()[7]);

        assertThat(padded).as(c.toString()).isEqualTo(unpadded);
    }
}
