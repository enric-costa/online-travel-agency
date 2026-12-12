package com.ota.mock.domain;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.function.IntPredicate;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * Builds the {@link FlightCatalogue} from a seed and a Catalogue Window.
 *
 * <p>The airports and carriers come from {@code SplittableRandom(seed)} and are shared by every
 * day. Each Catalogue Day then uses its own stream derived from the seed and the date's epoch day,
 * so a day depends only on the seed and the date, never on the window's start or length.
 * The steps run in a fixed order, and every collection that is iterated keeps insertion order.
 * No clock or environment is read. Code that consumes random numbers uses plain loops on purpose,
 * because the order of the draws is part of the output.
 */
public final class CatalogueGenerator {

    private static final String CURRENCY = "EUR";

    private static final List<String> AIRPORT_CODES = List.of(
            "MAD", "BCN", "LHR", "CDG", "AMS", "FRA", "FCO", "LIS", "DUB", "ZRH", "VIE", "CPH");
    private static final List<Carrier> CARRIERS = List.of(
            new Carrier("IB", "Iberia"), new Carrier("VY", "Vueling"),
            new Carrier("BA", "British Airways"), new Carrier("LH", "Lufthansa"),
            new Carrier("AF", "Air France"), new Carrier("KL", "KLM"),
            new Carrier("FR", "Ryanair"), new Carrier("U2", "easyJet"));

    private static final int MIN_AIRPORTS = 5;
    private static final int MAX_AIRPORTS = 10;
    private static final int MIN_CARRIERS = 4;
    private static final int FIRST_FLIGHT_NUMBER = 1000;
    // From this daily count upwards the sized path includes every kind of itinerary.
    private static final int MIN_COVERAGE_COUNT = 10;

    private static final int MIN_LAYOVER = 45;
    private static final int MAX_LAYOVER = 6 * 60;
    private static final DateTimeFormatter DAY_ID = DateTimeFormatter.BASIC_ISO_DATE;

    private static final List<Defect> DEFECTS = List.of(
            Defect.SECOND_LEG_BEFORE_FIRST_ARRIVAL, Defect.SHORT_LAYOVER, Defect.AIRPORT_MISMATCH,
            Defect.LONG_LAYOVER, Defect.ARRIVAL_BEFORE_DEPARTURE, Defect.SAME_ORIGIN_AND_DESTINATION);

    private record Carrier(String code, String name) {}

    /** A scheduled flight with the base price (in cents) that provider prices derive from. */
    private record Flight(Segment segment, int baseCents) {}

    private record Draft(List<Segment> segments, int baseCents, Defect defect) {}

    // The first itineraries of a day are offered by all providers, then all but one, then one.
    private static final int FORCED_PREFIX_SIZE = 3;
    // Providers per itinerary on average is 1.85, so the pool holds 20/37 of the offers a day sells.
    private static final int POOL_NUMERATOR = 20;
    private static final int POOL_DENOMINATOR = 37;

    private final SplittableRandom random;
    private final LocalDate day;
    private final Instant dayZero;
    private int nextFlightNumber = FIRST_FLIGHT_NUMBER;
    private int nextItineraryNumber = 1;

    private CatalogueGenerator(SplittableRandom random, LocalDate day) {
        this.random = random;
        this.day = day;
        this.dayZero = day.atStartOfDay().toInstant(java.time.ZoneOffset.UTC);
    }

    /**
     * Generates a catalogue whose every day holds a number of itineraries inside the volume's
     * range. Depends only on the seed, the date and the volume, never on the window's extent.
     */
    public static FlightCatalogue generate(long seed, CatalogueWindow window, DailyVolume volume) {
        SplittableRandom shared = new SplittableRandom(seed);
        List<String> airports = List.copyOf(shuffled(shared, AIRPORT_CODES).subList(0,
                MIN_AIRPORTS + shared.nextInt(MAX_AIRPORTS - MIN_AIRPORTS + 1)));
        List<Carrier> carriers = List.copyOf(shuffled(shared, CARRIERS).subList(0,
                MIN_CARRIERS + shared.nextInt(CARRIERS.size() - MIN_CARRIERS + 1)));

        List<CatalogueItinerary> itineraries = window.dates().stream()
                .map(date -> new CatalogueGenerator(new SplittableRandom(mix(seed, date.toEpochDay())), date)
                        .buildDay(airports, carriers, volume))
                .flatMap(List::stream)
                .toList();
        return new FlightCatalogue(window, airports, itineraries);
    }

