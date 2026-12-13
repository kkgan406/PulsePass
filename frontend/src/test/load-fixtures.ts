import type { LoadState } from '../api/load';
export const loadState: LoadState = {
  available: true,
  reason: null,
  stale: false,
  snapshot: {
    status: 'RUNNING',
    stage: 'WARMUP_OR_PREPARATION',
    mode: 'SMOKE',
    vus: 2,
    runId: 'de775882-14f4-45cf-9d25-a6e805a43b96',
    elapsedSeconds: 10,
    observedAt: '2026-12-13T07:00:00Z',
    counts: {
      NEW_ORDER: 7,
      REPLAY: 1,
      BUSINESS_REJECTION: 0,
      IN_PROGRESS: 0,
      SYSTEM_FAILURE: 0,
    },
    measured: null,
    failureCode: null,
  },
};
