package com.ota.mock.infrastructure.format;

import com.ota.mock.domain.ProviderOffer;
import com.ota.mock.domain.Segment;
import java.io.StringWriter;
import java.util.List;
import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.json.JsonMapper;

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
        // Streamed through a generator instead of a JsonNode tree: a tree of a million itineraries
        // holds several times the size of the payload and exhausts the heap.
        StringWriter out = new StringWriter();
        try (JsonGenerator json = mapper.createGenerator(out)) {
            json.writeStartArray();
            offers.forEach(offer -> write(json, offer));
            json.writeEndArray();
        }
        return out.toString();
    }

    private static void write(JsonGenerator json, ProviderOffer offer) {
        json.writeStartObject();
        json.writeStringProperty("id", offer.offerId());
        json.writeObjectPropertyStart("price");
        json.writeNumberProperty("amount", offer.price().amount());
        json.writeStringProperty("currency", offer.price().currency());
        json.writeEndObject();
        json.writeArrayPropertyStart("legs");
        offer.segments().forEach(segment -> write(json, segment));
        json.writeEndArray();
        json.writeEndObject();
    }

    private static void write(JsonGenerator json, Segment segment) {
        json.writeStartObject();
        json.writeStringProperty("carrier", segment.carrierCode());
        json.writeStringProperty("carrierName", segment.carrierName());
        json.writeStringProperty("flightNo", segment.flightNumber());
        json.writeStringProperty("from", segment.origin());
        json.writeStringProperty("to", segment.destination());
        json.writeStringProperty("departs", segment.departure().toString());
        json.writeStringProperty("arrives", segment.arrival().toString());
        json.writeEndObject();
    }
}
