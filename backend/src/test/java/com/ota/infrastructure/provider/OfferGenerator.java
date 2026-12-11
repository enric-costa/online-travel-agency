package com.ota.infrastructure.provider;

import com.ota.domain.FlightSegment;
import com.ota.domain.Money;
import com.ota.domain.ProviderId;
import com.ota.domain.ProviderOffer;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.stream.IntStream;

/**
 * Test-only, seeded generator of {@link ProviderOffer}s for property tests. The same seed always yields the same
 * offers, so a failing case can be replayed from the seed printed in its display name.
 *
 * <p>Offers have one to three connected segments, random carriers and airports, UTC instants with minute
 * precision, prices with cents, and carrier names containing characters that are special in XML, CSV and the
 * Gamma segment encoding. Carrier names never start or end with whitespace and contain no carriage returns,
 * because XML parsers normalise those and no provider format promises to preserve them.
 */
public final class OfferGenerator {

    private static final String[] CARRIERS = {"BA", "LH", "AF", "KL", "IB", "VY", "FR", "U2", "TP", "SK"};
    private static final String[] AIRPORTS = {"LHR", "BCN", "MAD", "CDG", "AMS", "FRA", "JFK", "LIS", "ARN", "DUB",
            "FCO", "MUC"};
    private static final String[] CURRENCIES = {"EUR", "USD", "GBP", "SEK"};
    private static final String[] NAME_PARTS = {"Air", "Iberia <Express>", "Fly & Go", "O'Hare \"Quote\" Lines",
            "Comma, Co", "Pipe|Air", "Colon:Jet", "100% Air", "Line\nBreak", "Línea Aérea", "Ñandú", "日本航空",
            "Zürich Wings", "a,b|c:d%e", "50%2C Air", "Tab&amp;Co"};

    private final long seed;
    private final Random random;

    public OfferGenerator(long seed) {
        this.seed = seed;
        this.random = new Random(seed);
    }

    public long seed() {
        return seed;
    }

    /** Between {@code minCount} and {@code maxCount} offers (inclusive) for the given provider. */
    public List<ProviderOffer> offers(ProviderId provider, int minCount, int maxCount) {
        int count = minCount + random.nextInt(maxCount - minCount + 1);
        return IntStream.range(0, count).mapToObj(i -> offer(provider, i)).toList();
    }

    /** One offer for the given provider, with an id unique within this generator's output. */
    public ProviderOffer offer(ProviderId provider, int index) {
        int segmentCount = 1 + random.nextInt(3);
        List<FlightSegment> segments = new ArrayList<>(segmentCount);
        String origin = airport(null);
        Instant departure = Instant.parse("2026-01-01T00:00:00Z")
                .plus(random.nextInt(365 * 24 * 60), ChronoUnit.MINUTES);
        for (int i = 0; i < segmentCount; i++) {
            String destination = airport(origin);
            Instant arrival = departure.plus(30 + random.nextInt(900), ChronoUnit.MINUTES);
            segments.add(segment(origin, destination, departure, arrival));
            origin = destination;
            departure = arrival.plus(45 + random.nextInt(300), ChronoUnit.MINUTES);
        }
        Money price = new Money(BigDecimal.valueOf(1 + random.nextInt(2_000_000), 2), pick(CURRENCIES));
        return new ProviderOffer(provider, "ref-%d-%d".formatted(index, random.nextInt(1_000_000)), segments, price);
    }

    private FlightSegment segment(String origin, String destination, Instant departure, Instant arrival) {
        String carrier = pick(CARRIERS);
        String number = carrier + (1 + random.nextInt(9999));
        return new FlightSegment(carrier, carrierName(), number, origin, destination, departure, arrival);
    }

    private String carrierName() {
        int parts = 1 + random.nextInt(3);
        return IntStream.range(0, parts)
                .mapToObj(i -> pick(NAME_PARTS))
                .reduce((a, b) -> a + " " + b)
                .orElseThrow();
    }

    private String airport(String exclude) {
        String candidate;
        do {
            candidate = pick(AIRPORTS);
        } while (candidate.equals(exclude));
        return candidate;
    }

    private String pick(String[] values) {
        return values[random.nextInt(values.length)];
    }
}
