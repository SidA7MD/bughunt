import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';
import { session } from '../../api/session';
import { changeLanguage, setUpI18n } from '../../i18n';
import { renderRoute } from '../../test/renderRoute';
import { ClassesScreen } from './ClassesScreen';

const me = (displayName: string | null) => ({
  id: '0194b1c2-0a11-7c3d-8e01-a1b2c3d4e5f6',
  email: 'learner@example.com',
  displayName,
  language: 'en',
  roles: ['LEARNER'],
  status: 'ACTIVE',
  stats: { huntsPlayed: 0, mastered: 0, detectedNotCorrected: 0, blindSpots: 0 },
  createdAt: '2026-12-09T10:00:00Z',
  version: 4,
});

const membership = {
  id: '0194b1c2-b5c1-70e9-8e0c-5c6d7e8f9a01',
  classId: '0194b1c2-c6d1-70fa-8f0d-6d7e8f9a0b01',
  className: 'INF101 Group A',
  instructorDisplayName: 'Prof Sidi',
  consentToShareResults: true,
  joinedAt: '2026-12-09T09:00:00Z',
};

const json = (status: number, body: object) => new Response(JSON.stringify(body), { status });
const problem = (status: number, code: string) =>
  json(status, { type: 'x', title: 'x', status, code, traceId: 'a'.repeat(32) });

const serve = (handler: (url: string, init?: RequestInit) => Response | undefined, displayName: string | null) => {
  const fetchMock = vi.fn((url: string, init?: RequestInit) => {
    const custom = handler(url, init);
    if (custom !== undefined) {
      return Promise.resolve(custom);
    }
    if (url.includes('/v1/me/class-memberships')) {
      return Promise.resolve(json(200, { items: [membership], nextCursor: null }));
    }
    return Promise.resolve(json(200, me(displayName)));
  });
  vi.stubGlobal('fetch', fetchMock);
  return fetchMock;
};

describe('ClassesScreen', () => {
  beforeAll(async () => {
    await setUpI18n('en');
  });

  beforeEach(async () => {
    await changeLanguage('en');
    session.store({ accessToken: 'access', refreshToken: 'R'.repeat(43) });
  });

  afterEach(() => {
    vi.unstubAllGlobals();
    session.clear();
  });

  it('lists my classes and joins with a code and an explicit consent choice', async () => {
    const fetchMock = serve((_url, init) => (init?.method === 'POST' ? json(201, membership) : undefined), 'Aicha');
    renderRoute(() => <ClassesScreen />);

    expect(await screen.findByText('INF101 Group A')).toBeInTheDocument();
    expect(screen.getByText(/with Prof Sidi/)).toBeInTheDocument();
    const join = screen.getByRole('button', { name: 'Join' });
    await userEvent.type(screen.getByLabelText('Code from your instructor'), 'k7mp2q');
    expect(join).toBeDisabled();
    await userEvent.click(screen.getByRole('radio', { name: 'Keep my totals private' }));
    await userEvent.click(join);

    const post = fetchMock.mock.calls.find(([, init]) => init?.method === 'POST');
    expect(JSON.parse(post?.[1]?.body as string)).toEqual({ joinCode: 'K7MP2Q', consentToShareResults: false });
    expect(new Headers(post?.[1]?.headers).get('Idempotency-Key')).toMatch(/^[0-9a-f-]{36}$/);
  });

  it('asks for a name the instructor will see before sharing without one', async () => {
    const fetchMock = serve((_url, init) => {
      if (init?.method === 'PATCH') {
        return json(200, { ...me('Aicha B'), version: 5 });
      }
      return init?.method === 'POST' ? json(201, membership) : undefined;
    }, null);
    renderRoute(() => <ClassesScreen />);

    await userEvent.type(await screen.findByLabelText('Code from your instructor'), 'K7MP2Q');
    await userEvent.click(screen.getByRole('radio', { name: 'Share my totals with the instructor' }));
    expect(screen.getByRole('button', { name: 'Join' })).toBeDisabled();
    await userEvent.type(screen.getByLabelText('Name the instructor will see'), 'Aicha B');
    await userEvent.click(screen.getByRole('button', { name: 'Join' }));

    await vi.waitFor(() => {
      expect(fetchMock.mock.calls.some(([, init]) => init?.method === 'POST')).toBe(true);
    });
    const patch = fetchMock.mock.calls.find(([, init]) => init?.method === 'PATCH');
    expect(JSON.parse(patch?.[1]?.body as string)).toEqual({ displayName: 'Aicha B' });
    expect(new Headers(patch?.[1]?.headers).get('If-Match')).toBe('"4"');
  });

  it('shows a wrong code under the form', async () => {
    serve((_url, init) => (init?.method === 'POST' ? problem(422, 'CLASS_JOIN_CODE_INVALID') : undefined), 'Aicha');
    renderRoute(() => <ClassesScreen />);

    await userEvent.type(await screen.findByLabelText('Code from your instructor'), 'ZZZZZ2');
    await userEvent.click(screen.getByRole('radio', { name: 'Keep my totals private' }));
    await userEvent.click(screen.getByRole('button', { name: 'Join' }));

    expect(await screen.findByText('No class has this code. Check it with the instructor.')).toBeInTheDocument();
  });

  it('asks once before leaving', async () => {
    const fetchMock = serve(
      (_url, init) => (init?.method === 'DELETE' ? new Response(null, { status: 204 }) : undefined),
      'Aicha',
    );
    renderRoute(() => <ClassesScreen />);

    await userEvent.click(await screen.findByRole('button', { name: 'Leave' }));
    expect(screen.getByText('Leave this class? The instructor stops seeing your totals at once.')).toBeInTheDocument();
    await userEvent.click(screen.getAllByRole('button', { name: 'Leave' })[0] as HTMLElement);

    await vi.waitFor(() => {
      const call = fetchMock.mock.calls.find(([, init]) => init?.method === 'DELETE');
      expect(call?.[0]).toContain(`/v1/me/class-memberships/${membership.id}`);
    });
  });
});
