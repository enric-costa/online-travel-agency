package com.ota.mock.domain;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Resolves the dated catalogue into concrete offers for one provider.
 * Only the filters present in the criteria apply. Pure and deterministic: the same catalogue
 * and criteria always give the same ordered list.
 */
public final class FlightSearch {

    private static final Comparator<ProviderOffer> ORDER = Comparator
            .comparing((ProviderOffer offer) -> offer.segments().getFirst().departure())
            .thenComparing(ProviderOffer::offerId);

    /** Itineraries by departure date (UTC), in date order, each keeping catalogue order. */
    private final Map<LocalDate, List<CatalogueItinerary>> byDate;

    public FlightSearch(FlightCatalogue catalogue) {
        Objects.requireNonNull(catalogue, "catalogue");
        this.byDate = catalogue.itineraries().stream()
                .filter(itinerary -> !itinerary.segments().isEmpty())
                .collect(Collectors.groupingBy(CatalogueItinerary::departureDate, TreeMap::new,
                        Collectors.toUnmodifiableList()));
    }

    /** Offers by {@code provider} matching the present criteria; an undated search scans the whole window. */
    public List<ProviderOffer> search(ProviderId provider, SearchCriteria criteria) {
        Objects.requireNonNull(provider, "provider");
        Objects.requireNonNull(criteria, "criteria");
        return candidates(criteria)
                .filter(itinerary -> itinerary.priceByProvider().containsKey(provider))
                .filter(itinerary -> criteria.origin()
                        .map(origin -> itinerary.segments().getFirst().origin().equals(origin)).orElse(true))
                .filter(itinerary -> criteria.destination()
                        .map(destination -> itinerary.segments().getLast().destination().equals(destination))
                        .orElse(true))
                .map(itinerary -> toOffer(provider, itinerary))
                .sorted(ORDER)
                .toList();
    }

    private Stream<CatalogueItinerary> candidates(SearchCriteria criteria) {
        return criteria.date()
                .map(date -> byDate.getOrDefault(date, List.of()).stream())
                .orElseGet(() -> byDate.values().stream().flatMap(List::stream));
    }

    private static ProviderOffer toOffer(ProviderId provider, CatalogueItinerary itinerary) {
        return new ProviderOffer(provider, provider.name() + "-" + itinerary.itineraryId(),
                itinerary.segments(), itinerary.priceByProvider().get(provider));
    }
}
