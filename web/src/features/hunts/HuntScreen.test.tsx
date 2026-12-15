import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';
import { session } from '../../api/session';
import { changeLanguage, setUpI18n } from '../../i18n';
import { renderRoute } from '../../test/renderRoute';
import { HuntScreen } from './HuntScreen';

const HUNT_ID = '0194b1c2-3d41-7f61-9c04-d4e5f6071801';

// The contract's getHunt example, then variations per state.
const hunt = (changes: object = {}) => ({
  id: HUNT_ID,
  topic: {
    id: '0194b1c2-2c31-7e50-8b03-c3d4e5f60701',
    subjectId: '0194b1c2-1b21-7d4f-9a02-b2c3d4e5f601',
    names: { ar: 'المتغيرات والمراجع', fr: 'Variables et références', en: 'Variables and references' },
  },
  language: 'en',
  codeSwitching: false,
  difficulty: 'EASY',
  mode: 'PRACTICE',
  classId: null,
  status: 'ACTIVE',
  student: { displayName: 'Yassine', avatarKey: 'student-03' },
  turnCount: 1,
  turnLimit: 20,
  diagnosisAttemptsUsed: 1,
  diagnosisAttemptLimit: 3,
  hints: [],
  hintLimit: 3,
  hintPenalty: 10,
  pendingTurnId: null,
  pendingDiagnosisId: null,
  allowedActions: ['SEND_TURN', 'SUBMIT_DIAGNOSIS', 'ABANDON'],
  outcome: null,
  score: null,
  misconception: null,
  createdAt: '2026-12-09T13:30:00Z',
  updatedAt: '2026-12-09T13:41:12Z',
  lastActivityAt: '2026-12-09T13:41:12Z',
  expiresAt: '2026-12-09T14:41:12Z',
  resolvedAt: null,
  version: 9,
  ...changes,
});

const turn = (number: number, changes: object = {}) => ({
  id: `0194b1c2-4e51-7a72-8d05-e5f60718290${String(number)}`,
  huntId: HUNT_ID,
  number,
  status: 'COMPLETED',
  learnerMessage: 'If b = a and I append to b, what is a?',
  studentReply: { text: 'I think a stays the same, `b` is a copy.', reaction: 'CONFIDENT', language: 'en' },
  failureCode: null,
  createdAt: '2026-12-09T13:40:00Z',
  completedAt: '2026-12-09T13:40:04Z',
  ...changes,
});

const json = (status: number, body: object) => new Response(JSON.stringify(body), { status });
const header = (init: RequestInit | undefined, name: string) => new Headers(init?.headers).get(name);

/** A fetch that answers the hunt and its turns, and whatever the test adds for a method and path. */
const serve = (
  huntBody: object,
  turns: object[],
  extra: (url: string, init?: RequestInit) => Response | undefined = () => undefined,
) => {
  const fetchMock = vi.fn((url: string, init?: RequestInit) => {
    const custom = extra(url, init);
    if (custom !== undefined) {
      return Promise.resolve(custom);
    }
    if (url.includes('/turns') && (init?.method ?? 'GET') === 'GET') {
      return Promise.resolve(json(200, { items: turns, nextCursor: null }));
    }
    return Promise.resolve(json(200, huntBody));
  });
  vi.stubGlobal('fetch', fetchMock);
  return fetchMock;
};

