package com.ota.infrastructure.search;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import com.ota.domain.FakeFlightProvider;
import com.ota.domain.FlightProvider;
import com.ota.domain.ProviderId;
import com.ota.domain.SearchFlights;

/**
 * Wiring of the layover validation settings: defaults, configured values and startup failure
 * naming the setting and the rejected value (requirements 4.1 to 4.7, 10.7).
 */
class ValidationWiringTest {

    @Test
    void layoverThresholdsDefaultToThirtyMinutesAndTwelveHours() {
        runner().run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(SearchFlights.class);
            ValidationProperties properties = context.getBean(ValidationProperties.class);
            assertThat(properties.minLayover()).isEqualTo(Duration.ofMinutes(30));
            assertThat(properties.maxLayover()).isEqualTo(Duration.ofHours(12));
        });
    }

    @Test
    void configuredValuesAreAccepted() {
        runner().withPropertyValues("validation.min-layover=PT0S", "validation.max-layover=PT6H")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    ValidationProperties properties = context.getBean(ValidationProperties.class);
                    assertThat(properties.minLayover()).isEqualTo(Duration.ZERO);
                    assertThat(properties.maxLayover()).isEqualTo(Duration.ofHours(6));
                });
    }

    @Test
    void equalMinAndMaxAreAccepted() {
        runner().withPropertyValues("validation.min-layover=PT1H", "validation.max-layover=PT1H")
                .run(context -> assertThat(context).hasNotFailed());
    }

    @ParameterizedTest
    @CsvSource({
            "validation.min-layover, -PT1M, PT-1M",
            "validation.max-layover, PT0S, PT0S",
            "validation.max-layover, -PT1H, PT-1H",
            "validation.min-layover, soon, soon",
            "validation.max-layover, forever, forever"})
    void startupFailsNamingTheSettingAndTheValue(String setting, String value, String reportedValue) {
        runner().withPropertyValues(setting + "=" + value)
                .run(context -> assertThat(context).hasFailed().getFailure()
                        .hasStackTraceContaining(setting)
                        .hasStackTraceContaining(reportedValue));
    }

    @Test
    void startupFailsNamingBothSettingsAndValuesWhenMaxIsShorterThanMin() {
        runner().withPropertyValues("validation.min-layover=PT2H", "validation.max-layover=PT1H")
                .run(context -> assertThat(context).hasFailed().getFailure()
                        .hasStackTraceContaining("validation.min-layover")
                        .hasStackTraceContaining("validation.max-layover")
                        .hasStackTraceContaining("PT2H")
                        .hasStackTraceContaining("PT1H"));
    }

    @Test
    void defaultMaxFailsWhenOnlyMinExceedsIt() {
        runner().withPropertyValues("validation.min-layover=PT13H")
                .run(context -> assertThat(context).hasFailed().getFailure()
                        .hasStackTraceContaining("validation.min-layover")
                        .hasStackTraceContaining("validation.max-layover")
                        .hasStackTraceContaining("PT13H"));
    }

    private static ApplicationContextRunner runner() {
        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withUserConfiguration(SearchConfiguration.class);
        for (ProviderId id : ProviderId.values()) {
            runner = runner.withBean("provider-" + id, FlightProvider.class,
                    () -> FakeFlightProvider.returning(id, List.of()));
        }
        return runner;
    }
}
