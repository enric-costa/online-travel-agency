package com.ota.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ota.domain.OfferFilter;
import com.ota.domain.Direction;
import com.ota.domain.FlightSearch;
import com.ota.domain.FlightSearcher;
import com.ota.domain.FlightSegment;
import com.ota.domain.Markup;
import com.ota.domain.Money;
import com.ota.domain.PageAnchor;
import com.ota.domain.PageUnavailableException;
import com.ota.domain.PagedFlightSearcher;
import com.ota.domain.PricedItinerary;
import com.ota.domain.ProviderId;
import com.ota.domain.ProviderOffer;
import com.ota.domain.ProviderOutcome;
import com.ota.domain.ResultSetExpiredException;
import com.ota.domain.SearchKey;
import com.ota.domain.SearchPage;
import com.ota.domain.SortPosition;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;
import java.util.stream.LongStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Paging behaviour of the itineraries endpoint through Spring MVC, with a stubbed {@link PagedFlightSearcher}
 * (store enabled, so the unpaged adapter is not created) and the real cursor codec.
 */
@WebMvcTest(value = ItinerariesController.class, properties = "result-store.enabled=true")
@Import(PagingConfiguration.class)
class ItinerariesPagingApiTest {

    private static final String PATH = "/api/itineraries";
    private static final SearchKey KEY = new SearchKey(LocalDate.of(2026, 6, 1), "MAD", "BCN");
    private static final FlightSearch SEARCH = new FlightSearch("MAD", "BCN", LocalDate.of(2026, 6, 1));

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private CursorCodec codec;

    @MockitoBean
    private PagedFlightSearcher pagedSearcher;

    // --- Property 6: Cursor is bound to its search (validates 6.5, 6.6) ---

    static Stream<Long> seeds() {
        return LongStream.rangeClosed(1, 120).boxed();
    }

    @ParameterizedTest(name = "seed {0}")
    @MethodSource("seeds")
    void cursorOfAnotherSearchIsRejectedAndNoPageIsRead(long seed) throws Exception {
        Random random = new Random(seed);
        SearchKey anchorKey = randomKey(random);
        SearchKey requestKey;
        do {
            requestKey = randomKey(random);
        } while (requestKey.equals(anchorKey));
        PageAnchor anchor = new PageAnchor(new UUID(random.nextLong(), random.nextLong()), anchorKey,
                random.nextBoolean() ? Direction.FORWARD : Direction.BACKWARD,
                new SortPosition(BigDecimal.valueOf(random.nextInt(100_000), 2), "IT-" + random.nextInt()), OfferFilter.NONE);

        String body = mockMvc.perform(get(PATH)
                        .param("origin", requestKey.origin())
                        .param("destination", requestKey.destination())
                        .param("date", requestKey.date().toString())
                        .param("cursor", codec.encode(anchor)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_CURSOR"))
                .andReturn().getResponse().getContentAsString();

        verify(pagedSearcher, never()).page(any(), any());
        verify(pagedSearcher, never()).firstPage(any(), any());
        assertThat(body).doesNotContain(anchor.resultSetId().toString());
    }

    private static SearchKey randomKey(Random random) {
        String origin = code(random);
        String destination;
        do {
            destination = code(random);
        } while (destination.equals(origin));
        return new SearchKey(LocalDate.of(2026, 1, 1).plusDays(random.nextInt(365)), origin, destination);
    }

    private static String code(Random random) {
        return random.ints(3, 'A', 'D').collect(StringBuilder::new, StringBuilder::appendCodePoint,
                StringBuilder::append).toString();
    }

    // --- Examples ---

    @Test
    void aPageWithoutATotalHasPageInfoWithNullCursorsAndNullTotal() throws Exception {
        when(pagedSearcher.firstPage(SEARCH, OfferFilter.NONE)).thenReturn(new SearchPage(
                List.of(offer("A-1", "100.00")), outcomes(), Optional.empty(), Optional.empty()));

        String body = mockMvc.perform(search())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.offers.length()").value(1))
                .andExpect(jsonPath("$.providers.length()").value(3))
                .andExpect(jsonPath("$.page.size").value(1))
                .andExpect(jsonPath("$.page.nextCursor").value((Object) null))
                .andExpect(jsonPath("$.page.previousCursor").value((Object) null))
                .andReturn().getResponse().getContentAsString();

        assertThat(body).contains("\"nextCursor\":null").contains("\"previousCursor\":null")
                .contains("\"total\":null");
    }

    @Test
    void aFirstPageReportsTheTotalOfMatchingOffers() throws Exception {
        when(pagedSearcher.firstPage(SEARCH, OfferFilter.NONE)).thenReturn(new SearchPage(
                List.of(offer("A-1", "100.00")), outcomes(), Optional.empty(), Optional.empty()).withTotal(1234));

        mockMvc.perform(search())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.size").value(1))
                .andExpect(jsonPath("$.page.total").value(1234));
    }

    @Test
    void nextAndPreviousCursorsRoundTripToPageCalls() throws Exception {
        PageAnchor next = anchor(Direction.FORWARD, "110.00", "N");
        PageAnchor previous = anchor(Direction.BACKWARD, "90.00", "P");
        when(pagedSearcher.firstPage(SEARCH, OfferFilter.NONE)).thenReturn(new SearchPage(
                List.of(offer("A-1", "100.00")), outcomes(), Optional.of(next), Optional.of(previous)));

        String body = mockMvc.perform(search()).andExpect(status().isOk())
                .andExpect(jsonPath("$.page.nextCursor").value(codec.encode(next)))
                .andExpect(jsonPath("$.page.previousCursor").value(codec.encode(previous)))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).contains(codec.encode(next));

        when(pagedSearcher.page(any(), any())).thenReturn(new SearchPage(
                List.of(offer("A-2", "110.00")), outcomes(), Optional.empty(), Optional.empty()));

        mockMvc.perform(search().param("cursor", codec.encode(next))).andExpect(status().isOk())
                .andExpect(jsonPath("$.offers[0].offerId").value("A-2"));
        mockMvc.perform(search().param("cursor", codec.encode(previous))).andExpect(status().isOk());

        verify(pagedSearcher).page(SEARCH, next);
        verify(pagedSearcher).page(SEARCH, previous);
    }

    @Test
    void tamperedCursorIsRejectedWithoutReadingTheStore() throws Exception {
        String cursor = codec.encode(anchor(Direction.FORWARD, "110.00", "N"));
        String tampered = (cursor.charAt(0) == 'A' ? "B" : "A") + cursor.substring(1);

        expectInvalidCursor(tampered);
    }

    @Test
    void cursorSignedWithAnotherSecretIsRejectedWithoutReadingTheStore() throws Exception {
        expectInvalidCursor(new CursorCodec("another-secret").encode(anchor(Direction.FORWARD, "1.00", "N")));
    }

    @Test
    void garbageCursorIsRejectedWithoutReadingTheStore() throws Exception {
        expectInvalidCursor("not-a-cursor");
    }

    @Test
    void expiredSetAnswers410WithGenericBody() throws Exception {
        when(pagedSearcher.page(any(), any())).thenThrow(new ResultSetExpiredException("expired-secret"));

        String body = mockMvc.perform(search().param("cursor", codec.encode(anchor(Direction.FORWARD, "1.00", "N"))))
                .andExpect(status().isGone())
                .andExpect(jsonPath("$.code").value("RESULT_SET_EXPIRED"))
                .andReturn().getResponse().getContentAsString();

        assertThat(body).doesNotContain("expired-secret").doesNotContain("ResultSetExpiredException");
    }

    @Test
    void storeFailureOnACursorAnswers503WithGenericBody() throws Exception {
        String cursor = codec.encode(anchor(Direction.FORWARD, "1.00", "N"));
        when(pagedSearcher.page(any(), any()))
                .thenThrow(new PageUnavailableException("db-secret", new IllegalStateException("db-cause")));

        String body = mockMvc.perform(search().param("cursor", cursor))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("SEARCH_UNAVAILABLE"))
                .andReturn().getResponse().getContentAsString();

        assertThat(body).doesNotContain("db-secret").doesNotContain("db-cause")
                .doesNotContain(cursor).doesNotContain("PageUnavailableException").doesNotContain("at com.ota");
    }

