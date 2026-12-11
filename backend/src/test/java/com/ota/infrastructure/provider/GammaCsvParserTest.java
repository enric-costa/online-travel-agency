package com.ota.infrastructure.provider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.ota.domain.FlightSegment;
import com.ota.domain.Money;
import com.ota.domain.ProviderId;
import com.ota.domain.ProviderOffer;
import com.ota.domain.ProviderParsingException;

/** Fixture-based tests of {@link GammaCsvParser}: Requirements 5.x, 7.1-7.4 and 11.1-11.2. */
class GammaCsvParserTest {

    private static final Instant DEPARTURE_1 = Instant.parse("2026-06-01T08:00:00Z");
    private static final Instant ARRIVAL_1 = Instant.parse("2026-06-01T10:30:00Z");

    private final GammaCsvParser parser = new GammaCsvParser();

    @Test
    void parsesSingleFlightOffer() {
        List<ProviderOffer> offers = parser.parse(fixture("valid-single.csv"));

        assertThat(offers).containsExactly(new ProviderOffer(ProviderId.GAMMA, "G-1",
                List.of(new FlightSegment("IB", "Iberia", "IB3456", "MAD", "BCN", DEPARTURE_1, ARRIVAL_1)),
                new Money(new BigDecimal("120.50"), "EUR")));
    }

    @Test
    void parsesConnectionInTravelOrder() {
        List<ProviderOffer> offers = parser.parse(fixture("connection.csv"));

        assertThat(offers).hasSize(1);
        assertThat(offers.getFirst().segments()).containsExactly(
                new FlightSegment("IB", "Iberia", "IB3456", "MAD", "BCN", DEPARTURE_1, ARRIVAL_1),
                new FlightSegment("VY", "Vueling", "VY1234", "BCN", "LHR",
                        Instant.parse("2026-06-01T12:00:00Z"), Instant.parse("2026-06-01T15:45:00Z")));
    }

    @Test
    void headerOnlyGivesEmptyList() {
        assertThat(parser.parse(fixture("header-only.csv"))).isEmpty();
    }

    @Test
    void readsQuotedFieldsAndPercentEscapes() {
        List<ProviderOffer> offers = parser.parse(fixture("quoted-fields.csv"));

        assertThat(offers).hasSize(1);
        assertThat(offers.getFirst().offerId()).isEqualTo("G,3");
        assertThat(offers.getFirst().segments().getFirst().carrierName()).isEqualTo("Iberia \"Air\", S.A.");
    }

    @Test
    void acceptsCrLfLineEnds() {
        List<ProviderOffer> offers = parser.parse(fixture("valid-single.csv").replace("\n", "\r\n"));

        assertThat(offers).hasSize(1);
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
            "malformed-empty-body.csv|empty payload|",
            "malformed-wrong-header.csv|invalid header|line 1",
            "malformed-field-count.csv|expected 4 fields but found 3|line 2",
            "malformed-unterminated-quote.csv|unterminated quoted field|line 2",
            "malformed-bad-percent.csv|percent escape|line 2",
            "malformed-bad-epoch.csv|invalid departure 'soon'|line 2",
            "malformed-bad-price.csv|invalid total '12x.50'|line 2",
            "malformed-short-flight-number.csv|invalid flight number 'I'|line 2"})
    void malformedPayloadIsRejected(String fixtureName, String expectedMessagePart, String expectedLocation) {
        assertThatThrownBy(() -> parser.parse(fixture(fixtureName)))
                .isInstanceOfSatisfying(ProviderParsingException.class, e -> {
                    assertThat(e.provider()).isEqualTo(ProviderId.GAMMA);
                    assertThat(e.getMessage()).contains(expectedMessagePart);
                    assertThat(e.location()).isEqualTo(java.util.Optional.ofNullable(expectedLocation));
                });
    }

    @Test
    void oneBadRecordFailsTheWholePayload() {
        String payload = fixture("valid-single.csv") + "G-2,12x.50,EUR,IB3456:Iberia:MAD:BCN:1780300800:1780309800\n";

        assertThatThrownBy(() -> parser.parse(payload)).isInstanceOf(ProviderParsingException.class);
    }

    private static String fixture(String name) {
        try (var in = GammaCsvParserTest.class.getResourceAsStream("/providers/gamma/" + name)) {
            if (in == null) {
                throw new IllegalStateException("Missing fixture " + name);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
