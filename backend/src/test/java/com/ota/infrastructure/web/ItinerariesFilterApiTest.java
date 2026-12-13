package com.ota.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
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
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * API behaviour of the search filters through Spring MVC with a stubbed {@link PagedFlightSearcher} and the
 * real cursor codec: parameter errors, version 1 cursors, equivalent spellings of a filter and the safety of
 * the invalid cursor body.
 *
 * <b>Validates: Requirements 4.1, 4.2, 6.6, 6.7, 13.4, 13.5, 13.6</b>
 */
@WebMvcTest(value = ItinerariesController.class,
        properties = {"result-store.enabled=true", "result-store.cursor-secret=filter-api-test-secret"})
@Import(PagingConfiguration.class)
class ItinerariesFilterApiTest {

    private static final String PATH = "/api/itineraries";
    private static final String SECRET = "filter-api-test-secret";
    private static final LocalDate DATE = LocalDate.of(2026, 6, 1);
    private static final SearchKey KEY = new SearchKey(DATE, "MAD", "BCN");
    private static final FlightSearch SEARCH = new FlightSearch("MAD", "BCN", DATE);

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private CursorCodec codec;

    @MockitoBean
    private PagedFlightSearcher pagedSearcher;

    // --- Invalid parameters (4.1, 4.2, 13.4) ---

    @ParameterizedTest(name = "maxPrice=\"{0}\"")
    @ValueSource(strings = {"-1", "-0.01", "abc", "", " ", "1e3", "10.123", "1,5", "+5", "1.", ".5",
            "12345678901", "NaN", "0x10"})
    void invalidMaxPriceAnswers400WithItsCode(String value) throws Exception {
        mockMvc.perform(search().param("maxPrice", value))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.errors.length()").value(1))
                .andExpect(jsonPath("$.errors[0].parameter").value("maxPrice"))
                .andExpect(jsonPath("$.errors[0].code").value("INVALID_MAX_PRICE"));

        verifyNoInteractions(pagedSearcher);
    }

    @ParameterizedTest(name = "carrier=\"{0}\"")
    @ValueSource(strings = {"", " ", "ABCD", "A-", "I B", "É1", "I*", "a.b"})
    void invalidCarrierAnswers400WithItsCode(String value) throws Exception {
        mockMvc.perform(search().param("carrier", value))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.length()").value(1))
                .andExpect(jsonPath("$.errors[0].parameter").value("carrier"))
                .andExpect(jsonPath("$.errors[0].code").value("INVALID_CARRIER"));

        verifyNoInteractions(pagedSearcher);
    }

    @Test
    void oneInvalidCarrierAmongValidOnesAnswers400() throws Exception {
        mockMvc.perform(search().param("carrier", "IB", "TOOLONG", "VY"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].code").value("INVALID_CARRIER"));

        verifyNoInteractions(pagedSearcher);
    }

    @Test
    void moreThanTenDistinctCarriersAnswers400() throws Exception {
        String[] eleven = IntStream.range(0, 11).mapToObj(i -> "C" + i).toArray(String[]::new);

        mockMvc.perform(search().param("carrier", eleven))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].code").value("INVALID_CARRIER"));

        verifyNoInteractions(pagedSearcher);
    }