    /** Fixed 64-bit mixing (SplitMix64 finaliser) of the seed and the day number. */
    private static long mix(long seed, long epochDay) {
        return mix64(seed ^ mix64(epochDay * 0x9E3779B97F4A7C15L));
    }

    private static long mix64(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    /**
     * Builds a day. Each provider draws how many itineraries it serves that day, inside the volume's
     * range; the day's pool of itineraries is sized so those offers can overlap between providers.
     * Connections are made by extending a direct flight with a new second leg, so no pair search is
     * needed and the cost is linear in the pool size.
     */
    private List<CatalogueItinerary> buildDay(List<String> airports, List<Carrier> carriers, DailyVolume volume) {
        Map<ProviderId, Integer> quotas = new EnumMap<>(ProviderId.class);
        for (ProviderId provider : ProviderId.values()) {
            quotas.put(provider, volume.min() + random.nextInt(volume.max() - volume.min() + 1));
        }
        int count = poolSize(quotas);
        int invalidCount = count < MIN_COVERAGE_COUNT ? 0 : DEFECTS.size();
        int connectingCount = count < MIN_COVERAGE_COUNT ? 0 : Math.max(2, count / 5);
        int directCount = count - invalidCount - connectingCount;

        List<Flight> flights = directFlights(directCount, airports, carriers);
        List<Draft> directs = flights.stream()
                .map(flight -> new Draft(List.of(flight.segment()), flight.baseCents(), Defect.NONE))
                .toList();
        List<Draft> connections = new ArrayList<>(connectingCount);
        for (int i = 0; i < connectingCount; i++) {
            connections.add(sizedConnection(flights, airports, carriers));
        }
        List<Draft> invalid = invalidCount == 0
                ? List.of()
                : invalidItineraries(flights, airports, carriers);

        // Valid itineraries come first, so the forced offerings land on valid ones and a day at the
        // minimum coverage count still has itineraries offered by one, two and all providers.
        List<Draft> drafts = Stream.of(directs, connections, invalid).flatMap(List::stream).toList();
        return assignProviders(drafts, offerMasks(drafts.size(), quotas));
    }

    /**
     * The number of itineraries in the day's pool: enough that the providers' offers overlap as they
     * did before, and never fewer than the largest quota, so a provider never repeats an itinerary.
     */
    private static int poolSize(Map<ProviderId, Integer> quotas) {
        long total = quotas.values().stream().mapToLong(Integer::longValue).sum();
        int largest = quotas.values().stream().mapToInt(Integer::intValue).max().orElseThrow();
        return (int) Math.max(largest, total * POOL_NUMERATOR / POOL_DENOMINATOR);
    }

    private Draft sizedConnection(List<Flight> flights, List<String> airports, List<Carrier> carriers) {
        Flight first = flights.get(random.nextInt(flights.size()));
        Segment firstSegment = first.segment();
        String hub = firstSegment.destination();
        int departure = arrivalMinutes(firstSegment) + MIN_LAYOVER + random.nextInt(MAX_LAYOVER - MIN_LAYOVER + 1);
        String destination = anyAirportExcept(airports, hub, firstSegment.origin());
        Carrier carrier = carriers.get(random.nextInt(carriers.size()));
        int duration = 60 + 5 * random.nextInt(73);
        int secondBaseCents = 3000 + random.nextInt(37001);
        Segment second = segment(carrier, hub, destination, departure, duration);
        int baseCents = (first.baseCents() + secondBaseCents) * 90 / 100;
        return new Draft(List.of(firstSegment, second), baseCents, Defect.NONE);
    }

    private List<Flight> directFlights(int count, List<String> airports, List<Carrier> carriers) {
        List<Flight> flights = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            String origin = airports.get(random.nextInt(airports.size()));
            String destination = anyAirportExcept(airports, origin);
            Carrier carrier = carriers.get(random.nextInt(carriers.size()));
            int departure = (5 * 60) + 5 * random.nextInt(17 * 12); // 05:00 to 22:00, every 5 minutes
            int duration = 60 + 5 * random.nextInt(73);              // 1h to 7h
            int baseCents = 3000 + random.nextInt(37001);            // 30.00 to 400.00
            flights.add(new Flight(segment(carrier, origin, destination, departure, duration), baseCents));
        }
        return flights;
    }