    // --- Wiring ---

    @Test
    void blankCursorSecretFailsTheContext() {
        new ApplicationContextRunner()
                .withUserConfiguration(PagingConfiguration.class)
                .withBean(FlightSearcher.class, () -> mock(FlightSearcher.class))
                .withPropertyValues("result-store.cursor-secret= ")
                .run(context -> assertThat(context).hasFailed()
                        .getFailure().rootCause().hasMessageContaining("result-store.cursor-secret"));
    }

    private void expectInvalidCursor(String cursor) throws Exception {
        String body = mockMvc.perform(search().param("cursor", cursor))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_CURSOR"))
                .andReturn().getResponse().getContentAsString();

        verifyNoInteractions(pagedSearcher);
        assertThat(body).doesNotContain(cursor).doesNotContain("InvalidCursorException").doesNotContain("at com.ota");
    }

    private static MockHttpServletRequestBuilder search() {
        return get(PATH).param("origin", "MAD").param("destination", "BCN").param("date", "2026-06-01");
    }

    private static PageAnchor anchor(Direction direction, String price, String id) {
        return new PageAnchor(UUID.randomUUID(), KEY, direction, new SortPosition(new BigDecimal(price), id), OfferFilter.NONE);
    }

    private static List<ProviderOutcome> outcomes() {
        return List.of(ProviderId.ALPHA, ProviderId.BETA, ProviderId.GAMMA).stream()
                .map(p -> new ProviderOutcome(p, ProviderOutcome.Status.SUCCESS, Duration.ofMillis(1)))
                .toList();
    }

    private static PricedItinerary offer(String offerId, String amount) {
        FlightSegment segment = new FlightSegment("IB", "Iberia", "IB3210", "MAD", "BCN",
                Instant.parse("2026-06-01T08:00:00Z"), Instant.parse("2026-06-01T09:15:00Z"));
        return PricedItinerary.of(
                new ProviderOffer(ProviderId.ALPHA, offerId, List.of(segment), new Money(new BigDecimal(amount), "EUR")),
                new Markup(BigDecimal.TEN),
                new Money(BigDecimal.ZERO, "EUR"));
    }
}
