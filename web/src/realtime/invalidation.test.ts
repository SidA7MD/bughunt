import { QueryClient } from '@tanstack/react-query';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { RealtimeEvent } from '../api/generated/bug-hunt';
import { createInvalidator, diagnosisKey } from './invalidation';

const HUNT = '0194b1c2-3d41-7f61-9c04-d4e5f6071801';

const signal = (type: RealtimeEvent['type'], changes: Partial<RealtimeEvent> = {}): RealtimeEvent => ({
  sequence: 1,
  type,
  resourceType: 'TURN',
  resourceId: '0194b1c2-4e51-7a72-8d05-e5f607182901',
  parentId: HUNT,
  resourceVersion: 10,
  occurredAt: '2026-12-09T13:41:15Z',
  ...changes,
});

/** frontend guide section 8.4: which cached reads each hunt signal makes stale. */
describe('invalidation', () => {
  beforeEach(() => {
    vi.useFakeTimers();
  });

  afterEach(() => {
    vi.useRealTimers();
  });

  const invalidated = (event: RealtimeEvent): unknown[] => {
    const client = new QueryClient();
    const spy = vi.spyOn(client, 'invalidateQueries');
    createInvalidator(client).signal(event);
    vi.advanceTimersByTime(1000);
    return spy.mock.calls.map(([filters]) => filters?.queryKey);
  };

  it('reloads the hunt, its turns and the lists on a turn signal', () => {
    expect(invalidated(signal('turn.completed'))).toEqual([
      [`/v1/hunts/${HUNT}/turns`],
      [`/v1/hunts/${HUNT}`],
      ['/v1/hunts'],
    ]);
    expect(invalidated(signal('turn.failed'))).toHaveLength(3);
  });

  it('reloads the hunt and the diagnosis card on a verdict', () => {
    const id = '0194b1c2-5f61-7b83-9e06-f60718293a01';
    expect(invalidated(signal('diagnosis.evaluated', { resourceType: 'DIAGNOSIS', resourceId: id }))).toEqual([
      [`/v1/hunts/${HUNT}`],
      diagnosisKey(HUNT, id),
      ['/v1/hunts'],
    ]);
  });

  it('reloads every page of the review queue or of the reported replies on an administrator signal', () => {
    const admin = { parentId: null, resourceVersion: null };
    expect(invalidated(signal('admin.review_submitted', { ...admin, resourceType: 'MISCONCEPTION' }))).toEqual([
      ['/v1/admin/misconception-reviews'],
    ]);
    expect(invalidated(signal('admin.turn_flagged', { ...admin, resourceType: 'TURN_FLAG' }))).toEqual([
      ['/v1/admin/turn-flags'],
    ]);
  });

  it('reloads every report and the counters of getMe when the report changes', () => {
    expect(
      invalidated(signal('report.updated', { resourceType: 'REPORT', parentId: null, resourceVersion: null })),
    ).toEqual([['/v1/me/report'], ['/v1/me']]);
  });

  it('reloads a resolved hunt and groups signals within a second', () => {
    const client = new QueryClient();
    const spy = vi.spyOn(client, 'invalidateQueries');
    const invalidator = createInvalidator(client);
    invalidator.signal(signal('turn.completed'));
    invalidator.signal(signal('hunt.resolved', { resourceType: 'HUNT', resourceId: HUNT, parentId: null }));
    vi.advanceTimersByTime(1000);

    const keys = spy.mock.calls.map(([filters]) => JSON.stringify(filters?.queryKey));
    expect(new Set(keys).size).toBe(keys.length);
    expect(keys).toContain(JSON.stringify([`/v1/hunts/${HUNT}`]));
  });
});
