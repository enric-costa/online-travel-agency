package com.ota.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ota.domain.Direction;
import com.ota.domain.FlightSearch;
import com.ota.domain.OfferFilter;
import com.ota.domain.PageAnchor;
import com.ota.domain.PagedFlightSearcher;
import com.ota.domain.ProviderId;
import com.ota.domain.ProviderOutcome;
import com.ota.domain.SearchKey;
import com.ota.domain.SearchPage;
import com.ota.domain.SortPosition;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Feature: 014_search_filters_and_ui, Property 5: A cursor works only with its own filter.
 * For any two filters and a cursor created with the first, the controller accepts the cursor when the
 * request filter equals the first (whatever the price scale, carrier order or case) and rejects it with
 * 400 INVALID_CURSOR, before any store read, when it differs.
 * <p>Validates: Requirements 6.2, 6.3, 6.4. Seeded generators, no property-based testing library.
 */
@WebMvcTest(value = ItinerariesController.class, properties = "result-store.enabled=true")
@Import(PagingConfiguration.class)
class CursorFilterBindingPropertyTest {

    private static final String PATH = "/api/itineraries";
    private static final SearchKey KEY = new SearchKey(LocalDate.of(2026, 6, 1), "MAD", "BCN");
    private static final FlightSearch SEARCH = new FlightSearch("MAD", "BCN", LocalDate.of(2026, 6, 1));
    private static final List<String> CARRIER_POOL = List.of("IB", "VY", "FR", "U2", "BA", "A3");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private CursorCodec codec;

    @MockitoBean
    private PagedFlightSearcher pagedSearcher;

    static Stream<Long> seeds() {
        return LongStream.rangeClosed(1, 150).boxed();
    }

    @ParameterizedTest(name = "seed {0}")
    @MethodSource("seeds")
    void cursorIsAcceptedWithEqualFilterInAnyNotation(long seed) throws Exception {
        Random random = new Random(seed);
        OfferFilter filter = randomFilter(random);
        PageAnchor anchor = anchor(random, filter);
        SearchPage page = new SearchPage(List.of(), outcomes(), Optional.empty(), Optional.empty());
        when(pagedSearcher.page(any(), any())).thenReturn(page);

        mockMvc.perform(withFilterParams(search().param("cursor", codec.encode(anchor)), filter, random))
                .andExpect(status().isOk());

        verify(pagedSearcher).page(SEARCH, anchor);
    }

    @ParameterizedTest(name = "seed {0}")
    @MethodSource("seeds")
    void cursorIsRejectedWithADifferentFilterWithoutReadingTheStore(long seed) throws Exception {
        Random random = new Random(seed);
        OfferFilter anchorFilter = randomFilter(random);
        OfferFilter requestFilter;
        do {
            requestFilter = randomFilter(random);
        } while (requestFilter.equals(anchorFilter));
        PageAnchor anchor = anchor(random, anchorFilter);

        String body = mockMvc.perform(withFilterParams(search().param("cursor", codec.encode(anchor)),
                        requestFilter, random))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_CURSOR"))
                .andReturn().getResponse().getContentAsString();

        verify(pagedSearcher, never()).page(any(), any());
        verify(pagedSearcher, never()).firstPage(any(), any());
        assertThat(body).doesNotContain(anchor.resultSetId().toString());
    }

    /** Small pools so that equal and near-equal filters (same carriers, other price) both occur. */
    private static OfferFilter randomFilter(Random random) {
        Optional<BigDecimal> maxPrice = random.nextInt(3) == 0 ? Optional.empty()
                : Optional.of(BigDecimal.valueOf(random.nextInt(4) * 50L + (random.nextBoolean() ? 0 : 25), 0)
                        .add(BigDecimal.valueOf(random.nextInt(3) * 25L, 2)));
        Set<String> carriers = IntStream.range(0, random.nextInt(4))
                .mapToObj(i -> CARRIER_POOL.get(random.nextInt(CARRIER_POOL.size())))
                .collect(Collectors.toSet());
        return new OfferFilter(maxPrice, carriers);
    }

    /** Renders the filter as request parameters with another price scale, carrier order and case. */
    private static MockHttpServletRequestBuilder withFilterParams(MockHttpServletRequestBuilder request,
            OfferFilter filter, Random random) {
        filter.maxPrice().ifPresent(price -> {
            int minScale = Math.max(price.stripTrailingZeros().scale(), 0);
            int scale = minScale + random.nextInt(3 - minScale);
            request.param("maxPrice", price.setScale(scale).toPlainString());
        });
        List<String> carriers = new ArrayList<>(filter.carriers());
        Collections.shuffle(carriers, random);
        if (!carriers.isEmpty()) {
            request.param("carrier", carriers.stream()
                    .map(c -> random.nextBoolean() ? c.toLowerCase(Locale.ROOT) : c).toArray(String[]::new));
        }
        return request;
    }

    private static PageAnchor anchor(Random random, OfferFilter filter) {
        return new PageAnchor(new UUID(random.nextLong(), random.nextLong()), KEY,
                random.nextBoolean() ? Direction.FORWARD : Direction.BACKWARD,
                new SortPosition(BigDecimal.valueOf(random.nextInt(100_000), 2), "IT-" + random.nextInt(1000)),
                filter);
    }

    private static MockHttpServletRequestBuilder search() {
        return get(PATH).param("origin", "MAD").param("destination", "BCN").param("date", "2026-06-01");
    }

    private static List<ProviderOutcome> outcomes() {
        return Stream.of(ProviderId.ALPHA, ProviderId.BETA, ProviderId.GAMMA)
                .map(p -> new ProviderOutcome(p, ProviderOutcome.Status.SUCCESS, Duration.ofMillis(1)))
                .toList();
    }
}
