package com.ota.domain;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * Test-only, seeded generator of {@link ProviderOffer}s for the itinerary validation property tests. The same seed
 * always yields the same sequence of policies, offers and breaks. It depends only on {@link RuleName},
 * {@link LayoverPolicy} and the domain offer types, not on the validator.
 *
 * <p>A valid offer has 1 to 4 segments. Each leg lasts 1 to 10 hours, the airports chain without repeating, and each
 * layover lies between the policy minimum and maximum, both inclusive. Policies are drawn in whole minutes, with a
 * minimum of zero in about a quarter of the draws, and the bounds themselves are drawn often.
 *
 * <p>A break changes one random segment or pair of a valid offer so that it violates one rule. Each break is local:
 * later segments are shifted (times) or re-linked (airports) so that no other rule is affected. A single break
 * therefore violates exactly the expected rule. {@link #breakSeveralConditions} applies several distinct breaks on
 * separate times and airports, so exactly the returned rules are violated.
 */
public final class ValidationOfferGenerator {

    /** An offer after a break, with the rules the break is expected to violate (all of them, and no others). */
    public record Broken(ProviderOffer offer, Set<RuleName> rules) {

        /** The only rule of a single break. */
        public RuleName rule() {
            if (rules.size() != 1) {
                throw new IllegalStateException("Expected one rule but there are " + rules);
            }
            return rules.iterator().next();
        }
    }

    private static final String[] AIRPORTS = {"BCN", "MAD", "LHR", "CDG", "FRA", "AMS", "LIS", "FCO", "VIE", "ZRH"};
    private static final Instant BASE = Instant.parse("2030-01-01T00:00:00Z");
    private static final String CURRENCY = "EUR";

    private final long seed;
    private final SplittableRandom random;

    public ValidationOfferGenerator(long seed) {
        this.seed = seed;
        this.random = new SplittableRandom(seed);
    }

    public long seed() {
        return seed;
    }

    /** A policy in whole minutes. The minimum is zero in about a quarter of the draws, and max may equal min. */
    public LayoverPolicy policy() {
        long min = random.nextInt(4) == 0 ? 0 : random.nextInt(1, 181);
        long extra = random.nextInt(4) == 0 ? 0 : random.nextInt(0, 721);
        long max = Math.max(min + extra, 1);
        return new LayoverPolicy(Duration.ofMinutes(min), Duration.ofMinutes(max));
    }

    /** A valid offer of 1 to 4 segments for the policy. */
    public ProviderOffer validOffer(LayoverPolicy policy) {
        int count = random.nextInt(1, 5);
        List<String> airports = distinctAirports(count + 1);
        Instant departure = BASE.plus(Duration.ofMinutes(random.nextInt(0, 3 * 24 * 60)));
        List<Leg> legs = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            Instant arrival = departure.plus(Duration.ofMinutes(inclusiveMinutes(60, 600)));
            legs.add(new Leg("L" + i, airports.get(i), airports.get(i + 1), departure, arrival));
            departure = arrival.plus(Duration.ofMinutes(
                    inclusiveMinutes(policy.min().toMinutes(), policy.max().toMinutes())));
        }
        return build(legs, "offer-" + random.nextInt(1_000_000));
    }

    /** The rules that can be broken in this offer: all of them, minus {@code LAYOVER_TOO_SHORT} for a zero minimum. */
    public Set<RuleName> applicableRules(ProviderOffer offer, LayoverPolicy policy) {
        Set<RuleName> rules = EnumSet.allOf(RuleName.class);
        if (offer.segments().size() < 2) {
            rules.removeAll(EnumSet.of(RuleName.BROKEN_ROUTE, RuleName.OVERLAPPING_SEGMENTS,
                    RuleName.LAYOVER_TOO_SHORT, RuleName.LAYOVER_TOO_LONG));
        }
        if (policy.min().isZero()) {
            rules.remove(RuleName.LAYOVER_TOO_SHORT);
        }
        return rules;
    }

    /** Breaks one randomly chosen applicable rule of a valid offer. */
    public Broken breakOneCondition(ProviderOffer valid, LayoverPolicy policy) {
        List<RuleName> rules = List.copyOf(applicableRules(valid, policy));
        return breakOneCondition(valid, policy, rules.get(random.nextInt(rules.size())));
    }

    /** Breaks the chosen rule at one random segment or pair. The rule must be applicable. */
    public Broken breakOneCondition(ProviderOffer valid, LayoverPolicy policy, RuleName rule) {
        if (!applicableRules(valid, policy).contains(rule)) {
            throw new IllegalArgumentException(rule + " cannot be broken in " + valid + " with " + policy);
        }
        List<Leg> legs = legs(valid);
        boolean[] claimed = new boolean[2 * legs.size()];
        if (!apply(rule, legs, policy, claimed, airportsOf(valid))) {
            throw new IllegalStateException("No target for " + rule);
        }
        return new Broken(build(legs, valid.offerId()), EnumSet.of(rule));
    }

    /**
     * Breaks two or more distinct applicable rules at once, each at its own segment or pair so that they do not
     * interfere. At least two rules are always broken.
     */
    public Broken breakSeveralConditions(ProviderOffer valid, LayoverPolicy policy) {
        List<RuleName> rules = new ArrayList<>(applicableRules(valid, policy));
        shuffle(rules);
        int wanted = random.nextInt(2, rules.size() + 1);
        List<Leg> legs = legs(valid);
        boolean[] claimed = new boolean[2 * legs.size()];
        Set<String> airports = airportsOf(valid);
        Set<RuleName> applied = EnumSet.noneOf(RuleName.class);
        for (RuleName rule : rules) {
            if (applied.size() < wanted && apply(rule, legs, policy, claimed, airports)) {
                applied.add(rule);
            }
        }
        return new Broken(build(legs, valid.offerId()), applied);
    }

    // --- breaks -----------------------------------------------------------------------------------------------

    private boolean apply(RuleName rule, List<Leg> legs, LayoverPolicy policy, boolean[] claimed,
            Set<String> airports) {
        int segments = legs.size();
        switch (rule) {
            case ARRIVAL_NOT_AFTER_DEPARTURE -> {
                int i = random.nextInt(segments);
                Instant arrival = legs.get(i).departure.minus(Duration.ofMinutes(random.nextInt(0, 60)));
                shiftFrom(legs, i + 1, Duration.between(legs.get(i).arrival, arrival));
                legs.get(i).arrival = arrival;
            }
            case SAME_ORIGIN_AND_DESTINATION -> {
                List<Integer> targets = IntStream.range(0, segments)
                        .filter(i -> !claimed[i] && (i + 1 >= segments || !claimed[i + 1]))
                        .boxed().toList();
                if (targets.isEmpty()) {
                    return false;
                }
                int i = targets.get(random.nextInt(targets.size()));
                legs.get(i).destination = legs.get(i).origin;
                if (i + 1 < segments) {
                    legs.get(i + 1).origin = legs.get(i).origin;
                    claimed[i + 1] = true;
                }
                claimed[i] = true;
            }
            case BROKEN_ROUTE -> {
                List<Integer> targets = IntStream.range(0, segments - 1)
                        .filter(i -> !claimed[i] && !claimed[i + 1])
                        .boxed().toList();
                if (targets.isEmpty()) {
                    return false;
                }
                int i = targets.get(random.nextInt(targets.size()));
                legs.get(i + 1).origin = AIRPORT_POOL_SPARE.apply(airports, random);
                claimed[i] = true;
                claimed[i + 1] = true;
            }
            case OVERLAPPING_SEGMENTS -> {
                return breakPair(legs, claimed, Duration.ofMinutes(-random.nextInt(1, 181)));
            }
            case LAYOVER_TOO_SHORT -> {
                int belowMin = random.nextInt(0, (int) policy.min().toMinutes());
                return breakPair(legs, claimed, Duration.ofMinutes(belowMin));
            }
            case LAYOVER_TOO_LONG -> {
                long aboveMax = policy.max().toMinutes() + random.nextInt(1, 601);
                return breakPair(legs, claimed, Duration.ofMinutes(aboveMax));
            }
        }
        return true;
    }

    /** Sets the layover of one pair no other break has used. Pair claims live after the segment claims. */
    private boolean breakPair(List<Leg> legs, boolean[] claimed, Duration layover) {
        int segments = legs.size();
        List<Integer> pairs = IntStream.range(0, segments - 1).filter(i -> !claimed[segments + i]).boxed().toList();
        if (pairs.isEmpty()) {
            return false;
        }
        int pair = pairs.get(random.nextInt(pairs.size()));
        claimed[segments + pair] = true;
        setLayover(legs, pair, layover);
        return true;
    }

    /** An airport that the offer does not use, so a re-linked origin differs from every other code in it. */
    private static final java.util.function.BiFunction<Set<String>, SplittableRandom, String> AIRPORT_POOL_SPARE =
            (used, random) -> {
                List<String> spare = java.util.Arrays.stream(AIRPORTS).filter(code -> !used.contains(code)).toList();
                return spare.get(random.nextInt(spare.size()));
            };

    /** Makes the layover after segment {@code pair} equal to {@code layover}, keeping every later layover. */
    private static void setLayover(List<Leg> legs, int pair, Duration layover) {
        Duration current = Duration.between(legs.get(pair).arrival, legs.get(pair + 1).departure);
        shiftFrom(legs, pair + 1, layover.minus(current));
    }

    private static void shiftFrom(List<Leg> legs, int from, Duration delta) {
        legs.stream().skip(from).forEach(leg -> {
            leg.departure = leg.departure.plus(delta);
            leg.arrival = leg.arrival.plus(delta);
        });
    }

    // --- helpers ----------------------------------------------------------------------------------------------

    private List<String> distinctAirports(int count) {
        List<String> airports = new ArrayList<>(List.of(AIRPORTS));
        shuffle(airports);
        return airports.subList(0, count);
    }

    /** A value in {@code [min, max]} that is {@code min} or {@code max} a quarter of the time each. */
    private long inclusiveMinutes(long min, long max) {
        return switch (random.nextInt(4)) {
            case 0 -> min;
            case 1 -> max;
            default -> min + random.nextLong(max - min + 1);
        };
    }

    private <T> void shuffle(List<T> items) {
        for (int i = items.size() - 1; i > 0; i--) {
            int j = random.nextInt(i + 1);
            T tmp = items.get(i);
            items.set(i, items.get(j));
            items.set(j, tmp);
        }
    }

    private static Set<String> airportsOf(ProviderOffer offer) {
        return offer.segments().stream()
                .flatMap(segment -> java.util.stream.Stream.of(segment.origin(), segment.destination()))
                .collect(Collectors.toSet());
    }

    private static List<Leg> legs(ProviderOffer offer) {
        return offer.segments().stream()
                .map(s -> new Leg(s.flightNumber().substring(s.carrierCode().length()), s.origin(), s.destination(),
                        s.departure(), s.arrival()))
                .collect(Collectors.toCollection(ArrayList::new));
    }

    private ProviderOffer build(List<Leg> legs, String offerId) {
        List<FlightSegment> segments = legs.stream()
                .map(leg -> new FlightSegment("OT", "Test Air", "OT" + leg.number, leg.origin, leg.destination,
                        leg.departure, leg.arrival))
                .toList();
        return new ProviderOffer(ProviderId.values()[0], offerId, segments, new Money(BigDecimal.valueOf(100), CURRENCY));
    }

    /** Mutable working copy of a segment. */
    private static final class Leg {
        final String number;
        String origin;
        String destination;
        Instant departure;
        Instant arrival;

        Leg(String number, String origin, String destination, Instant departure, Instant arrival) {
            this.number = number;
            this.origin = origin;
            this.destination = destination;
            this.departure = departure;
            this.arrival = arrival;
        }
    }
}
