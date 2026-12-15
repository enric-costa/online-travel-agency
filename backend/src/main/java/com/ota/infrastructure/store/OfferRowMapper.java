package com.ota.infrastructure.store;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;

import com.ota.domain.FlightSegment;
import com.ota.domain.Money;
import com.ota.domain.PricedItinerary;
import com.ota.domain.ProviderId;
import com.ota.domain.ProviderOffer;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Maps a {@link PricedItinerary} to and from an {@code offer} row. The segments are kept as a
 * {@code jsonb} document, written and read field by field so the stored form does not depend on
 * Jackson's type conventions. Carriers are not part of the row: they go to {@code offer_carrier}.
 */
final class OfferRowMapper {

    static final String SELECT_COLUMNS =
            "id, final_price, base_price, currency, markup_percent, surcharge, provider, provider_offer_id, segments";

    private final JsonMapper json = JsonMapper.builder().build();

    String segmentsJson(List<FlightSegment> segments) {
        ArrayNode array = json.createArrayNode();
        segments.forEach(s -> {
            ObjectNode node = array.addObject();
            node.put("carrierCode", s.carrierCode());
            node.put("carrierName", s.carrierName());
            node.put("flightNumber", s.flightNumber());
            node.put("origin", s.origin());
            node.put("destination", s.destination());
            node.put("departure", s.departure().toString());
            node.put("arrival", s.arrival().toString());
        });
        return array.toString();
    }

    /** The distinct carrier codes of the offer, in segment order. */
    List<String> carriersOf(PricedItinerary offer) {
        return offer.offer().segments().stream().map(FlightSegment::carrierCode).distinct().toList();
    }

    PricedItinerary fromRow(ResultSet rs) throws SQLException {
        String currency = rs.getString("currency");
        Money base = new Money(rs.getBigDecimal("base_price"), currency);
        Money finalPrice = new Money(rs.getBigDecimal("final_price"), currency);
        ProviderOffer offer = new ProviderOffer(
                ProviderId.valueOf(rs.getString("provider")),
                rs.getString("provider_offer_id"),
                segmentsFrom(rs.getString("segments")),
                base);
        return new PricedItinerary(rs.getString("id"), offer, base, markupPercent(rs),
                new Money(rs.getBigDecimal("surcharge"), currency), finalPrice);
    }

    private static BigDecimal markupPercent(ResultSet rs) throws SQLException {
        // The column has scale 3; drop the padding zeros so "5" is read back as 5, not 5.000.
        BigDecimal percent = rs.getBigDecimal("markup_percent").stripTrailingZeros();
        return percent.scale() < 0 ? percent.setScale(0) : percent;
    }

    private List<FlightSegment> segmentsFrom(String text) {
        try {
            JsonNode root = json.readTree(text);
            return Stream.iterate(0, i -> i + 1)
                    .limit(root.size())
                    .map(root::get)
                    .map(OfferRowMapper::segmentFrom)
                    .toList();
        } catch (JacksonException e) {
            throw new IllegalStateException("stored segments are not valid JSON", e);
        }
    }

    private static FlightSegment segmentFrom(JsonNode n) {
        return new FlightSegment(
                n.get("carrierCode").asString(),
                n.get("carrierName").asString(),
                n.get("flightNumber").asString(),
                n.get("origin").asString(),
                n.get("destination").asString(),
                Instant.parse(n.get("departure").asString()),
                Instant.parse(n.get("arrival").asString()));
    }
}
