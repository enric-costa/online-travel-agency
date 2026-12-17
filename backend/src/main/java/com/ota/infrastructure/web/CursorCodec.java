package com.ota.infrastructure.web;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.stereotype.Component;

import com.ota.domain.Direction;
import com.ota.domain.FlightSearch;
import com.ota.domain.OfferFilter;
import com.ota.domain.PageAnchor;
import com.ota.domain.SortPosition;
import com.ota.infrastructure.search.SearchProperties;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Turns a {@link PageAnchor} into an opaque cursor and back. A cursor is
 * {@code base64url(payload) + "." + base64url(HMAC-SHA256(secret, payload))}, where the payload is compact JSON
 * with the direction, the sort position, the search it belongs to and the filter of the page.
 *
 * <p>The cursor is tamper-evident, not secret: the payload is only encoded, so a client can read it, and nothing
 * in it is confidential. The signature is checked in constant time before the payload is parsed. Carrying the
 * search and the filter lets the controller reject a cursor used with another search or filter. Every failure is
 * an {@link InvalidCursorException} whose message holds no cursor content.
 */
@Component
class CursorCodec {

    /** What a cursor holds. */
    record Cursor(PageAnchor anchor, FlightSearch search, OfferFilter filter) {
    }

    private static final String MAC_ALGORITHM = "HmacSHA256";
    private static final String INVALID = "The cursor is not valid";
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

    private final JsonMapper mapper = JsonMapper.builder().build();
    private final SecretKeySpec key;

    CursorCodec(SearchProperties properties) {
        String secret = properties.cursorSecret();
        if (secret == null || secret.isBlank()) {
            throw new IllegalStateException("search.cursor-secret must not be blank");
        }
        this.key = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), MAC_ALGORITHM);
    }

    String encode(PageAnchor anchor, FlightSearch search, OfferFilter filter) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("d", anchor.direction() == Direction.FORWARD ? "F" : "B");
        // Plain strings keep the scale, so the decoded position equals the encoded one.
        payload.put("p", anchor.position().price().toPlainString());
        payload.put("i", anchor.position().itineraryId());
        payload.put("k", search.date() + "|" + search.origin() + "|" + search.destination());
        payload.put("m", filter.maxPrice().map(BigDecimal::toPlainString).orElse(null));
        payload.put("c", java.util.List.copyOf(filter.carriers()));
        byte[] bytes = mapper.writeValueAsBytes(payload);
        return ENCODER.encodeToString(bytes) + "." + ENCODER.encodeToString(sign(bytes));
    }

    Cursor decode(String cursor) {
        int dot = cursor.indexOf('.');
        if (dot <= 0 || dot != cursor.lastIndexOf('.')) {
            throw new InvalidCursorException(INVALID);
        }
        byte[] payload = verifiedPayload(cursor.substring(0, dot), cursor.substring(dot + 1));
        try {
            return parse(mapper.readTree(payload));
        } catch (JacksonException | IllegalArgumentException | java.time.DateTimeException e) {
            throw new InvalidCursorException(INVALID);
        }
    }

    private byte[] verifiedPayload(String payloadPart, String signaturePart) {
        byte[] payload;
        try {
            payload = DECODER.decode(payloadPart);
        } catch (IllegalArgumentException e) {
            throw new InvalidCursorException(INVALID);
        }
        // Comparing the encoded forms also rejects non-canonical encodings of the same bytes.
        byte[] expected = (ENCODER.encodeToString(payload) + "." + ENCODER.encodeToString(sign(payload)))
                .getBytes(StandardCharsets.US_ASCII);
        byte[] given = (payloadPart + "." + signaturePart).getBytes(StandardCharsets.UTF_8);
        if (!MessageDigest.isEqual(expected, given)) {
            throw new InvalidCursorException(INVALID);
        }
        return payload;
    }

    private static Cursor parse(JsonNode node) {
        if (!node.isObject() || node.size() != 6) {
            throw new IllegalArgumentException("unexpected payload");
        }
        Direction direction = switch (text(node, "d")) {
            case "F" -> Direction.FORWARD;
            case "B" -> Direction.BACKWARD;
            default -> throw new IllegalArgumentException("unknown direction");
        };
        String[] searchKey = text(node, "k").split("\\|", -1);
        if (searchKey.length != 3) {
            throw new IllegalArgumentException("bad key");
        }
        JsonNode max = node.get("m");
        Optional<BigDecimal> maxPrice = max != null && max.isString() ? Optional.of(new BigDecimal(max.stringValue())) : Optional.empty();
        JsonNode carrierNode = node.get("c");
        if (carrierNode == null || !carrierNode.isArray()) {
            throw new IllegalArgumentException("bad carriers");
        }
        Set<String> carriers = new TreeSet<>();
        carrierNode.forEach(carrier -> carriers.add(carrier.asString()));
        return new Cursor(
                new PageAnchor(direction, new SortPosition(new BigDecimal(text(node, "p")), text(node, "i"))),
                new FlightSearch(searchKey[1], searchKey[2], LocalDate.parse(searchKey[0])),
                new OfferFilter(maxPrice, carriers));
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.isString()) {
            throw new IllegalArgumentException("missing " + field);
        }
        return value.stringValue();
    }

    private byte[] sign(byte[] payload) {
        try {
            Mac mac = Mac.getInstance(MAC_ALGORITHM);
            mac.init(key);
            return mac.doFinal(payload);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA256 is not available", e);
        }
    }
}
