package com.ota.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ota.domain.OfferFilter;
import com.ota.domain.Direction;
import com.ota.domain.PageAnchor;
import com.ota.domain.SearchKey;
import com.ota.domain.SortPosition;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Base64;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/**
 * Cursor codec. Property 5: round trip and tamper evidence (requirements 6.1 to 6.4). Property 8 (cursor secret
 * part): a blank secret fails startup naming the setting (requirement 6.8). The page-size part of property 8 is
 * in {@code ResultStoreSettingsTest}. Generators are seeded, no property-based testing library.
 */
class CursorCodecTest {

    private static final int CASES = 200;
    private static final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_.";
    private static final String ID_CHARS = "abcXYZ019|.-_ ñé/+=\"\\";
    private static final String SECRET_SETTING = "result-store.cursor-secret";

    private final CursorCodec codec = new CursorCodec("secret");
    private final PageAnchor anchor = new PageAnchor(UUID.randomUUID(),
            new SearchKey(LocalDate.of(2027, 3, 1), "LIS", "AMS"), Direction.BACKWARD,
            new SortPosition(new BigDecimal("123.50"), "a|b.c"), OfferFilter.NONE);

    // ---------------------------------------------------------------- examples

    @Test
    void roundTripPreservesEqualityIncludingPriceScale() {
        assertThat(codec.decode(codec.encode(anchor))).isEqualTo(anchor);
    }

    @Test
    void garbageIsRejected() {
        for (String garbage : new String[] {"", " ", "garbage", ".", "..", "a.b", "a.b.c", "%%%.%%%", "null"}) {
            assertThatThrownBy(() -> codec.decode(garbage)).isInstanceOf(InvalidCursorException.class);
        }
        assertThatThrownBy(() -> codec.decode(null)).isInstanceOf(InvalidCursorException.class);
    }

    @Test
    void truncatedCursorIsRejectedWithoutEchoingIt() {
        String cursor = codec.encode(anchor);
        String truncated = cursor.substring(0, cursor.length() - 5);
        assertThatThrownBy(() -> codec.decode(truncated)).isInstanceOf(InvalidCursorException.class)
                .hasMessageNotContaining(truncated);
    }

    @Test
    void cursorSignedWithAnotherSecretIsRejectedWithoutEchoingIt() {
        String cursor = codec.encode(anchor);
        assertThatThrownBy(() -> new CursorCodec("other").decode(cursor))
                .isInstanceOf(InvalidCursorException.class).hasMessageNotContaining(cursor);
        assertThatThrownBy(() -> codec.decode("x" + cursor)).isInstanceOf(InvalidCursorException.class);
    }

    @Test
    void roundTripPreservesTheFilter() {
        PageAnchor filtered = new PageAnchor(anchor.resultSetId(), anchor.key(), Direction.FORWARD,
                anchor.position(), new OfferFilter(Optional.of(new BigDecimal("200")), Set.of("ib", "AF")));
        String cursor = codec.encode(filtered);
        assertThat(codec.decode(cursor)).isEqualTo(filtered);
        assertThat(codec.decode(cursor).filter().carriers()).containsExactly("AF", "IB");
    }

    @Test
    void correctlySignedPayloadsOfOtherVersionsOrFieldSetsAreRejected() {
        String tail = "\"d\":\"F\",\"s\":\"" + anchor.resultSetId()
                + "\",\"k\":\"2027-03-01|LIS|AMS\",\"p\":\"123.50\",\"i\":\"a|b.c\"";
        assertThat(codec.decode(signed("secret", "{\"v\":2," + tail + ",\"m\":null,\"c\":[]}"))).isNotNull();
        for (String payload : new String[] {
                "{\"v\":1," + tail + "}",
                "{\"v\":1," + tail + ",\"m\":null,\"c\":[]}",
                "{\"v\":3," + tail + ",\"m\":null,\"c\":[]}",
                "{\"v\":2," + tail + "}",
                "{\"v\":2," + tail + ",\"m\":null,\"c\":[],\"x\":1}",
                "{\"v\":2," + tail + ",\"m\":null,\"c\":\"IB\"}",
                "{\"v\":2," + tail + ",\"m\":200,\"c\":[]}",
                "{\"v\":2," + tail + ",\"m\":null,\"c\":[1]}",
                "{\"v\":2," + tail + ",\"m\":null,\"c\":[\"IB\",\"AF\"]}",
                "{\"v\":2," + tail + ",\"m\":\"-1\",\"c\":[]}"}) {
            String cursor = signed("secret", payload);
            assertThatThrownBy(() -> codec.decode(cursor)).isInstanceOf(InvalidCursorException.class)
                    .hasMessageNotContaining(cursor);
        }
    }

    @Test
    void blankSecretNamesTheSetting() {
        assertThatThrownBy(() -> new CursorCodec(" ")).hasMessageContaining(SECRET_SETTING);
    }

    // ---------------------------------------------------------------- property 5

    @Test
    void property5_roundTripIsExactAndUrlSafe() {
        Random random = new Random(5_001);
        IntStream.range(0, CASES).mapToObj(i -> randomAnchor(random)).forEach(generated -> {
            String cursor = codec.encode(generated);
            assertThat(cursor).matches("[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+");
            assertThat(codec.decode(cursor)).isEqualTo(generated);
        });
    }

