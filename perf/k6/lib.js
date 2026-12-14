// Shared settings of the benchmark scenarios. Everything comes from the environment that
// perf/run.sh sets, with fixed defaults, so two runs on the same stack send the same requests.
import http from 'k6/http';

export const BASE = __ENV.BASE_URL || 'http://backend:8080';
export const DATE = __ENV.PERF_DATE || '2026-12-14';
export const ROUTE = {
  origin: __ENV.PERF_ORIGIN || 'LHR',
  destination: __ENV.PERF_DESTINATION || 'MAD',
};
// A second route, so the stampede starts from a cold key after the cold scenario filled the first.
export const ROUTE2 = {
  origin: __ENV.PERF_ORIGIN2 || 'MAD',
  destination: __ENV.PERF_DESTINATION2 || 'LHR',
};
export const CARRIER = __ENV.PERF_CARRIER || 'IB';
export const MAX_PRICE = __ENV.PERF_MAX_PRICE || '500';
export const HTTP_TIMEOUT = __ENV.PERF_HTTP_TIMEOUT || '1800s';

export const TREND_STATS = ['avg', 'min', 'med', 'max', 'p(90)', 'p(95)', 'p(99)'];

/** Builds a search URL. `filter` may hold maxPrice, carriers (array) and cursor. */
export function searchUrl(route, filter = {}) {
  const parts = [
    `origin=${route.origin}`,
    `destination=${route.destination}`,
    `date=${DATE}`,
  ];
  if (filter.maxPrice) parts.push(`maxPrice=${encodeURIComponent(filter.maxPrice)}`);
  (filter.carriers || []).forEach((c) => parts.push(`carrier=${encodeURIComponent(c)}`));
  if (filter.cursor) parts.push(`cursor=${encodeURIComponent(filter.cursor)}`);
  return `${BASE}/api/itineraries?${parts.join('&')}`;
}

export function get(url, tags = {}) {
  return http.get(url, { timeout: HTTP_TIMEOUT, tags });
}
