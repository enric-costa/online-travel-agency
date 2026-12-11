package com.ota.domain;

import java.math.BigDecimal;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Random;
import java.util.stream.IntStream;

import com.ota.infrastructure.provider.OfferGenerator;

/**
 * Test-only, seeded generator of {@link ProviderOffer} lists for the domain property tests of itinerary identity
 * and cheapest-offer selection. The same seed always yields the same lists.
 *
 * <p>Base itineraries come from {@link OfferGenerator}. The generator then rewrites their flight numbers so they
 * can contain the delimiters of the itinerary text form ({@code |}, {@code >}) and the escape character
 * ({@code %}). In collision-heavy mode, a few base itineraries are cloned many times, across providers and within
 * one provider. A clone keeps every key field (carrier code, flight number, origin, destination, departure) and
 * draws everything else again: provider, offer id, carrier name, arrival and price. Prices come from a small pool
 * of amounts, so ties are frequent.
 */
public final class CollidingOfferGenerator {

    private static final String[] FLIGHT_NUMBER_SUFFIXES = {"1", "7", "3201", "|", ">", "%", "%7C", "%3E", "1|2",
            "1>2", "|>%", "%%", "9 9"};
    private static final BigDecimal[] TIED_AMOUNTS = {new BigDecimal("50.00"), new BigDecimal("99.99"),
            new BigDecimal("100.00"), new BigDecimal("224.67")};
    private static final String CURRENCY = "EUR";

    private final long seed;
    private final Random random;
    private final OfferGenerator base;

    public CollidingOfferGenerator(long seed) {
        this.seed = seed;
        this.random = new Random(seed);
        this.base = new OfferGenerator(seed);
    }

    public long seed() {
        return seed;
    }

    /**
     * Between {@code minCount} and {@code maxCount} offers (inclusive), drawn from one to four base itineraries,
     * so that most offers share an itinerary with another offer, from the same or another provider.
     */
    public List<ProviderOffer> collidingOffers(int minCount, int maxCount) {
        int count = minCount + random.nextInt(maxCount - minCount + 1);
        List<ProviderOffer> itineraries = IntStream.range(0, 1 + random.nextInt(4))
                .mapToObj(i -> withDelimiterFlightNumbers(base.offer(randomProvider(), i)))
                .toList();
        return IntStream.range(0, count)
                .mapToObj(i -> cloneOf(itineraries.get(random.nextInt(itineraries.size())), i))
                .toList();
    }

    /** Between {@code minCount} and {@code maxCount} offers (inclusive) that mostly do not collide. */
    public List<ProviderOffer> mixedOffers(int minCount, int maxCount) {
        int count = minCount + random.nextInt(maxCount - minCount + 1);
        List<ProviderOffer> itineraries = IntStream.range(0, Math.max(1, count))
                .mapToObj(i -> withDelimiterFlightNumbers(base.offer(randomProvider(), i)))
                .toList();
        return IntStream.range(0, count)
                .mapToObj(i -> cloneOf(itineraries.get(random.nextInt(itineraries.size())), i))
                .toList();
    }

    /**
     * An offer with the same key fields as {@code original} in every segment, and a random provider, offer id,
     * carrier names, arrivals and price.
     */
    public ProviderOffer cloneOf(ProviderOffer original, int index) {
        List<FlightSegment> segments = original.segments().stream()
                .map(segment -> new FlightSegment(
                        segment.carrierCode(),
                        segment.carrierName() + (random.nextBoolean() ? "" : " Alt" + random.nextInt(100)),
                        segment.flightNumber(),
                        segment.origin(),
                        segment.destination(),
                        segment.departure(),
                        segment.departure().plus(30 + random.nextInt(900), ChronoUnit.MINUTES)))
                .toList();
        return new ProviderOffer(randomProvider(), "clone-%d-%d".formatted(index, random.nextInt(1_000_000)),
                segments, randomPrice());
    }

    /** The same offer with each flight number replaced by its carrier code and a suffix that may hold delimiters. */
    private ProviderOffer withDelimiterFlightNumbers(ProviderOffer offer) {
        List<FlightSegment> segments = offer.segments().stream()
                .map(segment -> new FlightSegment(
                        segment.carrierCode(),
                        segment.carrierName(),
                        segment.carrierCode() + pick(FLIGHT_NUMBER_SUFFIXES),
                        segment.origin(),
                        segment.destination(),
                        segment.departure(),
                        segment.arrival()))
                .toList();
        return new ProviderOffer(offer.provider(), offer.offerId(), segments, offer.price());
    }

    private Money randomPrice() {
        BigDecimal amount = random.nextInt(3) == 0
                ? BigDecimal.valueOf(1 + random.nextInt(2_000_000), 2)
                : TIED_AMOUNTS[random.nextInt(TIED_AMOUNTS.length)];
        return new Money(amount, CURRENCY);
    }

    private ProviderId randomProvider() {
        ProviderId[] providers = ProviderId.values();
        return providers[random.nextInt(providers.length)];
    }

    private String pick(String[] values) {
        return values[random.nextInt(values.length)];
    }
}
