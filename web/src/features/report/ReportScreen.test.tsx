import { screen, within } from '@testing-library/react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';
import { session } from '../../api/session';
import { changeLanguage, setUpI18n } from '../../i18n';
import { renderRoute } from '../../test/renderRoute';
import { ReportScreen } from './ReportScreen';

const PROGRAMMING = '0194b1c2-1b21-7d4f-9a02-b2c3d4e5f601';
const STATISTICS = '0194b1c2-1b22-7d4f-9a02-b2c3d4e5f602';

const item = (id: string, title: string, result: string, timesPlayed: number) => ({
  misconceptionId: id,
  title,
  topic: {
    id: '0194b1c2-2c31-7e50-8b03-c3d4e5f60701',
    subjectId: PROGRAMMING,
    names: { ar: 'المتغيرات والمراجع', fr: 'Variables et références', en: 'Variables and references' },
  },
  conceptTags: ['aliasing'],
  result,
  timesPlayed,
  lastPlayedAt: '2026-12-09T13:48:00Z',
});

const report = {
  generatedAt: '2026-12-09T13:50:00Z',
  totals: { hunts: 4, mastered: 1, detectedNotCorrected: 1, blindSpots: 1 },
  misconceptions: [
    item('0194b1c2-7181-7da5-9a08-18293a4b5c01', 'Assignment copies the list', 'MASTERED', 1),
    item('0194b1c2-7182-7da5-9a08-18293a4b5c02', 'Correlation proves causation', 'BLIND_SPOT', 2),
    item('0194b1c2-7183-7da5-9a08-18293a4b5c03', 'The loop runs once more', 'DETECTED_NOT_CORRECTED', 1),
  ],
  recommendedTopicIds: [],
};

const subjects = {
  items: [
    { id: PROGRAMMING, names: { ar: 'البرمجة', fr: 'Programmation', en: 'Programming' }, icon: 'code' },
    { id: STATISTICS, names: { ar: 'الإحصاء', fr: 'Statistiques', en: 'Statistics' }, icon: 'chart' },
  ],
};

const json = (status: number, body: object) => new Response(JSON.stringify(body), { status });

const serve = (reportBody: object) => {
  const fetchMock = vi.fn((url: string) =>
    Promise.resolve(url.includes('/v1/subjects') ? json(200, subjects) : json(200, reportBody)),
  );
  vi.stubGlobal('fetch', fetchMock);
  return fetchMock;
};

describe('ReportScreen', () => {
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

  it('shows the three counts and lists blind spots first, with the bug', async () => {
    serve(report);
    renderRoute(() => <ReportScreen />);

    const groups = await screen.findAllByRole('heading', { level: 2 });
    expect(groups.map((heading) => heading.textContent)).toEqual(['Blind spot', 'Spotted, not fixed', 'Mastered']);
    const blind = screen.getByRole('region', { name: 'Blind spot' });
    expect(within(blind).getByText('Correlation proves causation')).toBeInTheDocument();
    expect(within(blind).getByRole('img', { name: 'Bug found' })).toBeInTheDocument();
    expect(within(blind).getByText(/played 2 times/)).toBeInTheDocument();
    const mastered = screen.getByRole('region', { name: 'Mastered' });
    expect(within(mastered).queryByRole('img')).not.toBeInTheDocument();
    expect(within(mastered).getByRole('link', { name: 'Practise this topic' })).toHaveAttribute(
      'href',
      `/hunts/new?subjectId=${PROGRAMMING}&topicId=0194b1c2-2c31-7e50-8b03-c3d4e5f60701`,
    );
  });

  it('filters by the subject in the address', async () => {
    const fetchMock = serve(report);
    renderRoute(() => <ReportScreen subjectId={STATISTICS} />);

    expect(await screen.findByRole('link', { name: 'Statistics' })).toHaveAttribute('aria-current', 'page');
    const call = fetchMock.mock.calls.find(([url]) => url.includes('/v1/me/report'));
    expect(call?.[0]).toContain(`subjectId=${STATISTICS}`);
  });

  it('invites a first hunt when nothing was played', async () => {
    serve({ ...report, totals: { hunts: 0, mastered: 0, detectedNotCorrected: 0, blindSpots: 0 }, misconceptions: [] });
    renderRoute(() => <ReportScreen />);

    expect(await screen.findByText('Play your first hunt to see your gaps.')).toBeInTheDocument();
  });

  it('writes Arabic right to left with Western digits', async () => {
    await changeLanguage('ar');
    serve(report);
    renderRoute(() => <ReportScreen />);

    expect(await screen.findByText(/لُعب مرتين/)).toBeInTheDocument();
    expect(document.documentElement).toHaveAttribute('dir', 'rtl');
    expect(document.body.textContent).not.toMatch(/[٠-٩]/);
  });
});
