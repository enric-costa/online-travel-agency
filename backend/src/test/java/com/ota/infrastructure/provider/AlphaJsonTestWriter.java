package com.ota.infrastructure.provider;

import com.ota.domain.FlightSegment;
import com.ota.domain.ProviderOffer;
import java.util.List;
import java.util.function.UnaryOperator;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Test-only writer for the Alpha wire format: a JSON array of itineraries with {@code id}, {@code price.amount}
 * (JSON number), {@code price.currency} and {@code legs[]} (ISO-8601 UTC instants). Independent of the
 * production parser.
 */
public final class AlphaJsonTestWriter {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private AlphaJsonTestWriter() {
    }

    public static String write(List<ProviderOffer> offers) {
        return write(offers, UnaryOperator.identity());
    }

    /** {@code codeRewrite} is applied to carrier and airport codes, e.g. to lower-case them. */
    public static String write(List<ProviderOffer> offers, UnaryOperator<String> codeRewrite) {
        ArrayNode root = MAPPER.createArrayNode();
        offers.forEach(offer -> root.add(offerNode(offer, codeRewrite)));
        return MAPPER.writeValueAsString(root);
    }

    private static ObjectNode offerNode(ProviderOffer offer, UnaryOperator<String> codeRewrite) {
        ObjectNode node = MAPPER.createObjectNode();
        node.put("id", offer.offerId());
        ObjectNode price = node.putObject("price");
        price.put("amount", offer.price().amount());
        price.put("currency", offer.price().currency());
        ArrayNode legs = node.putArray("legs");
        offer.segments().forEach(segment -> legs.add(legNode(segment, codeRewrite)));
        return node;
    }

    private static ObjectNode legNode(FlightSegment segment, UnaryOperator<String> codeRewrite) {
        ObjectNode leg = MAPPER.createObjectNode();
        leg.put("carrier", codeRewrite.apply(segment.carrierCode()));
        leg.put("carrierName", segment.carrierName());
        leg.put("flightNo", segment.flightNumber());
        leg.put("from", codeRewrite.apply(segment.origin()));
        leg.put("to", codeRewrite.apply(segment.destination()));
        leg.put("departs", segment.departure().toString());
        leg.put("arrives", segment.arrival().toString());
        return leg;
    }
}
