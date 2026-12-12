package com.ota.mock.infrastructure.config;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;

import com.ota.mock.domain.FaultPolicy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/** Example tests for the fault settings of {@link MockConfiguration}. */
class MockFaultConfigurationTest {

    @Test
    void allDefaultsGiveNoFaultsAndSeed42() {
        FaultPolicy policy = MockConfiguration.parseFaultPolicy(null, null, null, null);

        assertThat(policy.minLatencyMillis()).isZero();
        assertThat(policy.maxLatencyMillis()).isZero();
        assertThat(policy.failurePercent()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(policy.seed()).isEqualTo(42L);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"  ", "\t"})
    void eachVariableMissingOrBlankUsesItsDefault(String blank) {
        FaultPolicy policy = MockConfiguration.parseFaultPolicy("100", "200", "10", "7");

        assertThat(MockConfiguration.parseFaultPolicy(blank, "200", "10", "7").minLatencyMillis()).isZero();
        assertThat(MockConfiguration.parseFaultPolicy("0", blank, "10", "7").maxLatencyMillis()).isZero();
        assertThat(MockConfiguration.parseFaultPolicy("100", "200", blank, "7").failurePercent())
                .isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(MockConfiguration.parseFaultPolicy("100", "200", "10", blank).seed()).isEqualTo(42L);
        assertThat(policy.seed()).isEqualTo(7L);
    }

    @Test
    void loneMaximumGivesRangeFromZero() {
        FaultPolicy policy = MockConfiguration.parseFaultPolicy(null, "500", null, null);

        assertThat(policy.minLatencyMillis()).isZero();
        assertThat(policy.maxLatencyMillis()).isEqualTo(500L);
    }

    @Test
    void loneMinimumAboveDefaultMaximumIsRejectedNamingBothVariables() {
        assertThatThrownBy(() -> MockConfiguration.parseFaultPolicy("100", null, null, null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("MOCK_MIN_LATENCY_MS")
                .hasMessageContaining("MOCK_MAX_LATENCY_MS")
                .hasMessageContaining("100");
    }

    @Test
    void decimalPercentIsAccepted() {
        FaultPolicy policy = MockConfiguration.parseFaultPolicy(null, null, "0.5", null);

        assertThat(policy.failurePercent()).isEqualByComparingTo(new BigDecimal("0.5"));
    }

    @Test
    void startupLogsEffectiveFaultSettingsOnce() {
        Logger logger = (Logger) LoggerFactory.getLogger(MockConfiguration.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        Level previous = logger.getLevel();
        logger.setLevel(Level.INFO);
        try {
            MockProperties properties = new MockProperties("alpha", "json", null, null, null, "1", "2",
                    "100", "300", "0.5", "9");

            new MockConfiguration().faultPolicy(properties);

            assertThat(appender.list).hasSize(1);
            assertThat(appender.list.get(0).getFormattedMessage())
                    .contains("100", "300", "0.5", "9");
        } finally {
            logger.detachAppender(appender);
            logger.setLevel(previous);
        }
    }
}