describe('HuntScreen', () => {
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

  it('shows only the actions the server allows, with the hidden bug', async () => {
    serve(hunt(), [turn(1)]);
    renderRoute(() => <HuntScreen huntId={HUNT_ID} />);

    expect(await screen.findByText('Teach, ask, and watch what it gets wrong.')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Name the bug' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Give up' })).toBeInTheDocument();
    expect(screen.getByRole('img', { name: 'Hidden bug' })).toBeInTheDocument();
    expect(screen.getByText('19 messages left')).toBeInTheDocument();
    expect(screen.getByText('2 tries left')).toBeInTheDocument();
    expect(screen.getByText('Confident')).toBeInTheDocument();
  });

  it('offers no diagnosis in correction and pins the bug', async () => {
    serve(hunt({ status: 'CORRECTING', allowedActions: ['SEND_TURN', 'ABANDON'] }), [turn(1)]);
    renderRoute(() => <HuntScreen huntId={HUNT_ID} />);

    expect(await screen.findByText('You found it. Now fix it: explain why it is wrong.')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Name the bug' })).not.toBeInTheDocument();
    expect(screen.getByRole('img', { name: 'Bug found' })).toBeInTheDocument();
  });

  it('sends a turn with a key and the version shown, then shows the student thinking', async () => {
    const fetchMock = serve(hunt(), [turn(1)], (url, init) =>
      init?.method === 'POST' && url.endsWith('/turns')
        ? json(202, turn(2, { status: 'PENDING', learnerMessage: 'Why?', studentReply: null, completedAt: null }))
        : undefined,
    );
    renderRoute(() => <HuntScreen huntId={HUNT_ID} />);

    await userEvent.type(await screen.findByLabelText('Your message'), 'Why?{Enter}');

    expect(await screen.findByText('The student is thinking…')).toBeInTheDocument();
    const post = fetchMock.mock.calls.find(([url, init]) => init?.method === 'POST' && url.endsWith('/turns'));
    expect(header(post?.[1], 'Idempotency-Key')).toMatch(/^[0-9a-f-]{36}$/);
    expect(JSON.parse(post?.[1]?.body as string)).toEqual({ huntVersion: 9, message: 'Why?' });
    expect(screen.queryByRole('button', { name: 'Name the bug' })).not.toBeInTheDocument();
  });

  it('keeps the text and shows the real state after a version conflict', async () => {
    serve(hunt(), [turn(1)], (_url, init) =>
      init?.method === 'POST'
        ? json(409, { type: 'x', title: 'x', status: 409, code: 'HUNT_VERSION_MISMATCH', traceId: 'a'.repeat(32) })
        : undefined,
    );
    renderRoute(() => <HuntScreen huntId={HUNT_ID} />);

    const composer = await screen.findByLabelText('Your message');
    await userEvent.type(composer, 'My explanation{Enter}');

    expect(
      await screen.findByText('This hunt changed. Here is its current state; your text is kept.'),
    ).toBeInTheDocument();
    expect(composer).toHaveValue('My explanation');
  });

  it('shows a failed turn with a way to send it again', async () => {
    serve(hunt(), [turn(1, { status: 'FAILED', studentReply: null, failureCode: 'GENERATION_TIMEOUT' })]);
    renderRoute(() => <HuntScreen huntId={HUNT_ID} />);

    expect(await screen.findByText('Not delivered, the student was unavailable.')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Send again' })).toBeInTheDocument();
  });

  it('renders model output as text, never as HTML', async () => {
    serve(hunt(), [
      turn(1, {
        studentReply: { text: '<img src=x onerror=alert(1)> ```\nb = a\n```', reaction: 'NEUTRAL', language: 'en' },
      }),
    ]);
    renderRoute(() => <HuntScreen huntId={HUNT_ID} />);

    expect(await screen.findByText(/<img src=x onerror=alert\(1\)>/)).toBeInTheDocument();
    expect(document.querySelector('img')).toBeNull();
    expect(screen.getByText('b = a').tagName).toBe('CODE');
  });

  it('shows the AHA, releases the bug and leads to the debrief once solved', async () => {
    serve(
      hunt({
        status: 'SOLVED',
        outcome: 'SPOTTED_AND_FIXED',
        allowedActions: [],
        score: { scoringVersion: 1, points: 184, findPoints: 100, fixPoints: 50, hintPenalty: 0, efficiencyBonus: 34 },
        misconception: {
          id: '0194b1c2-5e00-7a10-8c05-000000000013',
          title: 'Assignment copies the list',
          wrongBelief: 'Writing b = a with a list makes b an independent copy.',
          correctConception: 'b = a makes both names refer to the same list object.',
          whyTempting: 'Reassigning numbers never affects the other name.',
          conceptTags: ['assignment'],
          language: 'en',
          source: { kind: 'CURATED', courseLabel: null },
        },
        resolvedAt: '2026-12-09T13:50:00Z',
        expiresAt: null,
      }),
      [turn(1), turn(2, { studentReply: { text: 'Oh, both names are one list!', reaction: 'AHA', language: 'en' } })],
    );
    renderRoute(() => <HuntScreen huntId={HUNT_ID} />);

    expect(await screen.findByText('Oh, I get it now!')).toBeInTheDocument();
    expect(screen.getByText('It understood.')).toBeInTheDocument();
    expect(screen.getByRole('img', { name: 'Bug fixed' })).toBeInTheDocument();
    expect(screen.getByText('Score: 184')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'See the debrief' })).toHaveAttribute('href', `/hunts/${HUNT_ID}/debrief`);
    expect(screen.queryByLabelText('Your message')).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /^Hint/ })).not.toBeInTheDocument();
  });

  it('shows a hint only when allowed, with its cost, and keeps revealed hints in view', async () => {
    const revealed = {
      id: '0194b1c2-6071-7c94-8f07-0718293a4b01',
      level: 1,
      text: 'Watch what the student expects after changing the second variable.',
      language: 'en',
      pointsCost: 10,
      createdAt: '2026-12-09T13:36:00Z',
    };
    let current = hunt({ allowedActions: ['SEND_TURN', 'SUBMIT_DIAGNOSIS', 'REQUEST_HINT', 'ABANDON'] });
    const fetchMock = serve(current, [turn(1)], (url, init) => {
      if (init?.method === 'POST' && url.endsWith('/hints')) {
        current = hunt({ hints: [revealed], version: 10, allowedActions: current.allowedActions });
        return json(201, revealed);
      }
      if ((init?.method ?? 'GET') === 'GET' && url.endsWith(HUNT_ID)) {
        return json(200, current);
      }
      return undefined;
    });
    renderRoute(() => <HuntScreen huntId={HUNT_ID} />);

    await userEvent.click(await screen.findByRole('button', { name: 'Hint, minus 10 points' }));

    expect(await screen.findByText(revealed.text)).toBeInTheDocument();
    expect(screen.getByText('Hint 1')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Hint, minus 10 points' })).toBeInTheDocument();
    const post = fetchMock.mock.calls.find(([url, init]) => init?.method === 'POST' && url.endsWith('/hints'));
    expect(JSON.parse(post?.[1]?.body as string)).toEqual({ huntVersion: 9 });
    expect(header(post?.[1], 'Idempotency-Key')).toMatch(/^[0-9a-f-]{36}$/);
  });

  it('offers no hint the server does not allow', async () => {
    serve(hunt(), [turn(1)]);
    renderRoute(() => <HuntScreen huntId={HUNT_ID} />);

    expect(await screen.findByRole('button', { name: 'Name the bug' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /^Hint/ })).not.toBeInTheDocument();
  });

  it('reports a reply with a reason, once', async () => {
    const fetchMock = serve(hunt(), [turn(1)], (url, init) =>
      init?.method === 'POST' && url.endsWith('/flags')
        ? json(201, {
            id: '0194b1c2-a4b1-70d8-8d0b-4b5c6d7e8f01',
            turnId: turn(1).id,
            reason: 'INCONSISTENT_BELIEF',
            createdAt: '2026-12-09T13:50:00Z',
          })
        : undefined,
    );
    renderRoute(() => <HuntScreen huntId={HUNT_ID} />);

    await userEvent.click(await screen.findByRole('button', { name: 'Report this reply' }));
    const send = screen.getByRole('button', { name: 'Send the report' });
    expect(send).toBeDisabled();
    await userEvent.click(screen.getByRole('radio', { name: 'It contradicted itself' }));
    await userEvent.click(send);

    expect(await screen.findByText('Reported. Thank you.')).toBeInTheDocument();
    const post = fetchMock.mock.calls.find(([url, init]) => init?.method === 'POST' && url.endsWith('/flags'));
    expect(post?.[0]).toContain(`/v1/hunts/${HUNT_ID}/turns/${turn(1).id}/flags`);
    expect(JSON.parse(post?.[1]?.body as string)).toEqual({ reason: 'INCONSISTENT_BELIEF', comment: null });
    expect(screen.queryByRole('button', { name: 'Report this reply' })).not.toBeInTheDocument();
  });

  it('treats a reply already reported as reported', async () => {
    serve(hunt(), [turn(1)], (url, init) =>
      init?.method === 'POST' && url.endsWith('/flags')
        ? json(409, { type: 'x', title: 'x', status: 409, code: 'TURN_ALREADY_FLAGGED', traceId: 'a'.repeat(32) })
        : undefined,
    );
    renderRoute(() => <HuntScreen huntId={HUNT_ID} />);

    await userEvent.click(await screen.findByRole('button', { name: 'Report this reply' }));
    await userEvent.click(screen.getByRole('radio', { name: 'Something else' }));
    await userEvent.click(screen.getByRole('button', { name: 'Send the report' }));

    expect(await screen.findByText('Reported. Thank you.')).toBeInTheDocument();
  });

  it('asks once, inline, before giving up', async () => {
    const fetchMock = serve(hunt(), [turn(1)], (url, init) =>
      init?.method === 'POST' && url.endsWith('/abandonment')
        ? json(
            200,
            hunt({
              status: 'REVEALED',
              outcome: 'ABANDONED',
              allowedActions: [],
              score: { scoringVersion: 1, points: 0, findPoints: 0, fixPoints: 0, hintPenalty: 0, efficiencyBonus: 0 },
              resolvedAt: '2026-12-09T13:50:00Z',
              expiresAt: null,
            }),
          )
        : undefined,
    );
    renderRoute(() => <HuntScreen huntId={HUNT_ID} />);

    await userEvent.click(await screen.findByRole('button', { name: 'Give up' }));
    expect(screen.getByText('Reveal the bug and end this hunt?')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Reveal' }));

    expect(await screen.findByText('You ended this hunt.')).toBeInTheDocument();
    const post = fetchMock.mock.calls.find(([url]) => url.endsWith('/abandonment'));
    expect(JSON.parse(post?.[1]?.body as string)).toEqual({ huntVersion: 9 });
  });

  it('reads right to left in Arabic with the counts in Western digits', async () => {
    await changeLanguage('ar');
    serve(hunt({ turnCount: 7 }), [turn(1)]);
    renderRoute(() => <HuntScreen huntId={HUNT_ID} />);

    expect(await screen.findByText('اشرح واسأل، ولاحظ أين يخطئ.')).toBeInTheDocument();
    expect(screen.getByText('13 رسالة متبقية')).toBeInTheDocument();
    expect(document.documentElement).toHaveAttribute('dir', 'rtl');
  });
});
