package com.ota.infrastructure.provider;

import com.ota.domain.FlightSegment;
import com.ota.domain.Money;
import com.ota.domain.ProviderId;
import com.ota.domain.ProviderOffer;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.core.exc.JacksonIOException;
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

    /** Walks the root array token by token and builds one {@link JsonNode} per element only. */
    @Override
    public void parse(InputStream body, Consumer<ProviderOffer> sink) {
        try (JsonParser parser = mapper.createParser(body)) {
            if (parser.nextToken() == null) {
                throw support.malformed(null, "empty payload", null);
            }
            if (parser.currentToken() != JsonToken.START_ARRAY) {
                skipRoot(parser);
                throw support.malformed("$", "root must be a JSON array", null);
            }
            int index = 0;
            while (parser.nextToken() != JsonToken.END_ARRAY) {
                JsonNode element = parser.readValueAsTree();
                sink.accept(parseOffer(element, "$[" + index + "]"));
                index++;
            }
        } catch (JacksonIOException e) {
            throw new UncheckedIOException(e.getCause() instanceof IOException io ? io : new IOException(e));
        } catch (JacksonException e) {
            throw support.malformed(null, "not valid JSON", e);
        }
    }

    /** A root that is not an array is reported as such only when it is itself valid JSON. */
    private void skipRoot(JsonParser parser) {
        parser.skipChildren();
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
