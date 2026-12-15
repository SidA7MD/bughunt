import { afterEach, describe, expect, it, vi } from 'vitest';
import { applyLanguage } from '../i18n/language';
import { ApiError, apiFetch, onUpdateRequired } from './fetcher';

const problem = (status: number, body: object): Response =>
  new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/problem+json' } });

describe('apiFetch', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('sends the platform, version, request id and language headers', async () => {
    applyLanguage('fr');
    const fetch = vi.fn().mockResolvedValue(new Response('{}', { status: 200 }));
    vi.stubGlobal('fetch', fetch);

    await apiFetch('/v1/app/config', { method: 'GET' });

    const headers = new Headers((fetch.mock.calls[0]?.[1] as RequestInit).headers);
    expect(headers.get('X-App-Platform')).toBe('WEB');
    expect(headers.get('X-App-Version')).toMatch(/^\d+\.\d+\.\d+$/);
    expect(headers.get('X-Request-Id')).toMatch(/^[0-9a-f-]{36}$/);
    expect(headers.get('Accept-Language')).toBe('fr');
  });

  it('returns the status, body and headers of a success', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response('{"a":1}', { status: 200 })));

    const result = await apiFetch<{ data: unknown; status: number }>('/v1/subjects');

    expect(result.status).toBe(200);
    expect(result.data).toEqual({ a: 1 });
  });

  it('keeps the code and trace id of a problem, never its title or detail', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(
        problem(429, {
          code: 'RATE_LIMITED',
          title: 'Too many requests',
          detail: 'server text',
          traceId: '4bf92f3577b34da6a3ce929d0e0e4736',
        }),
      ),
    );

    const error = await apiFetch('/v1/subjects').catch((e: unknown) => e);

    expect(error).toBeInstanceOf(ApiError);
    expect(error).toMatchObject({ status: 429, code: 'RATE_LIMITED', traceId: '4bf92f3577b34da6a3ce929d0e0e4736' });
    expect(JSON.stringify(error)).not.toContain('server text');
    expect((error as ApiError).message).toBe('RATE_LIMITED');
  });

  it('keeps the paths of the fields in error, never their text', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(
        problem(422, {
          code: 'MISCONCEPTION_INCOMPLETE',
          title: 'Incomplete',
          traceId: '4bf92f3577b34da6a3ce929d0e0e4736',
          errors: [
            { field: 'whyTempting', code: 'REQUIRED' },
            { field: 'hints', code: 'REQUIRED' },
          ],
        }),
      ),
    );

    const error = await apiFetch('/v1/instructor/misconceptions').catch((e: unknown) => e);

    expect((error as ApiError).fields).toEqual(['whyTempting', 'hints']);
  });

  it('treats a response that is not a problem as an internal error', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response('<html>Bad gateway</html>', { status: 502 })));

    await expect(apiFetch('/v1/subjects')).rejects.toMatchObject({ status: 502, code: 'INTERNAL_ERROR' });
  });

  it('announces 426 so the application shows its update screen', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(problem(426, { code: 'APP_VERSION_UNSUPPORTED' })));
    const listener = vi.fn();
    const stop = onUpdateRequired(listener);

    await expect(apiFetch('/v1/app/config')).rejects.toBeInstanceOf(ApiError);

    expect(listener).toHaveBeenCalledOnce();
    stop();
  });
});
