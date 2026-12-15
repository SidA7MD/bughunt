import { screen, within } from '@testing-library/react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';
import { session } from '../../api/session';
import { changeLanguage, setUpI18n } from '../../i18n';
import { renderRoute } from '../../test/renderRoute';
import { ClassReportScreen } from './ClassReportScreen';

const CLASS_ID = '0194b1c2-c6d1-70fa-8f0d-6d7e8f9a0b01';
const group = {
  id: CLASS_ID,
  name: 'INF101 Group A',
  joinCode: 'K7MP2Q',
  memberCount: 12,
  memberLimit: 200,
  createdAt: '2026-12-09T09:00:00Z',
};

const json = (status: number, body: object) => new Response(JSON.stringify(body), { status });

const serve = (report: object) => {
  vi.stubGlobal(
    'fetch',
    vi.fn((url: string) => Promise.resolve(json(200, url.endsWith('/report') ? report : group))),
  );
};

describe('ClassReportScreen', () => {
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

  it('shows the join code, the aggregates and the learners who share', async () => {
    serve({
      classId: CLASS_ID,
      generatedAt: '2026-12-09T13:50:00Z',
      memberCount: 12,
      consentingMemberCount: 1,
      misconceptions: [
        {
          misconceptionId: '0194b1c2-7181-7da5-9a08-18293a4b5c01',
          title: 'Assignment copies the list',
          topic: {
            id: '0194b1c2-2c31-7e50-8b03-c3d4e5f60701',
            subjectId: '0194b1c2-1b21-7d4f-9a02-b2c3d4e5f601',
            names: { ar: 'المتغيرات والمراجع', fr: 'Variables et références', en: 'Variables and references' },
          },
          plays: 9,
          spottedPercent: 44,
          fixedPercent: 22,
        },
      ],
      learners: [{ displayName: 'Aicha', mastered: 2, detectedNotCorrected: 1, blindSpots: 0 }],
    });
    renderRoute(() => <ClassReportScreen classId={CLASS_ID} />);

    expect(await screen.findByText('K7MP2Q')).toBeInTheDocument();
    const byMisconception = screen.getByRole('region', { name: 'By misconception' });
    expect(within(byMisconception).getByText('Assignment copies the list')).toBeInTheDocument();
    expect(within(byMisconception).getByText('44%')).toBeInTheDocument();
    expect(within(byMisconception).getByRole('img', { name: 'Bug found' })).toBeInTheDocument();
    const learners = screen.getByRole('region', { name: 'Learners who share their totals' });
    expect(within(learners).getByRole('cell', { name: 'Aicha' })).toBeInTheDocument();
  });

  it('says when there are not enough plays and nobody shares', async () => {
    serve({
      classId: CLASS_ID,
      generatedAt: '2026-12-09T13:50:00Z',
      memberCount: 3,
      consentingMemberCount: 0,
      misconceptions: [],
      learners: [],
    });
    renderRoute(() => <ClassReportScreen classId={CLASS_ID} />);

    expect(await screen.findByText('Not enough plays yet.')).toBeInTheDocument();
    expect(screen.getByText('No learner shares their totals yet.')).toBeInTheDocument();
  });
});
