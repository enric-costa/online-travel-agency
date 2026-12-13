// Filtered keyset traversal on the stored set. Odd VUs filter by max price, even VUs by max price
// and carrier, so both page query shapes are exercised. Every iteration walks up to PERF_PAGES pages.
import { check } from 'k6';
import { Trend } from 'k6/metrics';
import { CARRIER, MAX_PRICE, ROUTE, TREND_STATS, get, searchUrl } from './lib.js';

const searchMs = new Trend('search_ms', true);
const PAGES = Number(__ENV.PERF_PAGES || 20);

export const options = {
  scenarios: {
    keyset: {
      executor: 'constant-vus',
      vus: Number(__ENV.PERF_VUS || 4),
      duration: __ENV.PERF_DURATION || '30s',
    },
  },
  summaryTrendStats: TREND_STATS,
};

export function setup() {
  const res = get(searchUrl(ROUTE), { pattern: 'warm' });
  if (res.status !== 200) {
    throw new Error(`warm-up search answered ${res.status}`);
  }
}

export default function () {
  const filter = { maxPrice: MAX_PRICE, carriers: __VU % 2 === 0 ? [CARRIER] : [] };
  let cursor = null;
  for (let page = 0; page < PAGES; page++) {
    const res = get(searchUrl(ROUTE, { ...filter, cursor }), { pattern: 'keyset' });
    searchMs.add(res.timings.duration);
    const ok = check(res, { 'status is 200': (r) => r.status === 200 });
    if (!ok) return;
    cursor = res.json('page.nextCursor');
    if (!cursor) return;
  }
}
