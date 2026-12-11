package com.ota.mock.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;

import com.ota.mock.MockApplication;

/** Startup example: a mock context without one or both volume settings fails and names the variables. */
class MockVolumeStartupTest {

    private static final String MIN = "MOCK_MIN_ITINERARIES_PER_DAY";
    private static final String MAX = "MOCK_MAX_ITINERARIES_PER_DAY";

    @Test
    void contextWithoutBothSettingsFailsNamingBothVariables() {
        assertThat(startFailureMessage("", "")).contains(MIN).contains(MAX);
    }

    @Test
    void contextWithoutMinFailsNamingOnlyMin() {
        assertThat(startFailureMessage("", "20")).contains(MIN).doesNotContain(MAX);
    }

    @Test
    void contextWithoutMaxFailsNamingOnlyMax() {
        assertThat(startFailureMessage("10", "")).contains(MAX).doesNotContain(MIN);
    }

    /** Command-line values override any environment variable, so the result does not depend on the machine. */
    private static String startFailureMessage(String min, String max) {
        SpringApplicationBuilder builder = new SpringApplicationBuilder(MockApplication.class)
                .web(WebApplicationType.NONE);
        String[] args = {"--mock.provider-id=ALPHA", "--mock.format=JSON", "--mock.seed=42",
                "--mock.min-itineraries-per-day=" + min, "--mock.max-itineraries-per-day=" + max};
        return rootMessages(catchThrowable(builder, args));
    }

    private static Throwable catchThrowable(SpringApplicationBuilder builder, String... args) {
        try {
            builder.run(args).close();
        } catch (Throwable t) {
            return t;
        }
        throw new AssertionError("the context started although a volume setting is missing");
    }

    private static String rootMessages(Throwable failure) {
        StringBuilder messages = new StringBuilder();
        for (Throwable t = failure; t != null; t = t.getCause()) {
            messages.append(t.getMessage()).append('\n');
        }
        return messages.toString();
    }
}
