package com.ota.mock.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class DailyVolumeTest {

    @ParameterizedTest
    @CsvSource({"1, 1", "1, 1000000", "1000000, 1000000"})
    void acceptsValidRanges(int min, int max) {
        DailyVolume volume = new DailyVolume(min, max);

        assertThat(volume.min()).isEqualTo(min);
        assertThat(volume.max()).isEqualTo(max);
    }

    @ParameterizedTest
    @CsvSource({"0, 1", "-1, 5", "5, 4", "1, 1000001"})
    void rejectsInvalidRanges(int min, int max) {
        assertThatThrownBy(() -> new DailyVolume(min, max)).isInstanceOf(IllegalArgumentException.class);
    }
}
