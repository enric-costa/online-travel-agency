package com.ota.infrastructure.web;

import com.ota.domain.Direction;
import com.ota.domain.OfferFilter;
import com.ota.domain.PageAnchor;
import com.ota.domain.SearchKey;
import com.ota.domain.SortPosition;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Turns a {@link PageAnchor} into an opaque cursor and back. A cursor is
 * {@code base64url(payload) + "." + base64url(HMAC-SHA256(secret, payload))}, where the payload is compact
 * JSON {@code {"v":1,"d":"F|B","s":"<uuid>","k":"2027-03-01|LIS|AMS","p":"123.45","i":"<itinerary id>",
 * "m":"<max price>"|null,"c":["<sorted carrier codes>"]}}. Version 1 cursors are rejected.
 * The cursor is tamper-evident, not secret. The signature is checked in constant time before the payload is
 * parsed. Every failure is an {@link InvalidCursorException} whose message holds no cursor content.
 */
final class CursorCodec {

    private static final int VERSION = 2;
    private static final String MAC_ALGORITHM = "HmacSHA256";
    private static final String INVALID = "The cursor is not valid";
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

    private final JsonMapper mapper = JsonMapper.builder().build();
    private final SecretKeySpec key;

    CursorCodec(String secret) {
        if (secret == null || secret.isBlank()) {
            throw new IllegalStateException("result-store.cursor-secret must not be blank");
        }
        this.key = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), MAC_ALGORITHM);
    }

    String encode(PageAnchor anchor) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("v", VERSION);
        payload.put("d", anchor.direction() == Direction.FORWARD ? "F" : "B");
        payload.put("s", anchor.resultSetId().toString());
        payload.put("k", anchor.key().date() + "|" + anchor.key().origin() + "|" + anchor.key().destination());
        // Plain string keeps the scale, so the decoded position equals the encoded one.
        payload.put("p", anchor.position().price().toPlainString());
        payload.put("i", anchor.position().itineraryId());
        payload.put("m", anchor.filter().maxPrice().map(BigDecimal::toPlainString).orElse(null));
        payload.put("c", List.copyOf(anchor.filter().carriers()));
        byte[] bytes = mapper.writeValueAsBytes(payload);
        return ENCODER.encodeToString(bytes) + "." + ENCODER.encodeToString(sign(bytes));
    }

    PageAnchor decode(String cursor) {
        if (cursor == null) {
            throw new InvalidCursorException(INVALID);
        }
        int dot = cursor.indexOf('.');
        if (dot <= 0 || dot != cursor.lastIndexOf('.')) {
            throw new InvalidCursorException(INVALID);
        }
        String payloadPart = cursor.substring(0, dot);
        String signaturePart = cursor.substring(dot + 1);
        byte[] payload = verifiedPayload(payloadPart, signaturePart);
        try {
            return parse(mapper.readTree(payload));
        } catch (JacksonException | IllegalArgumentException | IllegalStateException e) {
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

    private static PageAnchor parse(JsonNode node) {
        if (!node.isObject() || node.size() != 8) {
            throw new IllegalArgumentException("unexpected payload");
        }
        JsonNode version = node.get("v");
        if (version == null || !version.isInt() || version.intValue() != VERSION) {
            throw new IllegalArgumentException("unsupported version");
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
        return new PageAnchor(
                UUID.fromString(text(node, "s")),
                new SearchKey(LocalDate.parse(searchKey[0]), searchKey[1], searchKey[2]),
                direction,
                new SortPosition(new BigDecimal(text(node, "p")), text(node, "i")),
                filter(node));
    }

    private static OfferFilter filter(JsonNode node) {
        JsonNode max = node.get("m");
        JsonNode carriers = node.get("c");
        if (max == null || carriers == null || !carriers.isArray() || !(max.isNull() || max.isString())) {
            throw new IllegalArgumentException("bad filter");
        }
        List<String> codes = carriers.valueStream().map(c -> {
            if (!c.isString()) {
                throw new IllegalArgumentException("bad carrier");
            }
            return c.stringValue();
        }).toList();
        OfferFilter filter = new OfferFilter(
                max.isNull() ? Optional.empty() : Optional.of(new BigDecimal(max.stringValue())),
                java.util.Set.copyOf(codes));
        if (!List.copyOf(filter.carriers()).equals(codes)) {
            throw new IllegalArgumentException("carriers are not canonical");
        }
        return filter;
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.isString()) {
            throw new IllegalArgumentException("missing field");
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
