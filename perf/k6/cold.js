// One cold search on the first route: the miss time as the client sees it.
import { check } from 'k6';
import { Trend } from 'k6/metrics';
import { ROUTE, TREND_STATS, get, searchUrl } from './lib.js';

const searchMs = new Trend('search_ms', true);

export const options = {
  scenarios: {
    cold: { executor: 'shared-iterations', vus: 1, iterations: 1, maxDuration: '60m' },
  },
  summaryTrendStats: TREND_STATS,
};

export default function () {
  const res = get(searchUrl(ROUTE), { pattern: 'cold' });
  searchMs.add(res.timings.duration);
  check(res, { 'status is 200': (r) => r.status === 200 });
}
