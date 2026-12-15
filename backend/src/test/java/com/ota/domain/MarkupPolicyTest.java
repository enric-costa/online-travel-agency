package com.ota.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Example tests of {@link MarkupPolicy} with a Fake_Directory.
 *
 * <p><b>Validates: Requirements 3.1, 3.2, 3.3, 3.4, 3.5, 9.1</b>
 */
class MarkupPolicyTest {

    private static final Markup STANDARD = new Markup(new BigDecimal("5"));
    private static final Markup BUDGET = new Markup(new BigDecimal("12"));
    private static final Instant T0 = Instant.parse("2030-01-01T08:00:00Z");

    // Lower-case data, as the port allows: the directory normalises codes in any case.
    private static final Map<String, CarrierType> TYPES = Map.of(
            "fr", CarrierType.BUDGET,
            "vy", CarrierType.BUDGET,
            "ib", CarrierType.FULL_SERVICE,
            "ba", CarrierType.FULL_SERVICE);
    private static final CarrierDirectory FAKE_DIRECTORY =
            code -> Optional.ofNullable(TYPES.get(code.strip().toLowerCase(Locale.ROOT)));

    private final List<LogRecord> warnings = new ArrayList<>();
    private final Logger julLogger = Logger.getLogger(MarkupPolicy.class.getName());
    private final Handler handler = new Handler() {
        @Override
        public void publish(LogRecord record) {
            if (record.getLevel().intValue() >= Level.WARNING.intValue()) {
                warnings.add(record);
            }
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }
    };

    @BeforeEach
    void captureWarnings() {
        julLogger.addHandler(handler);
    }

    @AfterEach
    void releaseWarnings() {
        julLogger.removeHandler(handler);
    }

    private static MarkupPolicy policy() {
        return new MarkupPolicy(STANDARD, BUDGET, FAKE_DIRECTORY);
    }

    private static ProviderOffer offer(String... carriers) {
        List<FlightSegment> segments = new ArrayList<>();
        for (int i = 0; i < carriers.length; i++) {
            Instant departure = T0.plusSeconds(i * 20_000L);
            segments.add(new FlightSegment(carriers[i], "Carrier " + i, carriers[i].strip().toUpperCase(Locale.ROOT) + (100 + i),
                    "MAD", "LHR", departure, departure.plusSeconds(7_200)));
        }
        return new ProviderOffer(ProviderId.ALPHA, "A-1", segments, new Money(new BigDecimal("100.00"), "EUR"));
    }

    @Test
    void noBudgetSegmentGetsStandardMarkup() {
        assertThat(policy().markupFor(offer("IB", "BA"))).isEqualTo(STANDARD);
    }

    @Test
    void oneBudgetSegmentAmongThreeGetsBudgetMarkup() {
        assertThat(policy().markupFor(offer("IB", "FR", "BA"))).isEqualTo(BUDGET);
    }

    @Test
    void allBudgetSegmentsGetBudgetMarkup() {
        assertThat(policy().markupFor(offer("FR", "VY", "FR"))).isEqualTo(BUDGET);
    }

    @Test
    void unknownCarrierIsNotBudgetAndIsWarnedOnceAcrossOffers() {
        MarkupPolicy policy = policy();

        assertThat(policy.markupFor(offer("ZZ"))).isEqualTo(STANDARD);
        assertThat(policy.markupFor(offer("ZZ", "IB"))).isEqualTo(STANDARD);
        assertThat(policy.markupFor(offer("IB", "ZZ"))).isEqualTo(STANDARD);

        assertThat(warnings).hasSize(1);
        assertThat(warnings.get(0).getMessage()).contains("ZZ");
    }

    @Test
    void unknownCarrierDoesNotHideBudgetSegment() {
        assertThat(policy().markupFor(offer("ZZ", "FR"))).isEqualTo(BUDGET);
    }

    @Test
    void lowerCaseDirectoryDataMatchesUpperCaseSegmentCodes() {
        assertThat(policy().markupFor(offer("fr"))).isEqualTo(BUDGET);
        assertThat(policy().markupFor(offer(" ib "))).isEqualTo(STANDARD);
        assertThat(warnings).isEmpty();
    }

    @Test
    void equalStandardAndBudgetMarkupsGiveThatMarkupEitherWay() {
        MarkupPolicy equal = new MarkupPolicy(STANDARD, new Markup(new BigDecimal("5")), FAKE_DIRECTORY);

        assertThat(equal.markupFor(offer("IB")).percent()).isEqualByComparingTo("5");
        assertThat(equal.markupFor(offer("FR")).percent()).isEqualByComparingTo("5");
    }
}
