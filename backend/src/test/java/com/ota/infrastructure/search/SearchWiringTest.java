package com.ota.infrastructure.search;

import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.ExecutorService;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.test.util.ReflectionTestUtils;

import com.ota.domain.FakeFlightProvider;
import com.ota.domain.FlightProvider;
import com.ota.domain.FlightSearch;
import com.ota.domain.Markup;
import com.ota.domain.ProviderId;
import com.ota.domain.SearchFlights;
import com.ota.infrastructure.provider.ProvidersConfiguration;

/**
 * Wiring of {@link SearchFlights}: provider order, default and overridden timeout, startup
 * validation of {@code search.provider-timeout} and executor lifecycle (requirements 4.1, 4.5,
 * 5.2, 5.5, 8.3).
 */
class SearchWiringTest {

    private static final FlightSearch SEARCH = new FlightSearch("BCN", "MAD", LocalDate.of(2026, 1, 3));

    @Test
    void searchFlightsIsWiredWithTheThreeRealProvidersInOrder() {
        new ApplicationContextRunner()
                .withUserConfiguration(ProvidersConfiguration.class, SearchConfiguration.class)
                .withPropertyValues(
                        "providers.alpha-base-url=http://127.0.0.1:1",
                        "providers.beta-base-url=http://127.0.0.1:1",
                        "providers.gamma-base-url=http://127.0.0.1:1")
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(SearchFlights.class);
                    assertThat(configuredProviderIds(context.getBean(SearchFlights.class)))
                            .containsExactly(ProviderId.ALPHA, ProviderId.BETA, ProviderId.GAMMA);
                });
    }

    @Test
    void providersAreSortedByIdWhateverTheirRegistrationOrder() {
        runner(ProviderId.GAMMA, ProviderId.ALPHA, ProviderId.BETA).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(SearchFlights.class).search(SEARCH).outcomes())
                    .extracting(outcome -> outcome.provider())
                    .containsExactly(ProviderId.ALPHA, ProviderId.BETA, ProviderId.GAMMA);
        });
    }

    @Test
    void defaultTimeoutIsSixSeconds() {
        runner(ProviderId.ALPHA, ProviderId.BETA, ProviderId.GAMMA).run(context ->
                assertThat(timeoutOf(context.getBean(SearchFlights.class))).isEqualTo(Duration.ofSeconds(6)));
    }

    @Test
    void timeoutCanBeOverridden() {
        runner(ProviderId.ALPHA, ProviderId.BETA, ProviderId.GAMMA)
                .withPropertyValues("search.provider-timeout=PT2S")
                .run(context ->
                        assertThat(timeoutOf(context.getBean(SearchFlights.class))).isEqualTo(Duration.ofSeconds(2)));
    }

    @Test
    void markupDefaultsToFivePercentAndCanBeOverridden() {
        runner(ProviderId.ALPHA, ProviderId.BETA, ProviderId.GAMMA).run(context ->
                assertThat(markupOf(context.getBean(SearchFlights.class)).percent()).isEqualByComparingTo("5"));
        runner(ProviderId.ALPHA, ProviderId.BETA, ProviderId.GAMMA)
                .withPropertyValues("pricing.markup-percent=10")
                .run(context ->
                        assertThat(markupOf(context.getBean(SearchFlights.class)).percent()).isEqualByComparingTo("10"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"-1", "100.01", "abc"})
    void startupFailsNamingTheSettingWhenTheMarkupIsInvalid(String value) {
        runner(ProviderId.ALPHA, ProviderId.BETA, ProviderId.GAMMA)
                .withPropertyValues("pricing.markup-percent=" + value)
                .run(context -> assertThat(context).hasFailed().getFailure()
                        .hasStackTraceContaining("pricing.markup-percent")
                        .hasStackTraceContaining(value));
    }

    @Test
    void budgetMarkupDefaultsToTwelvePercentAndCanBeOverridden() {
        runner(ProviderId.ALPHA, ProviderId.BETA, ProviderId.GAMMA).run(context ->
                assertThat(budgetMarkupOf(context.getBean(SearchFlights.class)).percent()).isEqualByComparingTo("12"));
        runner(ProviderId.ALPHA, ProviderId.BETA, ProviderId.GAMMA)
                .withPropertyValues("pricing.budget-markup-percent=15")
                .run(context -> {
                    SearchFlights searchFlights = context.getBean(SearchFlights.class);
                    assertThat(budgetMarkupOf(searchFlights).percent()).isEqualByComparingTo("15");
                    assertThat(markupOf(searchFlights).percent()).isEqualByComparingTo("5");
                });
    }

    @ParameterizedTest
    @ValueSource(strings = {"-1", "100.01", "abc"})
    void startupFailsNamingTheSettingWhenTheBudgetMarkupIsInvalid(String value) {
        runner(ProviderId.ALPHA, ProviderId.BETA, ProviderId.GAMMA)
                .withPropertyValues("pricing.budget-markup-percent=" + value)
                .run(context -> assertThat(context).hasFailed().getFailure()
                        .hasStackTraceContaining("pricing.budget-markup-percent")
                        .hasStackTraceContaining(value));
    }

    @ParameterizedTest
    @ValueSource(strings = {"PT0S", "-PT1S"})
    void startupFailsNamingTheSettingWhenTheTimeoutIsNotPositive(String value) {
        runner(ProviderId.ALPHA, ProviderId.BETA, ProviderId.GAMMA)
                .withPropertyValues("search.provider-timeout=" + value)
                .run(context -> assertThat(context).hasFailed().getFailure()
                        .rootCause()
                        .hasMessageContaining("search.provider-timeout"));
    }

    @Test
    void executorIsClosedWhenTheContextCloses() {
        ExecutorService[] executor = new ExecutorService[1];
        runner(ProviderId.ALPHA, ProviderId.BETA, ProviderId.GAMMA).run(context -> {
            executor[0] = context.getBean(ExecutorService.class);
            assertThat(executor[0].isShutdown()).isFalse();
        });
        assertThat(executor[0].isShutdown()).isTrue();
    }

    private static ApplicationContextRunner runner(ProviderId... ids) {
        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withUserConfiguration(SearchConfiguration.class);
        for (ProviderId id : ids) {
            runner = runner.withBean("provider-" + id, FlightProvider.class,
                    () -> FakeFlightProvider.returning(id, List.of()));
        }
        return runner;
    }

    @SuppressWarnings("unchecked")
    private static List<ProviderId> configuredProviderIds(SearchFlights searchFlights) {
        return ((List<FlightProvider>) ReflectionTestUtils.getField(searchFlights, "providers")).stream()
                .map(FlightProvider::id)
                .toList();
    }

    private static Markup markupOf(SearchFlights searchFlights) {
        Object policy = ReflectionTestUtils.getField(searchFlights, "markupPolicy");
        return (Markup) ReflectionTestUtils.getField(policy, "standard");
    }

    private static Markup budgetMarkupOf(SearchFlights searchFlights) {
        Object policy = ReflectionTestUtils.getField(searchFlights, "markupPolicy");
        return (Markup) ReflectionTestUtils.getField(policy, "budget");
    }

    private static Duration timeoutOf(SearchFlights searchFlights) {
        return (Duration) ReflectionTestUtils.getField(searchFlights, "providerTimeout");
    }
}
