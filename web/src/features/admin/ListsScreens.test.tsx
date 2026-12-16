import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';
import { session } from '../../api/session';
import { changeLanguage, setUpI18n } from '../../i18n';
import { renderRoute } from '../../test/renderRoute';
import { AuditScreen } from './AuditScreen';
import { FlagsScreen } from './FlagsScreen';
import { ReviewQueueScreen } from './ReviewQueueScreen';

const json = (status: number, body: object) => new Response(JSON.stringify(body), { status });

const serve = (pages: Record<string, object>) => {
  const urls: string[] = [];
  vi.stubGlobal(
    'fetch',
    vi.fn((url: string) => {
      urls.push(url);
      const key = Object.keys(pages).find((prefix) => url.startsWith(prefix)) ?? '';
      return Promise.resolve(json(200, pages[key] ?? {}));
    }),
  );
  return urls;
};

const topic = {
  id: '0194b1c2-2c31-7e50-8b03-c3d4e5f60701',
  subjectId: '0194b1c2-1b21-7d4f-9a02-b2c3d4e5f601',
  names: { ar: 'المتغيرات والمراجع', fr: 'Variables et références', en: 'Variables and references' },
};

describe('admin lists', () => {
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

  it('lists the review queue and pages forward with the signed cursor', async () => {
    const urls = serve({
      '/v1/admin/misconception-reviews': {
        items: [
          {
            id: '0194b1c2-7181-7da5-9a08-18293a4b5c01',
            topic,
            language: 'fr',
            difficulty: 'HARD',
            title: 'La récursion exige une boucle',
            status: 'IN_REVIEW',
            authorId: '0194b1c2-0a12-7c3e-8f01-a1b2c3d4e502',
            updatedAt: '2026-12-08T09:20:00Z',
          },
        ],
        nextCursor: 'abc_DEF-123',
      },
    });
    const user = userEvent.setup();
    renderRoute(ReviewQueueScreen);

    expect(await screen.findByRole('link', { name: 'La récursion exige une boucle' })).toBeInTheDocument();
    expect(screen.getByText('Variables and references')).toBeInTheDocument();
    expect(screen.getByText('Français')).toBeInTheDocument();
    expect(screen.getByText('Hard')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Next page' }));
    expect(urls.at(-1)).toBe('/v1/admin/misconception-reviews?limit=50&cursor=abc_DEF-123');
  });

  it('shows a reported reply with its turn only', async () => {
    serve({
      '/v1/admin/turn-flags': {
        items: [
          {
            flag: {
              id: '0194b1c2-d1e1-7a0b-9f10-7e8f9a0b1c01',
              turnId: '0194b1c2-a8b1-70e8-8d0b-4b5c6d7e8f01',
              reason: 'BROKE_CHARACTER',
              createdAt: '2026-12-09T10:00:00Z',
            },
            huntId: '0194b1c2-9a91-7fd7-8c0a-3a4b5c6d7e01',
            turnNumber: 2,
            learnerMessage: 'And if b = b + [4]?',
            studentReply: 'Hmm, I am not sure, can you give me an example?',
            misconceptionId: '0194b1c2-7181-7da5-9a08-18293a4b5c01',
            misconceptionTitle: 'Assignment copies the list',
            comment: 'It talked like a teacher.',
          },
        ],
        nextCursor: null,
      },
    });
    renderRoute(FlagsScreen);

    expect(await screen.findByText('It stopped acting like a student')).toBeInTheDocument();
    expect(screen.getByText('Turn 2')).toBeInTheDocument();
    expect(screen.getByText('Hidden misconception: Assignment copies the list')).toBeInTheDocument();
    expect(screen.getByText('And if b = b + [4]?')).toBeInTheDocument();
    expect(screen.getByText('It talked like a teacher.')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Next page' })).not.toBeInTheDocument();
  });

  it('shows the audit log with its changes and chain', async () => {
    serve({
      '/v1/admin/audit-events': {
        items: [
          {
            id: '0194b1c2-c6d1-72fa-8f0d-6d7e8f900a01',
            sequence: 57,
            occurredAt: '2026-12-09T14:05:00Z',
            actorId: '0194b1c2-0a13-7c3e-8f01-a1b2c3d4e503',
            action: 'SETTINGS_UPDATE',
            targetType: 'SETTINGS',
            targetId: null,
            changes: [{ field: 'turnLimit', before: '20', after: '15' }],
            reason: 'Shorter hunts for the jury demo.',
            traceId: '4bf92f3577b34da6a3ce929d0e0e4736',
            hash: '9f2c4e6a8b0d1f3e5a7c9b1d3f5e7a9c0b2d4f6e8a1c3e5b7d9f0a2c4e6b8d0f',
          },
        ],
        nextCursor: null,
      },
    });
    renderRoute(AuditScreen);

    expect(await screen.findByText('Settings change')).toBeInTheDocument();
    expect(screen.getByText('turnLimit: 20 → 15')).toBeInTheDocument();
    expect(screen.getByText('Shorter hunts for the jury demo.')).toBeInTheDocument();
    expect(screen.getByText('9f2c4e6a8b0d')).toBeInTheDocument();
  });
});
