package com.ota.mock.domain;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SplittableRandom;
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
    private static final int MINUTES_PER_DAY = 24 * 60;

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
    // Direct flights plus the few shifted copies and defect segments stay below 999.
    private static final int MIN_DIRECT_FLIGHTS = 200;
    private static final int MAX_DIRECT_FLIGHTS = 600;
    private static final int MIN_CONNECTIONS = 60;
    private static final int MAX_CONNECTIONS = 150;
    private static final int INVALID_PER_DEFECT = 2;
    private static final int FIRST_FLIGHT_NUMBER = 1000;
    // From this daily count upwards the sized path includes every kind of itinerary.
    private static final int MIN_COVERAGE_COUNT = 10;

    private static final int MIN_LAYOVER = 45;
    private static final int MAX_LAYOVER = 6 * 60;
    private static final int MAX_DAY_OFFSET = 1;
    private static final DateTimeFormatter DAY_ID = DateTimeFormatter.BASIC_ISO_DATE;

    private static final List<Defect> DEFECTS = List.of(
            Defect.SECOND_LEG_BEFORE_FIRST_ARRIVAL, Defect.SHORT_LAYOVER, Defect.AIRPORT_MISMATCH);

    private record Carrier(String code, String name) {}

    /** A scheduled flight with the base price (in cents) that provider prices derive from. */
    private record Flight(Segment segment, int baseCents) {}

    private record Candidate(Flight first, Segment second) {}

    private record Draft(List<Segment> segments, int baseCents, Defect defect) {}

    /** How many providers offer an itinerary. */
    private enum Offering { ALL, TWO, ONE }

    private static final List<Offering> FORCED_PREFIX = List.of(Offering.ALL, Offering.TWO, Offering.ONE);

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
     * Generates the catalogue for the seed and window. The same seed and window always give an
     * equal catalogue, and a date gives the same itineraries in any window that contains it.
     */
    public static FlightCatalogue generate(long seed, CatalogueWindow window) {
        return generate(seed, window, CatalogueGenerator::buildDay);
    }

    /**
     * Generates a catalogue whose every day holds a number of itineraries inside the volume's
     * range. Depends only on the seed, the date and the volume, never on the window's extent.
     */
    public static FlightCatalogue generate(long seed, CatalogueWindow window, DailyVolume volume) {
        return generate(seed, window,
                (generator, airports, carriers) -> generator.buildSizedDay(airports, carriers, volume));
    }

    @FunctionalInterface
    private interface DayBuilder {
        List<CatalogueItinerary> build(CatalogueGenerator generator, List<String> airports, List<Carrier> carriers);
    }

    private static FlightCatalogue generate(long seed, CatalogueWindow window, DayBuilder dayBuilder) {
        SplittableRandom shared = new SplittableRandom(seed);
        List<String> airports = List.copyOf(shuffled(shared, AIRPORT_CODES).subList(0,
                MIN_AIRPORTS + shared.nextInt(MAX_AIRPORTS - MIN_AIRPORTS + 1)));
        List<Carrier> carriers = List.copyOf(shuffled(shared, CARRIERS).subList(0,
                MIN_CARRIERS + shared.nextInt(CARRIERS.size() - MIN_CARRIERS + 1)));

        List<CatalogueItinerary> itineraries = window.dates().stream()
                .map(date -> dayBuilder.build(
                        new CatalogueGenerator(new SplittableRandom(mix(seed, date.toEpochDay())), date),
                        airports, carriers))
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

    private List<CatalogueItinerary> buildDay(List<String> airports, List<Carrier> carriers) {
        List<Flight> flights = directFlights(airports, carriers);

        List<Draft> directs = flights.stream()
                .map(flight -> new Draft(List.of(flight.segment()), flight.baseCents(), Defect.NONE))
                .toList();
        List<Draft> connections = validConnections(flights);
        List<Draft> invalid = invalidItineraries(flights, airports, carriers);

        return Stream.of(
                        assignProviders(directs, true),
                        assignProviders(connections, true),
                        assignProviders(invalid, false))
                .flatMap(List::stream)
                .toList();
    }

    /**
     * Builds a day with a drawn count of itineraries. Connections are made by extending a direct
     * flight with a new second leg, so no pair search is needed and the cost is linear in the count.
     */
    private List<CatalogueItinerary> buildSizedDay(List<String> airports, List<Carrier> carriers, DailyVolume volume) {
        int count = volume.min() + random.nextInt(volume.max() - volume.min() + 1);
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
                : invalidItineraries(flights, airports, carriers, 1);

        return Stream.of(
                        assignProviders(directs, true),
                        assignProviders(connections, true),
                        assignProviders(invalid, false))
                .flatMap(List::stream)
                .toList();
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

    private List<Flight> directFlights(List<String> airports, List<Carrier> carriers) {
        int count = MIN_DIRECT_FLIGHTS + random.nextInt(MAX_DIRECT_FLIGHTS - MIN_DIRECT_FLIGHTS + 1);
        return directFlights(count, airports, carriers);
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

    /** Pairs flights through a hub where some day offset gives a layover in the valid range. */
    private List<Draft> validConnections(List<Flight> flights) {
        List<Candidate> candidates = new ArrayList<>();
        for (Flight first : flights) {
            for (Flight second : flights) {
                if (!first.segment().destination().equals(second.segment().origin())
                        || second.segment().destination().equals(first.segment().origin())) {
                    continue;
                }
                connectingCopy(first.segment(), second.segment())
                        .ifPresent(shifted -> candidates.add(new Candidate(first, shifted)));
            }
        }
        // The candidate pool is far larger than the maximum, so the draw below always completes.
        int wanted = Math.min(candidates.size(),
                MIN_CONNECTIONS + random.nextInt(MAX_CONNECTIONS - MIN_CONNECTIONS + 1));
        Set<Integer> chosen = new LinkedHashSet<>();
        while (chosen.size() < wanted) {
            chosen.add(random.nextInt(candidates.size()));
        }
        return chosen.stream()
                .map(candidates::get)
                .map(c -> {
                    Flight secondFlight = flightFor(flights, c.second());
                    int baseCents = (c.first().baseCents() + secondFlight.baseCents()) * 90 / 100;
                    return new Draft(List.of(c.first().segment(), c.second()), baseCents, Defect.NONE);
                })
                .toList();
    }

    /** The second flight moved to the day offset that gives a valid layover, if there is one. */
    private Optional<Segment> connectingCopy(Segment first, Segment second) {
        int arrival = arrivalMinutes(first);
        int secondTimeOfDay = departureMinutes(second);
        return IntStream.rangeClosed(0, MAX_DAY_OFFSET)
                .filter(day -> {
                    int layover = secondTimeOfDay + day * MINUTES_PER_DAY - arrival;
                    return layover >= MIN_LAYOVER && layover <= MAX_LAYOVER;
                })
                .boxed()
                .findFirst()
                .map(day -> new Segment(second.carrierCode(), second.carrierName(),
                        second.flightNumber(), second.origin(), second.destination(),
                        second.departure().plus(Duration.ofDays(day)),
                        second.arrival().plus(Duration.ofDays(day))));
    }

    private static Flight flightFor(List<Flight> flights, Segment shifted) {
        return flights.stream()
                .filter(flight -> flight.segment().flightNumber().equals(shifted.flightNumber()))
                .findFirst()
                .orElseThrow();
    }

    private List<Draft> invalidItineraries(List<Flight> flights, List<String> airports, List<Carrier> carriers) {
        return invalidItineraries(flights, airports, carriers, INVALID_PER_DEFECT);
    }

    private List<Draft> invalidItineraries(List<Flight> flights, List<String> airports, List<Carrier> carriers,
                                           int perDefect) {
        List<Draft> drafts = new ArrayList<>();
        for (Defect defect : DEFECTS) {
            for (int i = 0; i < perDefect; i++) {
                drafts.add(invalidItinerary(defect, flights, airports, carriers));
            }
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
            default -> throw new IllegalArgumentException("Not a defect: " + defect);
        }
        String secondDestination = anyAirportExcept(airports, secondOrigin);
        Carrier carrier = carriers.get(random.nextInt(carriers.size()));
        int duration = 60 + 5 * random.nextInt(73);
        Segment second = segment(carrier, secondOrigin, secondDestination, secondDeparture, duration);

        int baseCents = (first.baseCents() + 3000 + random.nextInt(17001)) * 90 / 100;
        return new Draft(List.of(firstSegment, second), baseCents, defect);
    }

    /**
     * Gives each draft its providers and prices. With {@code forcePrefix}, the first drafts are
     * offered by all three, then two, then one provider, so every kind exists for every seed.
     */
    private List<CatalogueItinerary> assignProviders(List<Draft> drafts, boolean forcePrefix) {
        List<CatalogueItinerary> itineraries = new ArrayList<>(drafts.size());
        for (int i = 0; i < drafts.size(); i++) {
            Offering offering = forcePrefix && i < FORCED_PREFIX.size()
                    ? FORCED_PREFIX.get(i)
                    : randomOffering();
            Draft draft = drafts.get(i);
            String id = String.format(Locale.ROOT, "D%s-I%04d", DAY_ID.format(day), nextItineraryNumber++);
            itineraries.add(new CatalogueItinerary(id, draft.segments(),
                    pricesFor(providersFor(offering), draft.baseCents()), draft.defect()));
        }
        return itineraries;
    }

    private Offering randomOffering() {
        int roll = random.nextInt(100);
        if (roll < 25) {
            return Offering.ALL;
        }
        return roll < 60 ? Offering.TWO : Offering.ONE;
    }

    private List<ProviderId> providersFor(Offering offering) {
        List<ProviderId> all = List.of(ProviderId.values());
        return switch (offering) {
            case ALL -> all;
            case TWO -> {
                ProviderId left = all.get(random.nextInt(all.size()));
                yield all.stream().filter(provider -> provider != left).toList();
            }
            case ONE -> List.of(all.get(random.nextInt(all.size())));
        };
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

    private int departureMinutes(Segment segment) {
        return (int) Duration.between(dayZero, segment.departure()).toMinutes();
    }

    private int arrivalMinutes(Segment segment) {
        return (int) Duration.between(dayZero, segment.arrival()).toMinutes();
    }
}
