package com.ota.domain;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class SearchKeepsOnlyValidOffersPropertyTest {

    private static final int CASES = 150;
    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private static final FlightSearch SEARCH = new FlightSearch("MAD", "LHR", LocalDate.of(2030, 1, 15));
    private static final Markup MARKUP = new Markup(BigDecimal.ZERO);

    static LongStream seeds() {
        return LongStream.rangeClosed(1, CASES);
    }

    /** Offers a provider returns, split into everything it returns and the part that is valid by construction. */
    private record Stock(List<ProviderOffer> all, List<ProviderOffer> valid) { }

    /**
     * <b>Validates: Requirements 5.1, 5.2, 5.3, 5.5</b>
     */
    @DisplayName("Feature: 008_itinerary_validation, Property 5: Search keeps exactly the valid offers")
    @ParameterizedTest(name = "Feature: 008_itinerary_validation, Property 5: Search keeps exactly the valid offers "
            + "[seed={0}]")
    @MethodSource("seeds")
    void searchKeepsExactlyTheValidOffers(long seed) {
        Random random = new Random(seed);
        ValidationOfferGenerator generator = new ValidationOfferGenerator(seed);
        LayoverPolicy policy = generator.policy();
        ItineraryValidator validator = ItineraryValidator.standard(policy);
        boolean onlyValid = seed % 5 == 0;

        // Valid templates that several providers sell (overlapping itinerary keys).
        List<ProviderOffer> templates = IntStream.range(0, 1 + random.nextInt(4))
                .mapToObj(i -> generator.validOffer(policy)).toList();

        List<ProviderId> ids = List.of(ProviderId.values());
        List<Stock> stocks = ids.stream()
                .map(id -> stock(random, generator, policy, templates, id, onlyValid))
                .toList();

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            AggregatedResult result = search(ids, stocks, false, validator, executor);
            AggregatedResult validOnly = search(ids, stocks, true, validator, executor);

            // Same itineraries as a search over only the valid offers, in the same order.
            assertThat(result.itineraries()).as("itineraries for seed %d", seed)
                    .containsExactlyElementsOf(validOnly.itineraries());

            // Nothing comes from a rejected offer, and every returned offer passes the standard rules.
            List<ProviderOffer> validOffers = stocks.stream().flatMap(s -> s.valid().stream()).toList();
            assertThat(result.itineraries()).allSatisfy(itinerary -> {
                assertThat(validOffers).contains(itinerary.offer());
                assertThat(validator.isValid(itinerary.offer())).isTrue();
            });

            // Valid wins: each key sold validly is returned with the cheapest valid price, never a cheaper invalid.
            assertThat(result.itineraries().stream().map(PricedItinerary::offer).toList())
                    .containsExactlyElementsOf(CheapestOffers.select(validOffers));

            if (onlyValid) {
                // With only valid offers the result is the plain spec 007 selection.
                List<ProviderOffer> every = stocks.stream().flatMap(s -> s.all().stream()).toList();
                assertThat(result.itineraries().stream().map(PricedItinerary::offer).toList())
                        .containsExactlyElementsOf(CheapestOffers.select(every));
            }
        }
    }

    private static AggregatedResult search(List<ProviderId> ids, List<Stock> stocks, boolean validOnly,
            ItineraryValidator validator, ExecutorService executor) {
        List<FlightProvider> providers = IntStream.range(0, ids.size())
                .<FlightProvider>mapToObj(i -> FakeFlightProvider.returning(ids.get(i),
                        validOnly ? stocks.get(i).valid() : stocks.get(i).all()))
                .toList();
        return new SearchFlights(providers, executor, TIMEOUT, TestPolicies.markup(MARKUP), validator, TestPolicies.noSurcharge()).search(SEARCH);
    }

    private static Stock stock(Random random, ValidationOfferGenerator generator, LayoverPolicy policy,
            List<ProviderOffer> templates, ProviderId id, boolean onlyValid) {
        List<ProviderOffer> all = new ArrayList<>();
        List<ProviderOffer> valid = new ArrayList<>();
        int count = random.nextInt(6);
        for (int i = 0; i < count; i++) {
            String offerId = id + "-" + i;
            ProviderOffer template = templates.get(random.nextInt(templates.size()));
            int kind = onlyValid ? random.nextInt(2) : random.nextInt(4);
            switch (kind) {
                // A valid offer for a shared itinerary, at a random price.
                case 0 -> {
                    ProviderOffer offer = with(id, offerId, template.segments(), price(random, 20000));
                    all.add(offer);
                    valid.add(offer);
                }
                // A valid offer for a fresh itinerary.
                case 1 -> {
                    ProviderOffer fresh = generator.validOffer(policy);
                    ProviderOffer offer = with(id, offerId, fresh.segments(), price(random, 20000));
                    all.add(offer);
                    valid.add(offer);
                }
                // An invalid twin: same key as a template (arrival is not part of the key) but cheapest of all.
                case 2 -> all.add(with(id, offerId, arrivalBeforeDeparture(template, random), price(random, 100)));
                // An unrelated invalid offer that is also very cheap.
                default -> {
                    ProviderOffer broken = generator.breakOneCondition(generator.validOffer(policy), policy).offer();
                    all.add(with(id, offerId, broken.segments(), price(random, 100)));
                }
            }
        }
        return new Stock(all, valid);
    }

    /** Same departures, so the same key, with one segment arriving before it departs. */
    private static List<FlightSegment> arrivalBeforeDeparture(ProviderOffer template, Random random) {
        int broken = random.nextInt(template.segments().size());
        return IntStream.range(0, template.segments().size())
                .mapToObj(i -> {
                    FlightSegment s = template.segments().get(i);
                    return i != broken ? s : new FlightSegment(s.carrierCode(), s.carrierName(), s.flightNumber(),
                            s.origin(), s.destination(), s.departure(), s.departure().minusSeconds(60));
                })
                .toList();
    }

    private static ProviderOffer with(ProviderId id, String offerId, List<FlightSegment> segments, Money price) {
        return new ProviderOffer(id, offerId, segments, price);
    }

    /** Prices in cents below the bound; invalid offers use a bound under every valid price's minimum range. */
    private static Money price(Random random, int boundCents) {
        int cents = boundCents == 100 ? 1 + random.nextInt(100) : 200 + random.nextInt(boundCents);
        return new Money(BigDecimal.valueOf(cents, 2), "EUR");
    }
}