    @Test
    void invalidFiltersAndOtherParameterErrorsAreReportedTogether() throws Exception {
        mockMvc.perform(get(PATH).param("origin", "MA").param("destination", "BCN").param("date", "nope")
                        .param("maxPrice", "-5").param("carrier", "ABCD"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.length()").value(4))
                .andExpect(jsonPath("$.errors[?(@.parameter=='origin')].code").value("INVALID_AIRPORT_CODE"))
                .andExpect(jsonPath("$.errors[?(@.parameter=='date')].code").value("INVALID_DATE"))
                .andExpect(jsonPath("$.errors[?(@.parameter=='maxPrice')].code").value("INVALID_MAX_PRICE"))
                .andExpect(jsonPath("$.errors[?(@.parameter=='carrier')].code").value("INVALID_CARRIER"));

        verifyNoInteractions(pagedSearcher);
    }

    @Test
    void invalidMaxPriceAndCarrierAreReportedTogetherOnAValidSearch() throws Exception {
        mockMvc.perform(search().param("maxPrice", "x").param("carrier", "ABCD"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.length()").value(2))
                .andExpect(jsonPath("$.errors[?(@.parameter=='maxPrice')].code").value("INVALID_MAX_PRICE"))
                .andExpect(jsonPath("$.errors[?(@.parameter=='carrier')].code").value("INVALID_CARRIER"));

        verifyNoInteractions(pagedSearcher);
    }

    // --- Version 1 cursor (6.6, 13.5) ---

    @Test
    void versionOneCursorAnswers400InvalidCursorWithoutReadingTheStore() throws Exception {
        String v1Payload = "{\"v\":1,\"d\":\"F\",\"s\":\"" + UUID.randomUUID() + "\",\"k\":\"2026-06-01|MAD|BCN\","
                + "\"p\":\"110.00\",\"i\":\"IT-1\"}";

        String body = mockMvc.perform(search().param("cursor", signed(v1Payload)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_CURSOR"))
                .andReturn().getResponse().getContentAsString();

        verifyNoInteractions(pagedSearcher);
        assertThat(body).doesNotContain("IT-1");
    }

    @Test
    void versionTwoFieldsUnderAnotherVersionNumberAreRejected() throws Exception {
        PageAnchor anchor = anchor(new OfferFilter(Optional.empty(), Set.of()));
        String payload = new String(decodePayload(codec.encode(anchor)), StandardCharsets.UTF_8)
                .replace("\"v\":2", "\"v\":3");

        mockMvc.perform(search().param("cursor", signed(payload)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_CURSOR"));

        verifyNoInteractions(pagedSearcher);
    }

    // --- Equivalent spellings of the filter (13.6) ---

    @ParameterizedTest(name = "maxPrice={0}")
    @ValueSource(strings = {"200", "200.00", "200.0", "0200"})
    void sameMaxPriceInAnySpellingIsAcceptedWithACursorOfThatFilter(String maxPrice) throws Exception {
        PageAnchor anchor = anchor(new OfferFilter(Optional.of(new BigDecimal("200.00")), Set.of()));
        stubPage();

        mockMvc.perform(search().param("maxPrice", maxPrice).param("cursor", codec.encode(anchor)))
                .andExpect(status().isOk());

        verify(pagedSearcher).page(SEARCH, anchor);
    }

    @ParameterizedTest(name = "carriers={0}")
    @ValueSource(strings = {"IB,VY", "VY,IB", "ib,vy", "Vy,iB", "VY,IB,vy"})
    void carriersInAnyOrderOrCaseAreAcceptedWithACursorOfThatFilter(String carriers) throws Exception {
        PageAnchor anchor = anchor(new OfferFilter(Optional.empty(), Set.of("IB", "VY")));
        stubPage();

        mockMvc.perform(search().param("carrier", carriers.split(",")).param("cursor", codec.encode(anchor)))
                .andExpect(status().isOk());

        verify(pagedSearcher).page(SEARCH, anchor);
    }

    @Test
    void filtersAndCursorTogetherAreAcceptedWhenTheyAllMatch() throws Exception {
        OfferFilter filter = new OfferFilter(Optional.of(new BigDecimal("200")), Set.of("IB", "VY"));
        PageAnchor anchor = anchor(filter);
        stubPage();

        mockMvc.perform(search().param("maxPrice", "200.00").param("carrier", "vy", "IB")
                        .param("cursor", codec.encode(anchor)))
                .andExpect(status().isOk());

        verify(pagedSearcher).page(SEARCH, anchor);
    }

    // --- The invalid cursor body leaks nothing (13.5) ---

    @Test
    void cursorOfAnotherFilterAnswers400AndLeaksNothing() throws Exception {
        PageAnchor anchor = anchor(new OfferFilter(Optional.of(new BigDecimal("187.31")), Set.of("ZQ")));
        String cursor = codec.encode(anchor);

        String body = mockMvc.perform(search().param("maxPrice", "99").param("carrier", "XY")
                        .param("cursor", cursor))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_CURSOR"))
                .andReturn().getResponse().getContentAsString();

        verifyNoInteractions(pagedSearcher);
        assertNoLeak(body, cursor, anchor);
    }

    @Test
    void cursorWithoutFilterUsedWithAFilterAnswers400AndLeaksNothing() throws Exception {
        PageAnchor anchor = anchor(OfferFilter.NONE);
        String cursor = codec.encode(anchor);

        String body = mockMvc.perform(search().param("carrier", "ZQ").param("cursor", cursor))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_CURSOR"))
                .andReturn().getResponse().getContentAsString();

        verifyNoInteractions(pagedSearcher);
        assertNoLeak(body, cursor, anchor);
        assertThat(body).doesNotContain("ZQ");
    }

    @Test
    void versionOneCursorBodyLeaksNothing() throws Exception {
        String id = UUID.randomUUID().toString();
        String cursor = signed("{\"v\":1,\"d\":\"F\",\"s\":\"" + id + "\",\"k\":\"2026-06-01|MAD|BCN\","
                + "\"p\":\"187.31\",\"i\":\"LEAK-ID\"}");

        String body = mockMvc.perform(search().param("carrier", "ZQ").param("cursor", cursor))
                .andExpect(status().isBadRequest())
                .andReturn().getResponse().getContentAsString();

        assertThat(body).doesNotContain(cursor).doesNotContain(cursor.split("\\.")[0])
                .doesNotContain(cursor.split("\\.")[1]).doesNotContain(id).doesNotContain("LEAK-ID")
                .doesNotContain("187.31").doesNotContain("ZQ")
                .doesNotContain("Exception").doesNotContain("at com.ota").doesNotContain("\tat ");
    }

    private static void assertNoLeak(String body, String cursor, PageAnchor anchor) {
        String[] parts = cursor.split("\\.");
        assertThat(body)
                .doesNotContain(cursor).doesNotContain(parts[0]).doesNotContain(parts[1])
                .doesNotContain(anchor.resultSetId().toString())
                .doesNotContain(anchor.position().itineraryId())
                .doesNotContain("187.31").doesNotContain("187")
                .doesNotContain("99").doesNotContain("XY")
                .doesNotContain("InvalidCursorException").doesNotContain("Exception")
                .doesNotContain("belongs to another").doesNotContain("at com.ota").doesNotContain("\tat ");
    }

    // --- Helpers ---

    private void stubPage() {
        when(pagedSearcher.page(any(), any())).thenReturn(new SearchPage(
                List.of(), List.of(ProviderId.ALPHA, ProviderId.BETA, ProviderId.GAMMA).stream()
                        .map(p -> new ProviderOutcome(p, ProviderOutcome.Status.SUCCESS, Duration.ofMillis(1)))
                        .toList(),
                Optional.empty(), Optional.empty()));
    }

    private static PageAnchor anchor(OfferFilter filter) {
        return new PageAnchor(UUID.randomUUID(), KEY, Direction.FORWARD,
                new SortPosition(new BigDecimal("110.00"), "LEAKID-77"), filter);
    }

    private static MockHttpServletRequestBuilder search() {
        return get(PATH).param("origin", "MAD").param("destination", "BCN").param("date", DATE.toString());
    }

    private static byte[] decodePayload(String cursor) {
        return Base64.getUrlDecoder().decode(cursor.split("\\.")[0]);
    }

    /** A cursor with a valid signature over the given payload, so only the payload decides acceptance. */
    private static String signed(String payload) throws Exception {
        byte[] bytes = payload.getBytes(StandardCharsets.UTF_8);
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
        return encoder.encodeToString(bytes) + "." + encoder.encodeToString(mac.doFinal(bytes));
    }
}
