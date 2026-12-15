import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';
import { session } from '../../api/session';
import { changeLanguage, setUpI18n } from '../../i18n';
import { renderRoute } from '../../test/renderRoute';
import { MisconceptionEditor } from './MisconceptionEditor';

const ID = '0194b1c2-7181-7da5-9a08-18293a4b5c01';
const TOPIC = {
  id: '0194b1c2-2c34-7e50-8b03-c3d4e5f60704',
  subjectId: '0194b1c2-1b21-7d4f-9a02-b2c3d4e5f601',
  names: { ar: 'الاستدعاء الذاتي', fr: 'Récursivité', en: 'Recursion' },
};

const misconception = (changes: object = {}) => ({
  id: ID,
  topic: TOPIC,
  language: 'en',
  difficulty: 'EASY',
  title: 'Recursion needs a loop',
  wrongBelief: 'A recursive function must contain a loop to repeat its work.',
  correctConception: null,
  whyTempting: null,
  symptoms: [],
  hints: [],
  conceptTags: [],
  source: { kind: 'COURSE', courseLabel: 'INF102' },
  status: 'DRAFT',
  rejectionReason: null,
  reviewComment: null,
  authorId: '0194b1c2-0a11-7c3d-8e01-a1b2c3d4e5f6',
  createdAt: '2026-12-09T10:00:00Z',
  updatedAt: '2026-12-09T10:00:00Z',
  publishedAt: null,
  version: 3,
  ...changes,
});

const json = (status: number, body: object) => new Response(JSON.stringify(body), { status });

const serve = (body: object, handler: (url: string, init?: RequestInit) => Response | undefined = () => undefined) => {
  const fetchMock = vi.fn((url: string, init?: RequestInit) => {
    const custom = handler(url, init);
    if (custom !== undefined) {
      return Promise.resolve(custom);
    }
    if (url.endsWith('/v1/subjects')) {
      return Promise.resolve(
        json(200, {
          items: [
            { id: TOPIC.subjectId, names: { ar: 'البرمجة', fr: 'Programmation', en: 'Programming' }, icon: 'code' },
          ],
        }),
      );
    }
    if (url.includes('/topics')) {
      return Promise.resolve(json(200, { items: [{ ...TOPIC, availableDifficulties: [], availableLanguages: [] }] }));
    }
    return Promise.resolve(json(200, body));
  });
  vi.stubGlobal('fetch', fetchMock);
  return fetchMock;
};

describe('MisconceptionEditor', () => {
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

  it('shows what is still missing and saves with the version read', async () => {
    const fetchMock = serve(misconception(), (_url, init) =>
      init?.method === 'PATCH' ? json(200, misconception({ version: 4, whyTempting: 'Loops came first.' })) : undefined,
    );
    renderRoute(() => <MisconceptionEditor misconceptionId={ID} />);

    expect(await screen.findByDisplayValue('Recursion needs a loop')).toBeInTheDocument();
    const checklist = screen.getByRole('complementary', { name: 'Ready for review' });
    expect(within(checklist).getByText(/Why it is tempting/)).toHaveTextContent('missing');
    await userEvent.type(screen.getByLabelText('Why it is tempting'), 'Loops came first.');
    expect(within(checklist).getByText(/Why it is tempting/)).toHaveTextContent('done');
    await userEvent.click(screen.getByRole('button', { name: 'Save' }));

    await waitFor(() => {
      expect(fetchMock.mock.calls.some(([, init]) => init?.method === 'PATCH')).toBe(true);
    });
    const patch = fetchMock.mock.calls.find(([, init]) => init?.method === 'PATCH');
    expect(new Headers(patch?.[1]?.headers).get('If-Match')).toBe('"3"');
    expect(JSON.parse(patch?.[1]?.body as string)).toMatchObject({
      whyTempting: 'Loops came first.',
      correctConception: null,
      symptoms: [],
      hints: [],
    });
  });

  it('marks the missing parts when a submission is refused', async () => {
    serve(misconception(), (url, init) =>
      init?.method === 'POST' && url.endsWith('/review-submissions')
        ? json(422, {
            type: 'x',
            title: 'x',
            status: 422,
            code: 'MISCONCEPTION_INCOMPLETE',
            traceId: 'a'.repeat(32),
            errors: [
              { field: 'whyTempting', code: 'REQUIRED' },
              { field: 'hints', code: 'REQUIRED' },
            ],
          })
        : undefined,
    );
    renderRoute(() => <MisconceptionEditor misconceptionId={ID} />);

    await userEvent.click(await screen.findByRole('button', { name: 'Submit for review' }));

    expect(await screen.findByText('Complete the parts marked in the checklist first.')).toBeInTheDocument();
    expect(screen.getByLabelText('Why it is tempting')).toHaveAttribute('aria-invalid', 'true');
    expect(screen.getByLabelText('The correct idea')).toHaveAttribute('aria-invalid', 'false');
  });

  it('plays a trial and opens the hunt', async () => {
    const fetchMock = serve(misconception({ status: 'IN_REVIEW' }), (url, init) =>
      init?.method === 'POST' && url.endsWith('/trial-hunts')
        ? json(201, { id: '0194b1c2-3d41-7f61-9c04-d4e5f6071801' })
        : undefined,
    );
    const router = renderRoute(() => <MisconceptionEditor misconceptionId={ID} />);

    expect(await screen.findByText('In review')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Save' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Submit for review' })).not.toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Play it as a trial' }));

    await waitFor(() => {
      expect(router.state.location.pathname).toBe('/hunts/0194b1c2-3d41-7f61-9c04-d4e5f6071801');
    });
    const post = fetchMock.mock.calls.find(([url]) => url.endsWith('/trial-hunts'));
    expect(JSON.parse(post?.[1]?.body as string)).toEqual({
      topicId: TOPIC.id,
      language: 'en',
      difficulty: 'EASY',
      codeSwitching: false,
    });
  });
});