    /** One invalid itinerary per defect kind. */
    private List<Draft> invalidItineraries(List<Flight> flights, List<String> airports, List<Carrier> carriers) {
        List<Draft> drafts = new ArrayList<>();
        for (Defect defect : DEFECTS) {
            drafts.add(invalidItinerary(defect, flights, airports, carriers));
        }
        return drafts;
    }

    private Draft invalidItinerary(Defect defect, List<Flight> flights, List<String> airports, List<Carrier> carriers) {
        Flight first = flights.get(random.nextInt(flights.size()));
        Segment firstSegment = first.segment();
        String hub = firstSegment.destination();
        int arrival = arrivalMinutes(firstSegment);

        String secondOrigin = hub;
        int secondDeparture;
        switch (defect) {
            case SECOND_LEG_BEFORE_FIRST_ARRIVAL -> secondDeparture = arrival - (10 + random.nextInt(41));
            case SHORT_LAYOVER -> secondDeparture = arrival + 5 + random.nextInt(25); // 5 to 29 minutes
            case AIRPORT_MISMATCH -> {
                secondDeparture = arrival + 60 + random.nextInt(121);
                secondOrigin = anyAirportExcept(airports, hub);
            }
            // 13 to 24 hours: above the 12 hour limit. May land on the next day, which does not
            // move the itinerary, because its date is the first segment's departure date.
            case LONG_LAYOVER -> secondDeparture = arrival + 13 * 60 + random.nextInt(11 * 60 + 1);
            case ARRIVAL_BEFORE_DEPARTURE, SAME_ORIGIN_AND_DESTINATION ->
                    secondDeparture = arrival + 60 + random.nextInt(121); // a valid layover of 60 to 180 minutes
            default -> throw new IllegalArgumentException("Not a defect: " + defect);
        }
        // SAME_ORIGIN_AND_DESTINATION lands where it starts (the hub); the others land elsewhere.
        String secondDestination = defect == Defect.SAME_ORIGIN_AND_DESTINATION
                ? secondOrigin
                : anyAirportExcept(airports, secondOrigin);
        Carrier carrier = carriers.get(random.nextInt(carriers.size()));
        int duration = defect == Defect.ARRIVAL_BEFORE_DEPARTURE
                ? -(10 + random.nextInt(50))                 // arrives 10 to 59 minutes before it departs
                : 60 + 5 * random.nextInt(73);
        Segment second = segment(carrier, secondOrigin, secondDestination, secondDeparture, duration);

        int baseCents = (first.baseCents() + 3000 + random.nextInt(17001)) * 90 / 100;
        return new Draft(List.of(firstSegment, second), baseCents, defect);
    }

    /**
     * Gives each draft the providers of its mask and their prices. A draft that no provider offers
     * is left out, so every itinerary of the catalogue is served by at least one provider.
     */
    private List<CatalogueItinerary> assignProviders(List<Draft> drafts, int[] masks) {
        List<CatalogueItinerary> itineraries = new ArrayList<>(drafts.size());
        for (int i = 0; i < drafts.size(); i++) {
            if (masks[i] == 0) {
                continue;
            }
            Draft draft = drafts.get(i);
            String id = String.format(Locale.ROOT, "D%s-I%04d", DAY_ID.format(day), nextItineraryNumber++);
            itineraries.add(new CatalogueItinerary(id, draft.segments(),
                    pricesFor(providersIn(masks[i]), draft.baseCents()), draft.defect()));
        }
        return itineraries;
    }

