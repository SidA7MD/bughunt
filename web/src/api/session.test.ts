import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { apiFetch } from './fetcher';
import { session } from './session';

const json = (status: number, body: object) =>
  new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });

const headerOf = (call: unknown[], name: string): string | null =>
  new Headers((call[1] as RequestInit).headers).get(name);

describe('session and token refresh', () => {
  beforeEach(() => {
    session.clear();
    session.store({ accessToken: 'old-access', refreshToken: 'R1'.padEnd(43, 'x') });
  });

  afterEach(() => {
    vi.unstubAllGlobals();
    session.clear();
  });

  it('refreshes once for concurrent expired calls, then replays each with the same idempotency key', async () => {
    let refreshes = 0;
    const fetchMock = vi.fn((url: string, init: RequestInit) => {
      if (url === '/v1/auth/token-refreshes') {
        refreshes += 1;
        return Promise.resolve(json(200, { accessToken: 'new-access', refreshToken: 'R2'.padEnd(43, 'x') }));
      }
      const auth = new Headers(init.headers).get('Authorization');
      return Promise.resolve(
        auth === 'Bearer new-access' ? json(200, { ok: true }) : json(401, { code: 'TOKEN_EXPIRED' }),
      );
    });
    vi.stubGlobal('fetch', fetchMock);

    await Promise.all([
      apiFetch('/v1/me', { method: 'GET' }),
      apiFetch('/v1/me/account-deletion', { method: 'POST', headers: { 'Idempotency-Key': 'key-1' } }),
    ]);

    expect(refreshes).toBe(1);
    const deletions = fetchMock.mock.calls.filter(([url]) => url === '/v1/me/account-deletion');
    expect(deletions).toHaveLength(2);
    expect(deletions.map((call) => headerOf(call, 'Idempotency-Key'))).toEqual(['key-1', 'key-1']);
    expect(headerOf(deletions[1] ?? [], 'Authorization')).toBe('Bearer new-access');
    expect(session.refreshToken()).toBe('R2'.padEnd(43, 'x'));
  });

  it('ends the session when the refresh is refused, without looping', async () => {
    const fetchMock = vi.fn((url: string) =>
      Promise.resolve(
        url === '/v1/auth/token-refreshes'
          ? json(401, { code: 'REFRESH_TOKEN_REUSED' })
          : json(401, { code: 'TOKEN_EXPIRED' }),
      ),
    );
    vi.stubGlobal('fetch', fetchMock);

    await expect(apiFetch('/v1/me')).rejects.toMatchObject({ status: 401 });

    expect(session.isSignedIn()).toBe(false);
    expect(fetchMock).toHaveBeenCalledTimes(2);
  });

  it('keeps the tokens when the refresh fails on the network', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn((url: string) =>
        url === '/v1/auth/token-refreshes'
          ? Promise.reject(new TypeError('Failed to fetch'))
          : Promise.resolve(json(401, { code: 'TOKEN_EXPIRED' })),
      ),
    );

    await expect(apiFetch('/v1/me')).rejects.toBeInstanceOf(TypeError);

    expect(session.refreshToken()).toBe('R1'.padEnd(43, 'x'));
  });

  it('ends the session on any other 401', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(json(401, { code: 'TOKEN_INVALID' })));

    await expect(apiFetch('/v1/me')).rejects.toMatchObject({ code: 'TOKEN_INVALID' });

    expect(session.isSignedIn()).toBe(false);
  });

  it('gets an access token from the stored refresh token after a page load', async () => {
    session.clear();
    window.sessionStorage.setItem('bughunt.refreshToken', 'R1'.padEnd(43, 'x'));
    const fetchMock = vi.fn((url: string) =>
      Promise.resolve(
        url === '/v1/auth/token-refreshes'
          ? json(200, { accessToken: 'fresh', refreshToken: 'R2'.padEnd(43, 'x') })
          : json(200, { ok: true }),
      ),
    );
    vi.stubGlobal('fetch', fetchMock);

    await apiFetch('/v1/me');

    expect(fetchMock.mock.calls[0]?.[0]).toBe('/v1/auth/token-refreshes');
    expect(headerOf(fetchMock.mock.calls[1] ?? [], 'Authorization')).toBe('Bearer fresh');
  });
});
