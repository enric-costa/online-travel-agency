package com.ota.infrastructure.provider;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import org.junit.jupiter.api.Test;

import com.ota.domain.ProviderId;
import com.ota.domain.ProviderOffer;
import com.ota.domain.ProviderParsingException;

/** Fixture-based tests for {@link AlphaJsonParser}. */
class AlphaJsonParserTest {

    private final AlphaJsonParser parser = new AlphaJsonParser();

    @Test
    void parsesSingleFlight() {
        List<ProviderOffer> offers = parser.parse(fixture("valid-single.json"));

        assertThat(offers).hasSize(1);
        var offer = offers.get(0);
        assertThat(offer.provider()).isEqualTo(ProviderId.ALPHA);
        assertThat(offer.offerId()).isEqualTo("A1");
        assertThat(offer.price().amount()).isEqualByComparingTo("123.45");
        assertThat(offer.price().amount().scale()).isEqualTo(2);
        assertThat(offer.price().currency()).isEqualTo("EUR");
        assertThat(offer.segments()).singleElement().satisfies(segment -> {
            assertThat(segment.carrierCode()).isEqualTo("IB");
            assertThat(segment.carrierName()).isEqualTo("Iberia");
            assertThat(segment.flightNumber()).isEqualTo("IB3201");
            assertThat(segment.origin()).isEqualTo("MAD");
            assertThat(segment.destination()).isEqualTo("LHR");
            assertThat(segment.departure()).isEqualTo(Instant.parse("2026-03-10T08:15:00Z"));
            assertThat(segment.arrival()).isEqualTo(Instant.parse("2026-03-10T10:05:00Z"));
        });
    }

    @Test
    void parsesConnectionInTravelOrderAndIntegerPriceWithScaleTwo() {
        var offers = parser.parse(fixture("valid-connection.json"));

        assertThat(offers).singleElement().satisfies(offer -> {
            assertThat(offer.segments()).extracting(s -> s.flightNumber()).containsExactly("IB3201", "BA117");
            assertThat(offer.segments()).extracting(s -> s.destination()).containsExactly("LHR", "JFK");
            assertThat(offer.price().amount()).isEqualTo(new BigDecimal("300.00"));
        });
    }

    @Test
    void emptyListGivesEmptyResult() {
        assertThat(parser.parse(fixture("empty-list.json"))).isEmpty();
    }

    @Test
    void invalidJsonIsRejected() {
        assertParsingError("malformed-invalid-json.json", e -> assertThat(e.getMessage()).contains("not valid JSON"));
    }

    @Test
    void wrongRootIsRejectedAndNamesRoot() {
        assertParsingError("malformed-wrong-root.json", e -> {
            assertThat(e.location()).contains("$");
            assertThat(e.getMessage()).contains("root must be a JSON array");
        });
    }

    @Test
    void missingFieldIsRejectedAndNamesField() {
        assertParsingError("malformed-missing-field.json", e -> {
            assertThat(e.getMessage()).contains("flightNo");
            assertThat(e.location()).hasValueSatisfying(l -> assertThat(l).contains("legs[0]"));
        });
    }

    @Test
    void badInstantIsRejectedAndNamesFieldAndValue() {
        assertParsingError("malformed-bad-instant.json", e -> {
            assertThat(e.getMessage()).contains("departs").contains("not-a-date");
            assertThat(e.location()).hasValueSatisfying(l -> assertThat(l).endsWith(".departs"));
        });
    }

    @Test
    void nonNumericPriceIsRejectedAndNamesFieldAndValue() {
        assertParsingError("malformed-bad-price.json", e -> {
            assertThat(e.getMessage()).contains("amount").contains("abc");
            assertThat(e.location()).hasValueSatisfying(l -> assertThat(l).endsWith("price.amount"));
        });
    }

    @Test
    void priceWithMoreThanTwoDecimalsIsRejectedNotRounded() {
        assertParsingError("malformed-price-three-decimals.json", e -> {
            assertThat(e.getMessage()).contains("10.005");
            assertThat(e.location()).hasValueSatisfying(l -> assertThat(l).contains("A1"));
        });
    }

    @Test
    void oneBadOfferAmongValidOnesFailsTheWholePayload() {
        assertParsingError("malformed-one-bad-among-valid.json", e -> {
            assertThat(e.location()).hasValueSatisfying(l -> assertThat(l).startsWith("$[1]"));
            assertThat(e.getMessage()).contains("origin").contains("MADRID");
        });
    }

    @Test
    void emptyBodyIsRejected() {
        assertParsingError("malformed-empty-body.json", e -> assertThat(e.getMessage()).contains("empty payload"));
    }

    private void assertParsingError(String fixtureName, java.util.function.Consumer<ProviderParsingException> check) {
        var payload = fixture(fixtureName);
        assertThatThrownBy(() -> parser.parse(payload))
                .isInstanceOfSatisfying(ProviderParsingException.class, e -> {
                    assertThat(e.provider()).isEqualTo(ProviderId.ALPHA);
                    assertThat(e.getMessage()).contains("ALPHA");
                    check.accept(e);
                });
    }

    private static String fixture(String name) {
        try (var in = AlphaJsonParserTest.class.getResourceAsStream("/providers/alpha/" + name)) {
            if (in == null) {
                throw new IllegalStateException("Missing fixture " + name);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read fixture " + name, e);
        }
    }
}
