package com.ota.mock.infrastructure.format;

import com.ota.mock.domain.ProviderOffer;
import com.ota.mock.domain.Segment;
import java.util.List;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Alpha format: a JSON array of itinerary objects, ISO-8601 UTC instants and the price as a JSON number.
 * An empty list is written as {@code []}.
 */
public final class JsonFlightWriter implements FlightFormatWriter {

    private final JsonMapper mapper = JsonMapper.builder().build();

    @Override
    public String contentType() {
        return "application/json";
    }

    @Override
    public String write(List<ProviderOffer> offers) {
        ArrayNode root = mapper.createArrayNode();
        offers.forEach(offer -> root.add(toNode(offer)));
        return mapper.writeValueAsString(root);
    }

    private ObjectNode toNode(ProviderOffer offer) {
        ObjectNode node = mapper.createObjectNode();
        node.put("id", offer.offerId());
        ObjectNode price = node.putObject("price");
        price.put("amount", offer.price().amount());
        price.put("currency", offer.price().currency());
        ArrayNode legs = node.putArray("legs");
        offer.segments().forEach(segment -> legs.add(toNode(segment)));
        return node;
    }

    private ObjectNode toNode(Segment segment) {
        ObjectNode leg = mapper.createObjectNode();
        leg.put("carrier", segment.carrierCode());
        leg.put("carrierName", segment.carrierName());
        leg.put("flightNo", segment.flightNumber());
        leg.put("from", segment.origin());
        leg.put("to", segment.destination());
        leg.put("departs", segment.departure().toString());
        leg.put("arrives", segment.arrival().toString());
        return leg;
    }
}