    @Test
    void property5_anySingleCharacterChangeIsRejected() {
        Random random = new Random(5_002);
        IntStream.range(0, CASES).forEach(i -> {
            String cursor = codec.encode(randomAnchor(random));
            int position = random.nextInt(cursor.length());
            char original = cursor.charAt(position);
            char replacement;
            do {
                replacement = ALPHABET.charAt(random.nextInt(ALPHABET.length()));
            } while (replacement == original);
            String changed = cursor.substring(0, position) + replacement + cursor.substring(position + 1);
            assertRejected(changed);
        });
    }

    @Test
    void property5_everyCharacterPositionOfOneCursorIsCovered() {
        String cursor = codec.encode(anchor);
        IntStream.range(0, cursor.length()).forEach(position -> {
            char replacement = cursor.charAt(position) == 'A' ? 'B' : 'A';
            assertRejected(cursor.substring(0, position) + replacement + cursor.substring(position + 1));
        });
    }

    @Test
    void property5_anyTruncationIsRejected() {
        Random random = new Random(5_003);
        IntStream.range(0, CASES).forEach(i -> {
            String cursor = codec.encode(randomAnchor(random));
            assertRejected(cursor.substring(0, random.nextInt(cursor.length())));
        });
    }

    @Test
    void property5_signatureFromAnotherSecretIsRejected() {
        Random random = new Random(5_004);
        IntStream.range(0, CASES).forEach(i -> {
            String cursor = new CursorCodec("another-" + random.nextInt(1_000)).encode(randomAnchor(random));
            assertRejected(cursor);
        });
    }

    // ---------------------------------------------------------------- property 8

    @Test
    void property8_blankCursorSecretFailsStartupNamingTheSetting() {
        Random random = new Random(8_001);
        IntStream.range(0, CASES).mapToObj(i -> " ".repeat(random.nextInt(6)) + "\t".repeat(random.nextInt(2)))
                .forEach(blank -> new ApplicationContextRunner()
                        .withUserConfiguration(PagingConfiguration.class)
                        .withPropertyValues("result-store.enabled=true", SECRET_SETTING + "=" + blank)
                        .run(context -> {
                            assertThat(context).hasFailed();
                            Throwable root = rootCause(context.getStartupFailure());
                            assertThat(root).isInstanceOf(IllegalStateException.class)
                                    .hasMessageContaining(SECRET_SETTING);
                        }));
    }

    @Test
    void property8_nonBlankCursorSecretStartsTheCodec() {
        new ApplicationContextRunner().withUserConfiguration(PagingConfiguration.class)
                .withPropertyValues("result-store.enabled=true", SECRET_SETTING + "=s3cret")
                .run(context -> assertThat(context).hasSingleBean(CursorCodec.class));
    }

    // ---------------------------------------------------------------- helpers

    private void assertRejected(String cursor) {
        assertThatThrownBy(() -> codec.decode(cursor)).isInstanceOf(InvalidCursorException.class)
                .satisfies(e -> {
                    // Very short fragments (such as "e") would match the fixed message by chance.
                    if (cursor.length() >= 8) {
                        assertThat(e.getMessage()).doesNotContain(cursor);
                        int dot = cursor.indexOf('.');
                        if (dot >= 0 && cursor.length() - dot - 1 >= 8) {
                            assertThat(e.getMessage()).doesNotContain(cursor.substring(dot + 1));
                        }
                    }
                });
    }

    private static Throwable rootCause(Throwable failure) {
        Throwable current = failure;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        return current;
    }

    private static String signed(String secret, String payload) {
        try {
            byte[] bytes = payload.getBytes(StandardCharsets.UTF_8);
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
            return encoder.encodeToString(bytes) + "." + encoder.encodeToString(mac.doFinal(bytes));
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static PageAnchor randomAnchor(Random random) {
        UUID id = new UUID(random.nextLong(), random.nextLong());
        LocalDate date = LocalDate.of(2026, 1, 1).plusDays(random.nextInt(2_000));
        SearchKey key = new SearchKey(date, iata(random), iata(random));
        Direction direction = random.nextBoolean() ? Direction.FORWARD : Direction.BACKWARD;
        BigDecimal price = BigDecimal.valueOf(1 + random.nextInt(10_000_000), random.nextInt(5));
        String itinerary = IntStream.range(0, 1 + random.nextInt(40))
                .mapToObj(i -> String.valueOf(ID_CHARS.charAt(random.nextInt(ID_CHARS.length()))))
                .reduce("", String::concat) + "x";
        return new PageAnchor(id, key, direction, new SortPosition(price, itinerary), randomFilter(random));
    }

    private static OfferFilter randomFilter(Random random) {
        Optional<BigDecimal> max = random.nextBoolean() ? Optional.empty()
                : Optional.of(BigDecimal.valueOf(random.nextInt(100_000), 2));
        Set<String> carriers = IntStream.range(0, random.nextInt(4)).mapToObj(i -> iata(random).substring(0, 2))
                .collect(java.util.stream.Collectors.toSet());
        return new OfferFilter(max, carriers);
    }

    private static String iata(Random random) {
        return random.ints(3, 'A', 'Z' + 1).collect(StringBuilder::new, StringBuilder::appendCodePoint,
                StringBuilder::append).toString();
    }
}
