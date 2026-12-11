import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';
import { session } from '../../api/session';
import { setUpI18n } from '../../i18n';
import { renderRoute } from '../../test/renderRoute';
import { SettingsScreen } from './SettingsScreen';

const me = (version: number, displayName: string | null = 'Mariem') => ({
  id: '0194b1c2-0a11-7c3e-8f01-a1b2c3d4e501',
  email: 'learner@example.com',
  displayName,
  language: 'en',
  roles: ['LEARNER'],
  status: 'ACTIVE',
  stats: { huntsPlayed: 0, mastered: 0, detectedNotCorrected: 0, blindSpots: 0 },
  createdAt: '2026-12-02T09:00:00Z',
  version,
});

const json = (status: number, body: object) => new Response(JSON.stringify(body), { status });
const header = (init: RequestInit | undefined, name: string) => new Headers(init?.headers).get(name);

describe('SettingsScreen', () => {
  beforeAll(async () => {
    await setUpI18n('en');
  });

  beforeEach(() => {
    session.store({ accessToken: 'access', refreshToken: 'R'.repeat(43) });
  });

  afterEach(() => {
    vi.unstubAllGlobals();
    session.clear();
  });

  it('saves the name with the version it showed', async () => {
    const fetchMock = vi.fn((_url: string, init?: RequestInit) =>
      Promise.resolve(init?.method === 'PATCH' ? json(200, me(5, 'Sidi')) : json(200, me(4))),
    );
    vi.stubGlobal('fetch', fetchMock);
    renderRoute(SettingsScreen);

    const field = await screen.findByLabelText('Display name');
    await userEvent.clear(field);
    await userEvent.type(field, 'Sidi');
    await userEvent.click(screen.getByRole('button', { name: 'Save' }));

    await vi.waitFor(() => {
      expect(fetchMock.mock.calls.some(([, init]) => init?.method === 'PATCH')).toBe(true);
    });
    const patch = fetchMock.mock.calls.find(([, init]) => init?.method === 'PATCH');
    expect(header(patch?.[1], 'If-Match')).toBe('"4"');
    expect(header(patch?.[1], 'Content-Type')).toBe('application/merge-patch+json');
    expect(JSON.parse(patch?.[1]?.body as string)).toEqual({ displayName: 'Sidi' });
  });

  it('shows the current state when the account changed elsewhere', async () => {
    let reads = 0;
    vi.stubGlobal(
      'fetch',
      vi.fn((_url: string, init?: RequestInit) => {
        if (init?.method === 'PATCH') {
          return Promise.resolve(json(412, { code: 'VERSION_MISMATCH' }));
        }
        reads += 1;
        return Promise.resolve(json(200, reads === 1 ? me(4) : me(5, 'Changed')));
      }),
    );
    renderRoute(SettingsScreen);

    await userEvent.click(await screen.findByRole('radio', { name: 'Français' }));

    expect(await screen.findByDisplayValue('Changed')).toBeInTheDocument();
  });

  it('asks once, then deletes with one key reused for a retry', async () => {
    let deletions = 0;
    const fetchMock = vi.fn<(url: string, init?: RequestInit) => Promise<Response>>((url) => {
      if (url === '/v1/me/account-deletion') {
        deletions += 1;
        return Promise.resolve(
          deletions === 1 ? json(503, { code: 'SERVICE_UNAVAILABLE' }) : new Response(null, { status: 204 }),
        );
      }
      return Promise.resolve(json(200, me(4)));
    });
    vi.stubGlobal('fetch', fetchMock);
    renderRoute(SettingsScreen);

    await userEvent.click(await screen.findByRole('button', { name: 'Delete my account' }));
    expect(screen.getByText('Delete your account and all your data?')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Delete' }));
    await userEvent.click(await screen.findByRole('button', { name: 'Try again' }));

    expect(await screen.findByText('sign-in page')).toBeInTheDocument();
    const keys = fetchMock.mock.calls
      .filter(([url]) => url === '/v1/me/account-deletion')
      .map(([, init]) => header(init, 'Idempotency-Key'));
    expect(keys).toHaveLength(2);
    expect(keys[0]).toMatch(/^[0-9a-f-]{36}$/);
    expect(keys[1]).toBe(keys[0]);
    expect(session.isSignedIn()).toBe(false);
  });
});
