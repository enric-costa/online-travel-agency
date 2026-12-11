package com.ota.infrastructure.provider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ota.domain.FlightSegment;
import com.ota.domain.Money;
import com.ota.domain.ProviderId;
import com.ota.domain.ProviderOffer;
import com.ota.domain.ProviderParsingException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class BetaXmlParserTest {

    private final BetaXmlParser parser = new BetaXmlParser();

    private static String fixture(String name) {
        try (var in = BetaXmlParserTest.class.getResourceAsStream("/providers/beta/" + name)) {
            if (in == null) {
                throw new IllegalStateException("Missing fixture " + name);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Test
    void parsesSingleFlight() {
        List<ProviderOffer> offers = parser.parse(fixture("valid-single.xml"));

        assertThat(offers).hasSize(1);
        ProviderOffer offer = offers.getFirst();
        assertThat(offer.provider()).isEqualTo(ProviderId.BETA);
        assertThat(offer.offerId()).isEqualTo("B-1");
        assertThat(offer.price()).isEqualTo(new Money(new java.math.BigDecimal("123.45"), "EUR"));
        assertThat(offer.segments()).containsExactly(new FlightSegment("IB", "Iberia", "IB3170", "BCN", "MAD",
                Instant.parse("2030-11-15T08:30:00Z"), Instant.parse("2030-11-15T09:55:00Z")));
    }

    @Test
    void ordersConnectionSegmentsBySeqNotDocumentOrder() {
        List<ProviderOffer> offers = parser.parse(fixture("valid-connection.xml"));

        assertThat(offers).hasSize(1);
        assertThat(offers.getFirst().price().amount()).isEqualByComparingTo("200.00");
        assertThat(offers.getFirst().segments())
                .extracting(FlightSegment::flightNumber, FlightSegment::origin, FlightSegment::destination)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("IB3170", "BCN", "MAD"),
                        org.assertj.core.groups.Tuple.tuple("BA479", "MAD", "LHR"));
    }

    @Test
    void emptyResultsYieldsEmptyList() {
        assertThat(parser.parse(fixture("empty-results.xml"))).isEmpty();
    }

    @Test
    void doctypeWithExternalEntityIsRejectedWithoutResolvingIt() {
        assertThatThrownBy(() -> parser.parse(fixture("doctype-external-entity.xml")))
                .isInstanceOfSatisfying(ProviderParsingException.class, e -> {
                    assertThat(e.provider()).isEqualTo(ProviderId.BETA);
                    assertThat(e.getMessage()).doesNotContain("root:");
                });
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "malformed-ill-formed.xml",
            "malformed-wrong-root.xml",
            "malformed-missing-element.xml",
            "malformed-missing-seq.xml",
            "malformed-duplicate-seq.xml",
            "malformed-bad-datetime.xml",
            "malformed-bad-minor.xml",
            "malformed-empty-body.xml"
    })
    void malformedPayloadFailsWholePayloadNamingProvider(String name) {
        assertThatThrownBy(() -> parser.parse(fixture(name)))
                .isInstanceOfSatisfying(ProviderParsingException.class, e -> {
                    assertThat(e.provider()).isEqualTo(ProviderId.BETA);
                    assertThat(e.getMessage()).isNotBlank();
                });
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "malformed-missing-element.xml:Route/Destination",
            "malformed-missing-seq.xml:@seq",
            "malformed-duplicate-seq.xml:@seq",
            "malformed-bad-datetime.xml:Times/Departure",
            "malformed-bad-minor.xml:@minor"
    })
    void errorNamesOffendingFieldAndLocation(String nameAndField) {
        String[] parts = nameAndField.split(":");

        assertThatThrownBy(() -> parser.parse(fixture(parts[0])))
                .isInstanceOfSatisfying(ProviderParsingException.class, e -> {
                    assertThat(e.getMessage()).contains(parts[1]);
                    assertThat(e.location()).hasValueSatisfying(l -> assertThat(l).contains("B-1"));
                });
    }

    @Test
    void badDateTimeErrorQuotesTheOffendingValue() {
        assertThatThrownBy(() -> parser.parse(fixture("malformed-bad-datetime.xml")))
                .isInstanceOf(ProviderParsingException.class)
                .hasMessageContaining("2030-11-15 08:30");
    }
}
