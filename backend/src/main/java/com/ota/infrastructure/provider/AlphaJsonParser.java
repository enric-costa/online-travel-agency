package com.ota.infrastructure.provider;

import com.ota.domain.FlightSegment;
import com.ota.domain.Money;
import com.ota.domain.ProviderId;
import com.ota.domain.ProviderOffer;
import java.time.Instant;
import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.StreamSupport;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Parses the Alpha format: a JSON array of itineraries with {@code id}, {@code price.amount},
 * {@code price.currency} and {@code legs[]}. Instants are ISO-8601 and the amount is read as an exact
 * decimal, never as a double.
 */
public final class AlphaJsonParser implements ProviderPayloadParser {

    private static final ProviderId PROVIDER = ProviderId.ALPHA;

    private final JsonMapper mapper = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .build();
    private final ParsingSupport support = new ParsingSupport(PROVIDER);

    @Override
    public ProviderId providerId() {
        return PROVIDER;
    }

    @Override
    public List<ProviderOffer> parse(String payload) {
        var root = readTree(payload);
        if (!root.isArray()) {
            throw support.malformed("$", "root must be a JSON array", null);
        }
        return IntStream.range(0, root.size())
                .mapToObj(i -> parseOffer(root.get(i), "$[" + i + "]"))
                .toList();
    }

    private JsonNode readTree(String payload) {
        if (payload == null || payload.isBlank()) {
            throw support.malformed(null, "empty payload", null);
        }
        try {
            return mapper.readTree(payload);
        } catch (JacksonException e) {
            throw support.malformed(null, "not valid JSON", e);
        }
    }

    private ProviderOffer parseOffer(JsonNode node, String path) {
        requireObject(node, path);
        var id = text(node, "id", path);
        var offerPath = path + "(" + id + ")";
        var priceNode = node.get("price");
        var pricePath = path + ".price";
        requireObject(priceNode, pricePath);
        var amountNode = support.require(priceNode.get("amount"), pricePath, "amount");
        if (!amountNode.isNumber()) {
            throw support.invalid(pricePath + ".amount", "amount", amountNode.toString(), null);
        }
        var currency = text(priceNode, "currency", pricePath);
        var legsNode = support.require(node.get("legs"), path, "legs");
        if (!legsNode.isArray()) {
            throw support.invalid(path + ".legs", "legs", legsNode.toString(), null);
        }
        var segments = IntStream.range(0, legsNode.size())
                .mapToObj(i -> parseLeg(legsNode.get(i), path + ".legs[" + i + "]"))
                .toList();
        return support.build(offerPath, () -> new ProviderOffer(PROVIDER, id, segments,
                new Money(amountNode.decimalValue(), currency)));
    }

    private FlightSegment parseLeg(JsonNode leg, String path) {
        requireObject(leg, path);
        var carrier = text(leg, "carrier", path);
        var carrierName = text(leg, "carrierName", path);
        var flightNo = text(leg, "flightNo", path);
        var from = text(leg, "from", path);
        var to = text(leg, "to", path);
        var departs = instant(leg, "departs", path);
        var arrives = instant(leg, "arrives", path);
        return support.build(path,
                () -> new FlightSegment(carrier, carrierName, flightNo, from, to, departs, arrives));
    }

    private Instant instant(JsonNode node, String field, String path) {
        var value = text(node, field, path);
        return support.convert(path + "." + field, field, value, () -> Instant.parse(value));
    }

    private String text(JsonNode node, String field, String path) {
        var child = support.require(node.get(field), path, field);
        if (!child.isString()) {
            throw support.invalid(path + "." + field, field, child.toString(), null);
        }
        return support.require(child.stringValue(), path, field);
    }

    private void requireObject(JsonNode node, String path) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            throw support.missing(path, "object");
        }
        if (!node.isObject()) {
            throw support.invalid(path, "object", node.toString(), null);
        }
    }
}