    /**
     * Decides which providers offer each of {@code items} itineraries, as one bit per provider, so
     * that every provider offers exactly its quota. The first itineraries are offered by all
     * providers, then all but one, then one, so every kind exists for every seed. Then each provider
     * takes itineraries nobody offers yet before it takes ones that others already offer, which
     * leaves every itinerary offered whenever the quotas allow it.
     */
    private int[] offerMasks(int items, Map<ProviderId, Integer> quotas) {
        ProviderId[] providers = ProviderId.values();
        int[] masks = new int[items];
        int[] remaining = new int[providers.length];
        for (ProviderId provider : providers) {
            remaining[provider.ordinal()] = quotas.get(provider);
        }
        for (int i = 0; i < Math.min(FORCED_PREFIX_SIZE, items); i++) {
            int[] candidates = providerIndexes(remaining);
            int wanted = Math.min(providers.length - i, candidates.length);
            for (int chosen : sample(candidates, wanted)) {
                masks[i] |= 1 << chosen;
                remaining[chosen]--;
            }
        }
        for (ProviderId provider : providers) {
            int index = provider.ordinal();
            int[] unoffered = itemsWhere(masks, mask -> mask == 0);
            int[] picked = sample(unoffered, Math.min(remaining[index], unoffered.length));
            for (int item : picked) {
                masks[item] |= 1 << index;
            }
            int[] others = itemsWhere(masks, mask -> (mask & (1 << index)) == 0);
            for (int item : sample(others, remaining[index] - picked.length)) {
                masks[item] |= 1 << index;
            }
        }
        return masks;
    }

    private static int[] providerIndexes(int[] remaining) {
        return IntStream.range(0, remaining.length).filter(i -> remaining[i] > 0).toArray();
    }

    private static int[] itemsWhere(int[] masks, IntPredicate test) {
        return IntStream.range(0, masks.length).filter(i -> test.test(masks[i])).toArray();
    }

    /** {@code count} distinct values of {@code pool}, drawn by a partial Fisher-Yates shuffle. */
    private int[] sample(int[] pool, int count) {
        int[] copy = pool.clone();
        for (int i = 0; i < count; i++) {
            int j = i + random.nextInt(copy.length - i);
            int swap = copy[i];
            copy[i] = copy[j];
            copy[j] = swap;
        }
        return Arrays.copyOf(copy, count);
    }

    private static List<ProviderId> providersIn(int mask) {
        return Stream.of(ProviderId.values())
                .filter(provider -> (mask & (1 << provider.ordinal())) != 0)
                .toList();
    }

    /** Base price times a provider factor in [0.90, 1.15]; equal prices are nudged apart by a cent. */
    private Map<ProviderId, Money> pricesFor(List<ProviderId> providers, int baseCents) {
        Map<ProviderId, Money> prices = new EnumMap<>(ProviderId.class);
        Set<Integer> usedCents = new LinkedHashSet<>();
        for (ProviderId provider : providers) {
            int factorPermille = 900 + random.nextInt(251);
            int cents = (int) (((long) baseCents * factorPermille + 500) / 1000);
            while (!usedCents.add(cents)) {
                cents++;
            }
            prices.put(provider, new Money(BigDecimal.valueOf(cents, 2), CURRENCY));
        }
        return prices;
    }

    /** A new flight whose departure is {@code departureMinutes} after midnight of day 0. */
    private Segment segment(Carrier carrier, String origin, String destination,
                            int departureMinutes, int durationMinutes) {
        String flightNumber = carrier.code() + nextFlightNumber++;
        Instant departure = dayZero.plus(Duration.ofMinutes(departureMinutes));
        return new Segment(carrier.code(), carrier.name(), flightNumber, origin, destination,
                departure, departure.plus(Duration.ofMinutes(durationMinutes)));
    }

    private String anyAirportExcept(List<String> airports, String excluded, String alsoExcluded) {
        List<String> options = airports.stream()
                .filter(code -> !code.equals(excluded) && !code.equals(alsoExcluded))
                .toList();
        return options.get(random.nextInt(options.size()));
    }

    private String anyAirportExcept(List<String> airports, String excluded) {
        List<String> options = airports.stream().filter(code -> !code.equals(excluded)).toList();
        return options.get(random.nextInt(options.size()));
    }

    private static <T> List<T> shuffled(SplittableRandom random, List<T> source) {
        List<T> copy = new ArrayList<>(source);
        for (int i = copy.size() - 1; i > 0; i--) {
            int j = random.nextInt(i + 1);
            T swap = copy.get(i);
            copy.set(i, copy.get(j));
            copy.set(j, swap);
        }
        return copy;
    }

    private int arrivalMinutes(Segment segment) {
        return (int) Duration.between(dayZero, segment.arrival()).toMinutes();
    }
}
