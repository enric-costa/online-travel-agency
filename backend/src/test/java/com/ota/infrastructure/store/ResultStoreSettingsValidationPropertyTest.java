package com.ota.infrastructure.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Random;
import org.junit.jupiter.api.Test;

/**
 * Property 8: invalid settings fail with their name.
 *
 * <p><b>Validates: Requirements 7.3, 7.4</b>
 */
class ResultStoreSettingsValidationPropertyTest {

    private static final int CASES = 200;
    private static final String STALE_WINDOW = "result-store.stale-window";
    private static final String SINGLE_FLIGHT_WAIT = "result-store.single-flight-wait";

    @Test
    void negativeStaleWindowFailsWithNameAndValue() {
        Random random = new Random(8_001L);
        for (int i = 0; i < CASES; i++) {
            Duration value = Duration.ofMillis(-(1 + random.nextInt(1_000_000_000)));
            assertThatThrownBy(() -> ResultStoreConfiguration.nonNegative(STALE_WINDOW, value))
                    .as("stale-window %s", value)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining(STALE_WINDOW)
                    .hasMessageContaining(value.toString());
        }
    }

    @Test
    void nonPositiveSingleFlightWaitFailsWithNameAndValue() {
        Random random = new Random(8_002L);
        for (int i = 0; i < CASES; i++) {
            Duration value = i % 5 == 0
                    ? Duration.ZERO
                    : Duration.ofMillis(-(1 + random.nextInt(1_000_000_000)));
            assertThatThrownBy(() -> ResultStoreConfiguration.positive(SINGLE_FLIGHT_WAIT, value))
                    .as("single-flight-wait %s", value)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining(SINGLE_FLIGHT_WAIT)
                    .hasMessageContaining(value.toString());
        }
    }

    @Test
    void missingSettingsFailWithTheirName() {
        assertThatThrownBy(() -> ResultStoreConfiguration.positive(SINGLE_FLIGHT_WAIT, null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(SINGLE_FLIGHT_WAIT)
                .hasMessageContaining("missing");
        assertThatThrownBy(() -> ResultStoreConfiguration.nonNegative(STALE_WINDOW, null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(STALE_WINDOW)
                .hasMessageContaining("missing");
    }

    @Test
    void validValuesPassThrough() {
        Random random = new Random(8_003L);
        for (int i = 0; i < CASES; i++) {
            Duration positive = Duration.ofMillis(1 + random.nextInt(1_000_000_000));
            assertThat(ResultStoreConfiguration.positive(SINGLE_FLIGHT_WAIT, positive)).isEqualTo(positive);
            assertThat(ResultStoreConfiguration.nonNegative(STALE_WINDOW, positive)).isEqualTo(positive);
        }
        assertThat(ResultStoreConfiguration.nonNegative(STALE_WINDOW, Duration.ZERO)).isEqualTo(Duration.ZERO);
    }
}
