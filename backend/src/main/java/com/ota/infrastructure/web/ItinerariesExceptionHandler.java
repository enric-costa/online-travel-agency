package com.ota.infrastructure.web;

import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import com.ota.domain.CursorNotSupportedException;
import com.ota.domain.FlightSearch;
import com.ota.domain.FlightWaitTimeoutException;
import com.ota.domain.PageUnavailableException;
import com.ota.domain.ResultSetExpiredException;
import com.ota.domain.SearchInterruptedException;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Maps failures of the itineraries endpoint to RFC 9457 problem details. Bodies never carry exception
 * messages, class names or stack traces; the details go to the log instead.
 */
@RestControllerAdvice(assignableTypes = ItinerariesController.class)
class ItinerariesExceptionHandler {

    private static final System.Logger LOG = System.getLogger(ItinerariesExceptionHandler.class.getName());

    @ExceptionHandler(InvalidSearchRequestException.class)
    ProblemDetail invalidRequest(InvalidSearchRequestException e) {
        ProblemDetail problem = problem(HttpStatus.BAD_REQUEST, "Invalid search request",
                "One or more request parameters are invalid.", "INVALID_REQUEST");
        List<Map<String, String>> errors = e.errors().stream()
                .map(error -> Map.of(
                        "parameter", error.parameter(),
                        "code", error.code(),
                        "message", error.message()))
                .toList();
        problem.setProperty("errors", errors);
        return problem;
    }

    @ExceptionHandler(AllProvidersUnavailableException.class)
    ProblemDetail allProvidersUnavailable(AllProvidersUnavailableException e) {
        List<ProviderStatusDto> providers = e.outcomes().stream().map(ProviderStatusDto::from).toList();
        FlightSearch search = e.search();
        LOG.log(System.Logger.Level.WARNING, "No provider could be searched: origin={0} destination={1} date={2} providers={3}",
                sanitise(search.origin()), sanitise(search.destination()), search.date(),
                providers.stream()
                        .map(p -> sanitise(p.provider()) + "=" + sanitise(p.status()) + "(" + p.elapsedMs() + "ms)")
                        .toList());
        ProblemDetail problem = problem(HttpStatus.SERVICE_UNAVAILABLE, "All providers unavailable",
                "No provider could be searched. Please try again.", "ALL_PROVIDERS_UNAVAILABLE");
        problem.setProperty("providers", providers);
        return problem;
    }

    @ExceptionHandler(SearchInterruptedException.class)
    ProblemDetail interrupted(SearchInterruptedException e) {
        LOG.log(System.Logger.Level.WARNING, "Search interrupted before completing", e);
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "Search unavailable",
                "The search could not be completed. Please try again.", "SEARCH_UNAVAILABLE");
    }

    @ExceptionHandler(FlightWaitTimeoutException.class)
    ProblemDetail flightWaitTimeout(FlightWaitTimeoutException e) {
        LOG.log(System.Logger.Level.WARNING, "Timed out waiting for a search already running for the same key", e);
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "Search unavailable",
                "The search could not be completed. Please try again.", "SEARCH_UNAVAILABLE");
    }

    @ExceptionHandler({InvalidCursorException.class, CursorNotSupportedException.class})
    ProblemDetail invalidCursor(RuntimeException e) {
        return problem(HttpStatus.BAD_REQUEST, "Invalid cursor",
                "The cursor is not valid for this search.", "INVALID_CURSOR");
    }

    @ExceptionHandler(ResultSetExpiredException.class)
    ProblemDetail resultSetExpired(ResultSetExpiredException e) {
        return problem(HttpStatus.GONE, "Results expired",
                "The results of this search are no longer available. Please search again.", "RESULT_SET_EXPIRED");
    }

    @ExceptionHandler(PageUnavailableException.class)
    ProblemDetail pageUnavailable(PageUnavailableException e) {
        LOG.log(System.Logger.Level.WARNING, "Page could not be read for a cursor", e);
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "Search unavailable",
                "The page could not be read. Please try again.", "SEARCH_UNAVAILABLE");
    }

    @ExceptionHandler(RuntimeException.class)
    ProblemDetail unexpected(RuntimeException e, HttpServletRequest request) {
        LOG.log(System.Logger.Level.ERROR,
                "Unexpected failure handling GET /api/itineraries?" + sanitise(request.getQueryString()), e);
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "Internal error",
                "An unexpected error occurred.", "INTERNAL_ERROR");
    }

    private static ProblemDetail problem(HttpStatus status, String title, String detail, String code) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setTitle(title);
        problem.setProperty("code", code);
        return problem;
    }

    /** Replaces control characters so a crafted query string cannot forge log lines. */
    private static String sanitise(String queryString) {
        return queryString == null ? "" : queryString.replaceAll("\\p{Cntrl}", "");
    }
}
