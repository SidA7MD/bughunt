import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';
import { session } from '../../api/session';
import { changeLanguage, setUpI18n } from '../../i18n';
import { renderRoute } from '../../test/renderRoute';
import { ReviewScreen } from './ReviewScreen';

const ID = '0194b1c2-7181-7da5-9a08-18293a4b5c01';
const misconception = {
  id: ID,
  topic: {
    id: '0194b1c2-2c31-7e50-8b03-c3d4e5f60701',
    subjectId: '0194b1c2-1b21-7d4f-9a02-b2c3d4e5f601',
    names: { ar: 'المتغيرات والمراجع', fr: 'Variables et références', en: 'Variables and references' },
  },
  language: 'en',
  difficulty: 'MEDIUM',
  title: 'Assignment copies the list',
  wrongBelief: 'Writing b = a creates an independent copy of the list a.',
  correctConception: 'b = a makes both names refer to the same list object.',
  whyTempting: 'With numbers, reassigning one name never affects the other.',
  symptoms: ['Predicts that a is unchanged after b.append(...)'],
  hints: [{ level: 1, text: 'Watch what the student expects after changing the second variable.' }],
  conceptTags: ['aliasing'],
  source: { kind: 'COURSE', courseLabel: 'INF101 Introduction to programming' },
  status: 'IN_REVIEW',
  rejectionReason: null,
  reviewComment: null,
  authorId: '0194b1c2-0a12-7c3e-8f01-a1b2c3d4e502',
  createdAt: '2026-12-08T09:00:00Z',
  updatedAt: '2026-12-08T09:20:00Z',
  publishedAt: null,
  version: 3,
};

const json = (status: number, body: object) => new Response(JSON.stringify(body), { status });

type Call = { url: string; init: RequestInit | undefined };

const serve = (answer: (call: Call) => Response) => {
  const calls: Call[] = [];
  vi.stubGlobal(
    'fetch',
    vi.fn((url: string, init?: RequestInit) => {
      calls.push({ url, init });
      return Promise.resolve(answer({ url, init }));
    }),
  );
  return calls;
};

const Screen = () => <ReviewScreen misconceptionId={ID} />;

describe('admin ReviewScreen', () => {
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

  it('shows everything the review checks, as text', async () => {
    serve(() => json(200, misconception));
    renderRoute(Screen);

    expect(await screen.findByRole('heading', { level: 1, name: 'Assignment copies the list' })).toBeInTheDocument();
    expect(screen.getByText(misconception.wrongBelief)).toBeInTheDocument();
    expect(screen.getByText(misconception.correctConception)).toBeInTheDocument();
    expect(screen.getByText(misconception.whyTempting)).toBeInTheDocument();
    expect(screen.getByText(misconception.symptoms[0] ?? '')).toBeInTheDocument();
    expect(screen.getByText(misconception.hints[0]?.text ?? '')).toBeInTheDocument();
    expect(screen.getByText('INF101 Introduction to programming')).toBeInTheDocument();
  });

  it('approves after a confirmation line, with an Idempotency-Key, then returns to the queue', async () => {
    const calls = serve(({ init }) =>
      init?.method === 'POST' ? json(200, { ...misconception, status: 'PUBLISHED' }) : json(200, misconception),
    );
    const user = userEvent.setup();
    const router = renderRoute(Screen);

    await screen.findByText('“Assignment copies the list” will be published and drawn in hunts.');
    await user.click(screen.getByRole('button', { name: 'Confirm the decision' }));

    const post = calls.find((call) => call.init?.method === 'POST');
    expect(post?.url).toBe(`/v1/admin/misconceptions/${ID}/review-decisions`);
    expect(new Headers(post?.init?.headers).get('Idempotency-Key')).toMatch(/^[0-9a-f-]{36}$/);
    expect(JSON.parse(post?.init?.body as string)).toEqual({
      decision: 'APPROVE',
      rejectionReason: null,
      comment: null,
    });
    expect(router.state.location.pathname).toBe('/reviews');
  });

  it('needs a reason to reject and repeats it before sending', async () => {
    const calls = serve(({ init }) =>
      init?.method === 'POST' ? json(200, { ...misconception, status: 'REJECTED' }) : json(200, misconception),
    );
    const user = userEvent.setup();
    renderRoute(Screen);

    await user.click(await screen.findByRole('radio', { name: 'Reject' }));
    expect(screen.getByRole('button', { name: 'Confirm the decision' })).toBeDisabled();
    await user.selectOptions(screen.getByLabelText('Reason for rejection'), 'TOO_OBVIOUS');
    await user.type(screen.getByLabelText('Comment for the author (optional)'), 'Say why a student believes it.');
    expect(
      screen.getByText('“Assignment copies the list” will go back to its author as “too obvious”.'),
    ).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Confirm the decision' }));

    const post = calls.find((call) => call.init?.method === 'POST');
    expect(JSON.parse(post?.init?.body as string)).toEqual({
      decision: 'REJECT',
      rejectionReason: 'TOO_OBVIOUS',
      comment: 'Say why a student believes it.',
    });
  });

  it('shows the status instead of the form once decided', async () => {
    serve(() => json(200, { ...misconception, status: 'PUBLISHED' }));
    renderRoute(Screen);

    expect(await screen.findByText('Status: Published')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Confirm the decision' })).not.toBeInTheDocument();
  });
});
