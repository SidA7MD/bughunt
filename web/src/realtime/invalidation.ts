import type { QueryClient, QueryKey } from '@tanstack/react-query';
import {
  getGetClassQueryKey,
  getGetClassReportQueryKey,
  getGetHuntQueryKey,
  getGetMisconceptionQueryKey,
  getGetMeQueryKey,
  getGetMyReportQueryKey,
  getListMyClassesQueryKey,
  getListMyHuntsQueryKey,
  getListMyMisconceptionsQueryKey,
  getListReviewQueueQueryKey,
  getListTurnFlagsQueryKey,
  getListTurnsQueryKey,
  type RealtimeEvent,
} from '../api/generated/bug-hunt';

/** Prefix of every `listMyHunts` key, whatever its scope. */
const HUNT_LISTS: QueryKey = getListMyHuntsQueryKey().slice(0, 1);

/** Prefix of every `listMyClasses` and `listMyMisconceptions` key, whatever their filters. */
const CLASS_LISTS: QueryKey = getListMyClassesQueryKey().slice(0, 1);
const MISCONCEPTION_LISTS: QueryKey = getListMyMisconceptionsQueryKey().slice(0, 1);

/** Prefix of every page of the review queue and of the reported replies (administration host). */
const REVIEWS: QueryKey = getListReviewQueueQueryKey().slice(0, 1);
const FLAGS: QueryKey = getListTurnFlagsQueryKey().slice(0, 1);

/** Prefix of every `getMyReport` key, whatever its subject. */
const REPORTS: QueryKey = getGetMyReportQueryKey().slice(0, 1);

/** Prefix of the diagnosis reads of a hunt (the result card on the hunt screen). */
export const diagnosisKey = (huntId: string, diagnosisId?: string): QueryKey =>
  diagnosisId === undefined ? ['diagnosis', huntId] : ['diagnosis', huntId, diagnosisId];

/**
 * Which cached reads a signal makes stale (frontend guide section 8.4). Types whose screens do not exist yet are
 * absent; an unknown type invalidates nothing, and sync keeps going.
 */
const keysFor = (signal: RealtimeEvent): QueryKey[] => {
  switch (signal.type) {
    case 'turn.completed':
    case 'turn.failed':
      return signal.parentId === null
        ? []
        : [getListTurnsQueryKey(signal.parentId), getGetHuntQueryKey(signal.parentId), HUNT_LISTS];
    case 'diagnosis.evaluated':
      return signal.parentId === null
        ? []
        : [getGetHuntQueryKey(signal.parentId), diagnosisKey(signal.parentId, signal.resourceId), HUNT_LISTS];
    case 'hunt.resolved':
    case 'hunt.expired':
      return [getGetHuntQueryKey(signal.resourceId), getListTurnsQueryKey(signal.resourceId), HUNT_LISTS];
    case 'report.updated':
      return [REPORTS, getGetMeQueryKey()];
    case 'class.member_joined':
      return [getGetClassQueryKey(signal.resourceId), getGetClassReportQueryKey(signal.resourceId), CLASS_LISTS];
    case 'misconception.review_decided':
      return [getGetMisconceptionQueryKey(signal.resourceId), MISCONCEPTION_LISTS];
    case 'admin.review_submitted':
      return [REVIEWS];
    case 'admin.turn_flagged':
      return [FLAGS];
    default:
      return [];
  }
};

/** Signals on the same resource within a second give one reload (frontend guide section 8.4). */
export const createInvalidator = (client: QueryClient, windowMs = 1000) => {
  const pending = new Map<string, QueryKey>();
  let timer: ReturnType<typeof setTimeout> | undefined;

  const flush = () => {
    timer = undefined;
    const keys = [...pending.values()];
    pending.clear();
    keys.forEach((queryKey) => void client.invalidateQueries({ queryKey }));
  };

  return {
    signal(signal: RealtimeEvent): void {
      keysFor(signal).forEach((key) => pending.set(JSON.stringify(key), key));
      if (pending.size > 0 && timer === undefined) {
        timer = setTimeout(flush, windowMs);
      }
    },
    /** `resyncRequired`: every cached read may be stale. */
    resync(): void {
      void client.invalidateQueries();
    },
  };
};
