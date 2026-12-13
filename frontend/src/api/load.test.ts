import { afterEach, expect, it, vi } from 'vitest';
import { loadApi } from './load';
import { loadState } from '../test/load-fixtures';
afterEach(() => vi.unstubAllGlobals());
it('uses only authenticated same origin GET and validates measured values', async () => {
  const fetcher = vi
    .fn()
    .mockResolvedValue(new Response(JSON.stringify(loadState)));
  vi.stubGlobal('fetch', fetcher);
  const controller = new AbortController();
  expect(await loadApi.state(controller.signal)).toEqual(loadState);
  expect(fetcher).toHaveBeenCalledWith(
    '/api/admin/load-test',
    expect.objectContaining({
      method: 'GET',
      credentials: 'same-origin',
      cache: 'no-store',
      signal: expect.any(AbortSignal),
    }),
  );
});
it.each(['counts', 'time', 'measured', 'status'])(
  'rejects invalid %s without inventing zero',
  async (field) => {
    const value = structuredClone(loadState);
    if (field === 'counts') value.snapshot!.counts.NEW_ORDER = -1;
    if (field === 'time') value.snapshot!.observedAt = 'invalid';
    if (field === 'measured') value.snapshot!.measured = { p95Millis: -1 };
    if (field === 'status') Object.assign(value.snapshot!, { status: 'FAKE' });
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(new Response(JSON.stringify(value))),
    );
    await expect(loadApi.state()).rejects.toThrow('压测状态格式不正确');
  },
);
it('keeps an absent run distinct from zero and handles forbidden status', async () => {
  vi.stubGlobal(
    'fetch',
    vi.fn().mockResolvedValue(
      new Response(
        JSON.stringify({
          available: false,
          reason: 'NO_RUN',
          stale: false,
          snapshot: null,
        }),
      ),
    ),
  );
  expect((await loadApi.state()).snapshot).toBeNull();
  vi.stubGlobal(
    'fetch',
    vi.fn().mockResolvedValue(new Response('{}', { status: 403 })),
  );
  await expect(loadApi.state()).rejects.toMatchObject({ status: 403 });
});
