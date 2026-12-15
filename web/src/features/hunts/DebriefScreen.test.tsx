import { screen, waitFor } from '@testing-library/react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';
import { session } from '../../api/session';
import { changeLanguage, setUpI18n } from '../../i18n';
import { renderRoute } from '../../test/renderRoute';
import { DebriefScreen } from './DebriefScreen';

const HUNT_ID = '0194b1c2-3d41-7f61-9c04-d4e5f6071801';
const LOOPS = {
  id: '0194b1c2-2c32-7e50-8b03-c3d4e5f60702',
  subjectId: '0194b1c2-1b21-7d4f-9a02-b2c3d4e5f601',
  names: { ar: 'الحلقات التكرارية', fr: 'Boucles', en: 'Loops' },
};

// The contract's getHuntDebrief example.
const debrief = {
  huntId: HUNT_ID,
  outcome: 'SPOTTED_AND_FIXED',
  misconception: {
    id: '0194b1c2-7181-7da5-9a08-18293a4b5c01',
    title: 'Assignment copies the list',
    wrongBelief: 'Writing b = a creates an independent copy of the list a.',
    correctConception: 'b = a makes both names refer to the same list object.',
    whyTempting: 'With numbers and strings, reassigning one name never affects the other.',
    conceptTags: ['aliasing'],
    language: 'en',
    source: { kind: 'COURSE', courseLabel: 'INF101 Introduction to programming' },
  },
  symptomTurnNumbers: [1],
  correctionTurnNumber: 2,
  diagnoses: [
    {
      attemptNumber: 1,
      statement: 'Tu penses que append crée une nouvelle liste.',
      verdict: 'PARTIAL',
      feedbackCode: 'RIGHT_AREA_WRONG_BELIEF',
    },
    { attemptNumber: 2, statement: 'Tu crois que b = a copie la liste.', verdict: 'MATCH', feedbackCode: 'CORRECT' },
  ],
  score: { scoringVersion: 1, points: 154, findPoints: 80, fixPoints: 50, hintPenalty: 10, efficiencyBonus: 34 },
  recommendedTopicIds: [LOOPS.id],
};

const turn = (number: number, reply: string) => ({
  id: `0194b1c2-4e51-7a72-8d05-e5f60718290${String(number)}`,
  huntId: HUNT_ID,
  number,
  status: 'COMPLETED',
  learnerMessage: `Message ${String(number)}`,
  studentReply: { text: reply, reaction: 'NEUTRAL', language: 'en' },
  failureCode: null,
  createdAt: '2026-12-09T13:40:00Z',
  completedAt: '2026-12-09T13:40:04Z',
});

const report = {
  generatedAt: '2026-12-09T13:50:00Z',
  totals: { hunts: 2, mastered: 1, detectedNotCorrected: 0, blindSpots: 1 },
  misconceptions: [
    {
      misconceptionId: '0194b1c2-7182-7da5-9a08-18293a4b5c02',
      title: 'The loop runs once more',
      topic: LOOPS,
      conceptTags: ['loops'],
      result: 'BLIND_SPOT',
      timesPlayed: 1,
      lastPlayedAt: '2026-12-08T17:10:00Z',
    },
  ],
  recommendedTopicIds: [LOOPS.id],
};

const json = (status: number, body: object) => new Response(JSON.stringify(body), { status });

const serve = (debriefResponse: Response) => {
  vi.stubGlobal(
    'fetch',
    vi.fn((url: string) => {
      if (url.includes('/debrief')) {
        return Promise.resolve(debriefResponse);
      }
      if (url.includes('/turns')) {
        return Promise.resolve(
          json(200, { items: [turn(1, 'a stays [1, 2, 3].'), turn(2, 'Oh, one list!')], nextCursor: null }),
        );
      }
      return Promise.resolve(json(200, report));
    }),
  );
};

describe('DebriefScreen', () => {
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

  it('reveals the misconception, marks the symptom and the fix, and scores each part', async () => {
    serve(json(200, debrief));
    renderRoute(() => <DebriefScreen huntId={HUNT_ID} />);

    expect(await screen.findByRole('heading', { name: 'You found the bug and fixed it.' })).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: /Assignment copies the list/ })).toBeInTheDocument();
    expect(screen.getByText(debrief.misconception.correctConception)).toBeInTheDocument();
    expect(screen.getAllByText('The wrong belief showed here')).toHaveLength(1);
    expect(screen.getByText('Fixed here')).toBeInTheDocument();
    expect(screen.getByText('Right area, different belief.')).toBeInTheDocument();
    expect(screen.getByText("That's the bug.")).toBeInTheDocument();
    expect(screen.getByText('-10')).toBeInTheDocument();
    expect(screen.getByText('154')).toBeInTheDocument();
    expect(await screen.findByRole('link', { name: 'Loops' })).toHaveAttribute(
      'href',
      `/hunts/new?subjectId=${LOOPS.subjectId}&topicId=${LOOPS.id}`,
    );
  });

  it('goes back to the hunt while it is not resolved', async () => {
    serve(json(409, { type: 'x', title: 'x', status: 409, code: 'HUNT_NOT_RESOLVED', traceId: 'a'.repeat(32) }));
    const router = renderRoute(() => <DebriefScreen huntId={HUNT_ID} />);

    await waitFor(() => {
      expect(router.state.location.pathname).toBe(`/hunts/${HUNT_ID}`);
    });
    expect(screen.queryByText('Assignment copies the list')).not.toBeInTheDocument();
  });
});
