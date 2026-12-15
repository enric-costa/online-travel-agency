package com.ota.infrastructure.search;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.test.util.ReflectionTestUtils;

import com.ota.domain.BlockedCountries;
import com.ota.domain.FakeFlightProvider;
import com.ota.domain.FlightProvider;
import com.ota.domain.FuelSurchargePolicy;
import com.ota.domain.ProviderId;

/**
 * Wiring of {@code pricing.fuel-surcharge.blocked-countries} and {@code pricing.fuel-surcharge.amount}:
 * defaults, accepted values and startup failure naming the setting and the rejected value
 * (requirements 2.3 to 2.9, 9.5).
 */
class FuelSurchargeWiringTest {

    private static final String BLOCKED = "pricing.fuel-surcharge.blocked-countries";
    private static final String AMOUNT = "pricing.fuel-surcharge.amount";

    @Test
    void blocklistIsEmptyAndAmountIs45ByDefault() {
        runner().run(context -> {
            assertThat(context).hasNotFailed();
            BlockedCountries blocked = context.getBean(BlockedCountries.class);
            assertThat(List.of("ES", "FR", "US")).noneMatch(blocked::contains);
            assertThat(amountOf(context.getBean(FuelSurchargePolicy.class))).isEqualByComparingTo("45.00");
        });
    }

    @Test
    void configuredCountriesAndAmountAreAccepted() {
        runner().withPropertyValues(BLOCKED + "=ES,FR", AMOUNT + "=12.50").run(context -> {
            assertThat(context).hasNotFailed();
            BlockedCountries blocked = context.getBean(BlockedCountries.class);
            assertThat(blocked.contains("ES")).isTrue();
            assertThat(blocked.contains("FR")).isTrue();
            assertThat(blocked.contains("DE")).isFalse();
            assertThat(amountOf(context.getBean(FuelSurchargePolicy.class))).isEqualByComparingTo("12.50");
        });
    }

    @Test
    void lowerCaseAndPaddedCodesAreNormalised() {
        runner().withPropertyValues(BLOCKED + "= es , Fr ").run(context -> {
            assertThat(context).hasNotFailed();
            BlockedCountries blocked = context.getBean(BlockedCountries.class);
            assertThat(blocked.contains("ES")).isTrue();
            assertThat(blocked.contains("FR")).isTrue();
        });
    }

    @Test
    void duplicatesAreAccepted() {
        runner().withPropertyValues(BLOCKED + "=ES,es, ES ").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(BlockedCountries.class).contains("ES")).isTrue();
        });
    }

    @Test
    void zeroAmountIsAccepted() {
        runner().withPropertyValues(AMOUNT + "=0").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(amountOf(context.getBean(FuelSurchargePolicy.class))).isEqualByComparingTo("0.00");
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"ZZZ", "P"})
    void startupFailsNamingTheSettingAndValueWhenACountryCodeIsInvalid(String value) {
        runner().withPropertyValues(BLOCKED + "=ES," + value)
                .run(context -> assertThat(context).hasFailed().getFailure()
                        .hasStackTraceContaining(BLOCKED)
                        .hasStackTraceContaining(value));
    }

    @ParameterizedTest
    @ValueSource(strings = {"-1", "45.001", "abc"})
    void startupFailsNamingTheSettingAndValueWhenTheAmountIsInvalid(String value) {
        runner().withPropertyValues(AMOUNT + "=" + value)
                .run(context -> assertThat(context).hasFailed().getFailure()
                        .hasStackTraceContaining(AMOUNT)
                        .hasStackTraceContaining(value));
    }

    private static ApplicationContextRunner runner() {
        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withUserConfiguration(SearchConfiguration.class);
        for (ProviderId id : List.of(ProviderId.ALPHA, ProviderId.BETA, ProviderId.GAMMA)) {
            runner = runner.withBean("provider-" + id, FlightProvider.class,
                    () -> FakeFlightProvider.returning(id, List.of()));
        }
        return runner;
    }

    private static BigDecimal amountOf(FuelSurchargePolicy policy) {
        return (BigDecimal) ReflectionTestUtils.getField(policy, "amount");
    }
}
