// Concurrent identical cold searches on the second route: one Leader, the rest Followers (spec 015).
import { check } from 'k6';
import { Trend } from 'k6/metrics';
import { ROUTE2, TREND_STATS, get, searchUrl } from './lib.js';

const searchMs = new Trend('search_ms', true);
const CLIENTS = Number(__ENV.PERF_STAMPEDE_CLIENTS || 20);

export const options = {
  scenarios: {
    stampede: { executor: 'per-vu-iterations', vus: CLIENTS, iterations: 1, maxDuration: '60m' },
  },
  summaryTrendStats: TREND_STATS,
};

export default function () {
  const res = get(searchUrl(ROUTE2), { pattern: 'stampede' });
  searchMs.add(res.timings.duration);
  check(res, { 'status is 200': (r) => r.status === 200 });
}
