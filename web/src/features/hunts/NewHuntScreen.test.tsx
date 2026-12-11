import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';
import { session } from '../../api/session';
import { setUpI18n } from '../../i18n';
import { renderRoute } from '../../test/renderRoute';
import { NewHuntScreen } from './NewHuntScreen';

const PROGRAMMING = '0194b1c2-1b21-7d4f-9a02-b2c3d4e5f601';
const VARIABLES = '0194b1c2-2c31-7e50-8b03-c3d4e5f60701';

const subjects = {
  items: [
    { id: PROGRAMMING, names: { ar: 'البرمجة', fr: 'Programmation', en: 'Programming' }, icon: 'code', topicCount: 2 },
  ],
};
const topics = {
  items: [
    {
      id: VARIABLES,
      subjectId: PROGRAMMING,
      names: { ar: 'المتغيرات والمراجع', fr: 'Variables et références', en: 'Variables and references' },
      availableDifficulties: ['EASY'],
      availableLanguages: ['fr', 'en'],
    },
    {
      id: '0194b1c2-2c34-7e50-8b03-c3d4e5f60704',
      subjectId: PROGRAMMING,
      names: { ar: 'الاستدعاء الذاتي', fr: 'Récursivité', en: 'Recursion' },
      availableDifficulties: [],
      availableLanguages: [],
    },
  ],
};

const json = (status: number, body: object) => new Response(JSON.stringify(body), { status });
const header = (init: RequestInit | undefined, name: string) => new Headers(init?.headers).get(name);

describe('NewHuntScreen', () => {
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

  it('offers only playable choices and starts the hunt with a key made on the tap', async () => {
    const fetchMock = vi.fn((url: string, init?: RequestInit) => {
      if (init?.method === 'POST') {
        return Promise.resolve(json(201, { id: '0194b1c2-3d41-7f61-9c04-d4e5f6071801' }));
      }
      return Promise.resolve(json(200, url.endsWith('/topics') ? topics : subjects));
    });
    vi.stubGlobal('fetch', fetchMock);
    renderRoute(NewHuntScreen);

    await userEvent.click(await screen.findByRole('radio', { name: 'Programming' }));
    await userEvent.click(await screen.findByRole('radio', { name: 'Variables and references' }));
    expect(screen.queryByRole('radio', { name: 'Recursion' })).not.toBeInTheDocument();
    expect(screen.queryByRole('radio', { name: /Hard/ })).not.toBeInTheDocument();
    expect(screen.queryByRole('radio', { name: 'العربية' })).not.toBeInTheDocument();
    await userEvent.click(screen.getByRole('radio', { name: /Easy/ }));
    await userEvent.click(screen.getByRole('radio', { name: 'Français' }));
    await userEvent.click(screen.getByRole('checkbox', { name: 'Mix languages like a real classmate' }));
    await userEvent.click(screen.getByRole('button', { name: 'Meet the student' }));

    await vi.waitFor(() => {
      expect(fetchMock.mock.calls.some(([, init]) => init?.method === 'POST')).toBe(true);
    });
    const post = fetchMock.mock.calls.find(([, init]) => init?.method === 'POST');
    expect(header(post?.[1], 'Idempotency-Key')).toMatch(/^[0-9a-f-]{36}$/);
    expect(JSON.parse(post?.[1]?.body as string)).toEqual({
      topicId: VARIABLES,
      language: 'fr',
      difficulty: 'EASY',
      codeSwitching: true,
    });
  });

  it('explains a refusal with the translated code', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn((url: string, init?: RequestInit) =>
        Promise.resolve(
          init?.method === 'POST'
            ? json(409, {
                type: 'x',
                title: 'x',
                status: 409,
                code: 'ACTIVE_HUNT_LIMIT_REACHED',
                traceId: 'a'.repeat(32),
              })
            : json(200, url.endsWith('/topics') ? topics : subjects),
        ),
      ),
    );
    renderRoute(NewHuntScreen);

    await userEvent.click(await screen.findByRole('radio', { name: 'Programming' }));
    await userEvent.click(await screen.findByRole('radio', { name: 'Variables and references' }));
    await userEvent.click(screen.getByRole('radio', { name: /Easy/ }));
    await userEvent.click(screen.getByRole('radio', { name: 'English' }));
    await userEvent.click(screen.getByRole('button', { name: 'Meet the student' }));

    expect(
      await screen.findByText('You already have the most unfinished hunts allowed. Finish or give up one first.'),
    ).toBeInTheDocument();
  });
});
