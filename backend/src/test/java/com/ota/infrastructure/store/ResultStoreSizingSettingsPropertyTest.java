package com.ota.infrastructure.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Random;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

/**
 * Property 6: invalid sizing settings fail startup with their name.
 *
 * <p><b>Validates: Requirements 6.3, 9.2</b>
 */
class ResultStoreSizingSettingsPropertyTest {

    private static final int CASES = 200;
    private static final String CHUNK_SIZE = "result-store.chunk-size";
    private static final String POOL_SIZE = "result-store.database.pool-size";

    @Test
    void invalidChunkSizeFailsNamingTheSetting() {
        assertInvalidFailsNamingTheSetting(9_001L, ResultStoreConfiguration::chunkSize, CHUNK_SIZE);
    }

    @Test
    void invalidPoolSizeFailsNamingTheSetting() {
        assertInvalidFailsNamingTheSetting(9_002L, ResultStoreConfiguration::poolSize, POOL_SIZE);
    }

    @Test
    void positiveValuesPassThrough() {
        Random random = new Random(9_003L);
        for (int i = 0; i < CASES; i++) {
            int value = 1 + random.nextInt(1_000_000);
            assertThat(ResultStoreConfiguration.chunkSize(value)).isEqualTo(value);
            assertThat(ResultStoreConfiguration.poolSize(value)).isEqualTo(value);
        }
    }

    private static void assertInvalidFailsNamingTheSetting(long seed, Function<Integer, Integer> validator,
            String name) {
        Random random = new Random(seed);
        for (int i = 0; i < CASES; i++) {
            Integer value = switch (i % 3) {
                case 0 -> null;
                case 1 -> 0;
                default -> -(1 + random.nextInt(Integer.MAX_VALUE));
            };
            assertThatThrownBy(() -> validator.apply(value))
                    .as("%s = %s", name, value)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining(name);
        }
    }
}
