package com.ota.mock.domain;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.SplittableRandom;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Pins the legacy catalogue (generation without volume settings) with a SHA-256 fingerprint per seed and window.
 * The expected fingerprints in {@code legacy-catalogue-fingerprints.properties} were generated from the code
 * before spec 005. The default run only compares; the resource is rewritten only with
 * {@code -Dmock.fingerprint.regenerate=true} and the {@link #regenerate()} test.
 */
class LegacyCatalogueFingerprintPropertyTest {

    private static final String RESOURCE = "legacy-catalogue-fingerprints.properties";
    private static final Path SOURCE_RESOURCE = Path.of("src/test/resources", RESOURCE);
    private static final long MASTER_SEED = 20260505L;
    private static final int SEEDS = 150;
    private static final int LONG_WINDOW_EVERY = 10;
    private static final List<Integer> WINDOW_DAYS_FOR_ALL = List.of(1, 7);
    private static final int LONG_WINDOW_DAYS = 31;

    /** A seed and a Catalogue Window; the string form is the resource key and appears in test names. */
    record Case(long seed, CatalogueWindow window) {
        @Override
        public String toString() {
            return "seed=" + seed + ", window=" + window.startDate() + "+" + window.days() + "d";
        }
    }

    static List<Case> allCases() {
        SplittableRandom random = new SplittableRandom(MASTER_SEED);
        long[] seeds = LongStream.concat(LongStream.of(0L, 1L, -1L, 42L, Long.MAX_VALUE, Long.MIN_VALUE),
                LongStream.generate(random::nextLong)).limit(SEEDS).toArray();
        return IntStream.range(0, seeds.length)
                .boxed()
                .flatMap(index -> {
                    LocalDate start = LocalDate.of(2026, 1, 1).plusDays(random.nextInt(730));
                    Stream<Integer> days = WINDOW_DAYS_FOR_ALL.stream();
                    if (index % LONG_WINDOW_EVERY == 0) {
                        days = Stream.concat(days, Stream.of(LONG_WINDOW_DAYS));
                    }
                    return days.map(d -> new Case(seeds[index], new CatalogueWindow(start, d)));
                })
                .toList();
    }

    static Stream<Case> cases() {
        return allCases().stream();
    }

    /** Canonical rendering: id, segments with all fields, prices in enum order, defect. */
    static String render(FlightCatalogue catalogue) {
        return catalogue.itineraries().stream()
                .map(LegacyCatalogueFingerprintPropertyTest::render)
                .collect(Collectors.joining("\n"));
    }

    private static String render(CatalogueItinerary itinerary) {
        String segments = itinerary.segments().stream()
                .map(s -> String.join(",", s.carrierCode(), s.carrierName(), s.flightNumber(), s.origin(),
                        s.destination(), s.departure().toString(), s.arrival().toString()))
                .collect(Collectors.joining(";"));
        String prices = java.util.Arrays.stream(ProviderId.values())
                .filter(itinerary.priceByProvider()::containsKey)
                .map(p -> p.name() + "=" + itinerary.priceByProvider().get(p).amount().toPlainString()
                        + " " + itinerary.priceByProvider().get(p).currency())
                .collect(Collectors.joining(";"));
        return String.join("|", itinerary.itineraryId(), segments, prices, itinerary.defect().name());
    }

    static String fingerprint(Case c) {
        try {
            String rendered = render(CatalogueGenerator.generate(c.seed(), c.window()));
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(rendered.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Properties expected() {
        Properties properties = new Properties();
        try (InputStream in = LegacyCatalogueFingerprintPropertyTest.class.getClassLoader()
                .getResourceAsStream(RESOURCE)) {
            assertThat(in).as("test resource %s", RESOURCE).isNotNull();
            properties.load(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return properties;
    }

    // Feature: 005_configurable_mock_volume, Property 1: Unset settings keep the legacy catalogue
    // Validates: Requirements 1.2, 3.5
    @ParameterizedTest(name = "Feature: 005_configurable_mock_volume, Property 1: Unset settings keep the legacy catalogue [{0}]")
    @MethodSource("cases")
    void legacyCatalogueMatchesThePinnedFingerprint(Case c) {
        assertThat(fingerprint(c))
                .as("fingerprint of the legacy catalogue for %s", c)
                .isEqualTo(expected().getProperty(c.toString()));
    }

    @Test
    void resourceHoldsExactlyTheSampledCases() {
        assertThat(expected().stringPropertyNames())
                .containsExactlyInAnyOrderElementsOf(allCases().stream().map(Case::toString).toList());
    }

    /** Rewrites the expected fingerprints from the current generator. Never runs in the default build. */
    @Test
    @EnabledIfSystemProperty(named = "mock.fingerprint.regenerate", matches = "true")
    void regenerate() throws IOException {
        Map<String, String> sorted = allCases().stream()
                .collect(Collectors.toMap(Case::toString, LegacyCatalogueFingerprintPropertyTest::fingerprint,
                        (a, b) -> a, java.util.TreeMap::new));
        String content = "# SHA-256 of the canonical rendering of CatalogueGenerator.generate(seed, window),\n"
                + "# generated from the code before spec 005. Regenerate only with\n"
                + "# -Dmock.fingerprint.regenerate=true -Dtest=LegacyCatalogueFingerprintPropertyTest#regenerate\n"
                + sorted.entrySet().stream()
                        .map(e -> e.getKey().replace(" ", "\\ ").replace(",", "\\,").replace("=", "\\=")
                                + "=" + e.getValue())
                        .collect(Collectors.joining("\n", "", "\n"));
        Files.createDirectories(SOURCE_RESOURCE.getParent());
        Files.writeString(SOURCE_RESOURCE, content);
    }
}
