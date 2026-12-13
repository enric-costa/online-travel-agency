// Repeated first-Page searches on the stored set of the first route (hit latency).
import { check } from 'k6';
import { Trend } from 'k6/metrics';
import { ROUTE, TREND_STATS, get, searchUrl } from './lib.js';

const searchMs = new Trend('search_ms', true);

export const options = {
  scenarios: {
    first_page: {
      executor: 'constant-vus',
      vus: Number(__ENV.PERF_VUS || 4),
      duration: __ENV.PERF_DURATION || '30s',
    },
  },
  summaryTrendStats: TREND_STATS,
};

// Makes sure the set exists, so no measured request pays for a miss.
export function setup() {
  const res = get(searchUrl(ROUTE), { pattern: 'warm' });
  if (res.status !== 200) {
    throw new Error(`warm-up search answered ${res.status}`);
  }
}

export default function () {
  const res = get(searchUrl(ROUTE), { pattern: 'first_page' });
  searchMs.add(res.timings.duration);
  check(res, { 'status is 200': (r) => r.status === 200 });
}
