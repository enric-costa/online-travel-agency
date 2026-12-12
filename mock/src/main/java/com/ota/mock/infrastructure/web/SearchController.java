package com.ota.mock.infrastructure.web;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Optional;
import java.util.regex.Pattern;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.ota.mock.domain.FaultDecision;
import com.ota.mock.domain.FlightSearch;
import com.ota.mock.domain.ProviderId;
import com.ota.mock.domain.SearchCriteria;
import com.ota.mock.infrastructure.FaultInjector;
import com.ota.mock.infrastructure.format.FlightFormatWriter;

/**
 * Provider search endpoint. Parameters are optional at the Spring level because none is required. A malformed
 * present one is reported by this controller as a plain-text 400 naming the parameter.
 */
@RestController
public class SearchController {

    private static final Pattern AIRPORT_CODE = Pattern.compile("^[A-Za-z]{3}$");

    private final ProviderId providerId;
    private final FlightFormatWriter writer;
    private final FlightSearch flightSearch;
    private final FaultInjector faultInjector;

    public SearchController(ProviderId providerId, FlightFormatWriter writer, FlightSearch flightSearch,
            FaultInjector faultInjector) {
        this.faultInjector = faultInjector;
        this.providerId = providerId;
        this.writer = writer;
        this.flightSearch = flightSearch;
    }

    @GetMapping("/itineraries")
    public ResponseEntity<String> search(
            @RequestParam(required = false) String origin,
            @RequestParam(required = false) String destination,
            @RequestParam(required = false) String date) {
        Optional<String> originFilter = present(origin);
        if (originFilter.filter(v -> !isAirportCode(v)).isPresent()) {
            return invalid("origin");
        }
        Optional<String> destinationFilter = present(destination);
        if (destinationFilter.filter(v -> !isAirportCode(v)).isPresent()) {
            return invalid("destination");
        }
        Optional<String> dateText = present(date);
        Optional<LocalDate> dateFilter = dateText.flatMap(SearchController::parseDate);
        if (dateText.isPresent() && dateFilter.isEmpty()) {
            return invalid("date");
        }
        FaultDecision decision = faultInjector.next();
        if (decision.failure()) {
            return ResponseEntity.status(500)
                    .contentType(MediaType.TEXT_PLAIN)
                    .body("simulated provider failure");
        }
        var offers = flightSearch.search(providerId,
                new SearchCriteria(originFilter, destinationFilter, dateFilter));
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(writer.contentType()))
                .body(writer.write(offers));
    }

    /** Absent or blank (after trim) means no constraint. */
    private static Optional<String> present(String value) {
        return Optional.ofNullable(value).filter(v -> !v.isBlank());
    }

    private static boolean isAirportCode(String value) {
        return AIRPORT_CODE.matcher(value).matches();
    }

    private static Optional<LocalDate> parseDate(String value) {
        try {
            return Optional.of(LocalDate.parse(value));
        } catch (DateTimeParseException e) {
            return Optional.empty();
        }
    }

    private static ResponseEntity<String> invalid(String name) {
        return ResponseEntity.badRequest()
                .contentType(MediaType.TEXT_PLAIN)
                .body("invalid parameter: " + name);
    }
}
