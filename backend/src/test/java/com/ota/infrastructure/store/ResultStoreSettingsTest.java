package com.ota.infrastructure.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Random;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

/**
 * Settings of the result store: defaults and the validation of TTLs, cleanup interval, page size and cursor secret.
 * Property 7: invalid settings fail with their name and value (requirements 4.5 to 4.7, 6.4, 6.5, 9.1).
 */
class ResultStoreSettingsTest {

    private static final int CASES = 200;
    private static final String TTL = "result-store.complete-ttl";
    private static final String BOUND = "result-store.page-size";

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(ResultStoreProperties.class)
    static class PropertiesOnly {
    }

    @Test
    void defaultsAreFiveMinutesThirtySecondsAndTwentyFive() {
        new ApplicationContextRunner().withUserConfiguration(PropertiesOnly.class).run(context -> {
            ResultStoreProperties properties = context.getBean(ResultStoreProperties.class);
            assertThat(properties.enabled()).isTrue();
            assertThat(properties.completeTtl()).isEqualTo(Duration.ofMinutes(5));
            assertThat(properties.partialTtl()).isEqualTo(Duration.ofSeconds(30));
            assertThat(properties.pageSize()).isEqualTo(25);
            assertThat(properties.cursorSecret()).isEqualTo("dev-only-change-me-cursor-secret");
            assertThat(properties.cleanupInterval()).isEqualTo(Duration.ofMinutes(1));
            assertThat(properties.chunkSize()).isEqualTo(1000);
            assertThat(properties.database().poolSize()).isEqualTo(10);
        });
    }

    @Test
    void invalidSizingSettingsFailNamingTheSetting() {
        for (Integer value : new Integer[] {null, 0, -1}) {
            assertThatThrownBy(() -> ResultStoreConfiguration.chunkSize(value))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("result-store.chunk-size");
            assertThatThrownBy(() -> ResultStoreConfiguration.poolSize(value))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("result-store.database.pool-size");
        }
        assertThat(ResultStoreConfiguration.chunkSize(5)).isEqualTo(5);
        assertThat(ResultStoreConfiguration.poolSize(3)).isEqualTo(3);
    }

    @Test
    void configuredValuesAreBound() {
        new ApplicationContextRunner().withUserConfiguration(PropertiesOnly.class)
                .withPropertyValues("result-store.complete-ttl=PT10M", "result-store.partial-ttl=PT5S",
                        "result-store.page-size=7", "result-store.cursor-secret=s3cret")
                .run(context -> {
                    ResultStoreProperties properties = context.getBean(ResultStoreProperties.class);
                    assertThat(properties.completeTtl()).isEqualTo(Duration.ofMinutes(10));
                    assertThat(properties.partialTtl()).isEqualTo(Duration.ofSeconds(5));
                    assertThat(properties.pageSize()).isEqualTo(7);
                    assertThat(properties.cursorSecret()).isEqualTo("s3cret");
                });
    }

    @Test
    void positiveDurationsAreAcceptedUnchanged() {
        Random random = new Random(7);
        IntStream.range(0, CASES).mapToObj(i -> Duration.ofMillis(1 + random.nextInt(1_000_000)))
                .forEach(value -> assertThat(ResultStoreConfiguration.positive(TTL, value)).isEqualTo(value));
    }

    @Test
    void zeroOrNegativeDurationsFailNamingTheSettingAndTheValue() {
        Random random = new Random(11);
        IntStream.range(0, CASES).mapToObj(i -> Duration.ofMillis(-random.nextInt(1_000_000)))
                .forEach(value -> assertThatThrownBy(() -> ResultStoreConfiguration.positive(TTL, value))
                        .isInstanceOf(IllegalStateException.class)
                        .hasMessageContaining(TTL)
                        .hasMessageContaining(value.toString()));
    }

    @Test
    void missingDurationFailsNamingTheSetting() {
        assertThatThrownBy(() -> ResultStoreConfiguration.positive("result-store.cleanup-interval", null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("result-store.cleanup-interval")
                .hasMessageContaining("missing");
    }

    @Test
    void positiveBoundsAreAcceptedUnchanged() {
        Random random = new Random(13);
        IntStream.range(0, CASES).map(i -> 1 + random.nextInt(100_000))
                .forEach(value -> assertThat(ResultStoreConfiguration.pageSize(value)).isEqualTo(value));
    }

    @Test
    void zeroOrNegativeBoundsFailNamingTheSettingAndTheValue() {
        Random random = new Random(17);
        IntStream.range(0, CASES).map(i -> -random.nextInt(100_000))
                .forEach(value -> assertThatThrownBy(() -> ResultStoreConfiguration.pageSize(value))
                        .isInstanceOf(IllegalStateException.class)
                        .hasMessageContaining(BOUND)
                        .hasMessageContaining("'" + value + "'"));
    }

    @Test
    void missingBoundFailsNamingTheSetting() {
        assertThatThrownBy(() -> ResultStoreConfiguration.pageSize(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(BOUND)
                .hasMessageContaining("missing");
    }
}
