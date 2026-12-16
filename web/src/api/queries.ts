import { queryOptions } from '@tanstack/react-query';
import { ApiError } from './fetcher';
import {
  getAdminAccount,
  getGetAdminAccountQueryKey,
  getGetReviewMisconceptionQueryKey,
  getGetSettingsQueryKey,
  getListAdminAccountsQueryKey,
  getListAuditEventsQueryKey,
  getListReviewQueueQueryKey,
  getListTurnFlagsQueryKey,
  getReviewMisconception,
  getSettings,
  listAdminAccounts,
  listAuditEvents,
  listReviewQueue,
  listTurnFlags,
  getAppConfig,
  getClass,
  getClassReport,
  getGetClassQueryKey,
  getGetClassReportQueryKey,
  getGetMisconceptionQueryKey,
  getListMyClassMembershipsQueryKey,
  getListMyClassesQueryKey,
  getListMyMisconceptionsQueryKey,
  getMisconception,
  listMyClassMemberships,
  listMyClasses,
  listMyMisconceptions,
  getGetAppConfigQueryKey,
  getGetHuntDebriefQueryKey,
  getGetHuntQueryKey,
  getGetMeQueryKey,
  getGetMyReportQueryKey,
  getHunt,
  getHuntDebrief,
  getListMyHuntsQueryKey,
  getListSubjectsQueryKey,
  getListTopicsQueryKey,
  getListTurnsQueryKey,
  getMe,
  getMyReport,
  listMyHunts,
  listSubjects,
  listTopics,
  listTurns,
  type QHuntScopeParameter,
  type QMisconceptionStatusParameter,
  type Turn,
} from './generated/bug-hunt';

const FIVE_MINUTES = 5 * 60 * 1000;

/** The body of the expected success; any other status is an error (the fetcher already threw on 4xx and 5xx). */
const successOf = <R extends { status: number; data: unknown }, S extends number>(
  response: R,
  expected: S,
): Extract<R, { status: S }>['data'] => {
  if (response.status !== expected) {
    throw new ApiError(response.status, 'INTERNAL_ERROR');
  }
  return response.data;
};

/** `['config']`, five minutes fresh; the browser revalidates with ETag (frontend guide section 8.3). */
export const appConfigQuery = queryOptions({
  queryKey: getGetAppConfigQueryKey(),
  queryFn: async ({ signal }) => successOf(await getAppConfig({ signal }), 200),
  staleTime: FIVE_MINUTES,
});

/** `['me']`: always revalidated (frontend guide section 8.3); the browser sends If-None-Match from its cache. */
export const meQuery = queryOptions({
  queryKey: getGetMeQueryKey(),
  queryFn: async ({ signal }) => successOf(await getMe({ signal }), 200),
  staleTime: 0,
});

/** `['subjects']`, five minutes fresh (frontend guide section 8.3). */
export const subjectsQuery = queryOptions({
  queryKey: getListSubjectsQueryKey(),
  queryFn: async ({ signal }) => successOf(await listSubjects({ signal }), 200),
  staleTime: FIVE_MINUTES,
});

/** `['topics', subjectId]`, five minutes fresh. */
export const topicsQuery = (subjectId: string) =>
  queryOptions({
    queryKey: getListTopicsQueryKey(subjectId),
    queryFn: async ({ signal }) => successOf(await listTopics(subjectId, { signal }), 200),
    staleTime: FIVE_MINUTES,
  });

/** `['hunt', id]`: always fresh, replaced from responses and signals, never edited optimistically. */
export const huntQuery = (huntId: string) =>
  queryOptions({
    queryKey: getGetHuntQueryKey(huntId),
    queryFn: async ({ signal }) => successOf(await getHunt(huntId, { signal }), 200),
    staleTime: 0,
  });

/** `['turns', huntId]`: the whole conversation, oldest first, read page by page (a hunt has at most ~100 turns). */
export const turnsQuery = (huntId: string) =>
  queryOptions({
    queryKey: getListTurnsQueryKey(huntId),
    queryFn: async ({ signal }): Promise<Turn[]> => {
      const turns: Turn[] = [];
      let cursor: string | undefined;
      do {
        const page = successOf(
          await listTurns(huntId, cursor === undefined ? { limit: 50 } : { limit: 50, cursor }, { signal }),
          200,
        );
        turns.push(...page.items);
        cursor = page.nextCursor ?? undefined;
      } while (cursor !== undefined);
      return turns;
    },
    staleTime: 0,
  });

/** `['hunts', scope]`: the first page of the learner's hunts, most recent activity first. */
export const huntsQuery = (scope?: QHuntScopeParameter) =>
  queryOptions({
    queryKey: getListMyHuntsQueryKey(scope === undefined ? {} : { scope }),
    queryFn: async ({ signal }) =>
      successOf(await listMyHunts(scope === undefined ? { limit: 50 } : { scope, limit: 50 }, { signal }), 200),
    staleTime: 0,
  });

/**
 * `['debrief', huntId]`: fixed once the hunt is resolved, so loaded once and kept in memory only (frontend guide
 * section 8.3). Before resolution the server answers 409 HUNT_NOT_RESOLVED.
 */
export const debriefQuery = (huntId: string) =>
  queryOptions({
    queryKey: getGetHuntDebriefQueryKey(huntId),
    queryFn: async ({ signal }) => successOf(await getHuntDebrief(huntId, { signal }), 200),
    staleTime: Infinity,
  });

/** `['report', subjectId?]`: always revalidated, invalidated by `report.updated`; the browser revalidates with ETag. */
export const reportQuery = (subjectId?: string) =>
  queryOptions({
    queryKey: getGetMyReportQueryKey(subjectId === undefined ? {} : { subjectId }),
    queryFn: async ({ signal }) =>
      successOf(await getMyReport(subjectId === undefined ? undefined : { subjectId }, { signal }), 200),
    staleTime: 0,
  });

/** `['memberships']`: the learner's classes, newest first (50 at most is far beyond what a learner joins). */
export const membershipsQuery = queryOptions({
  queryKey: getListMyClassMembershipsQueryKey(),
  queryFn: async ({ signal }) => successOf(await listMyClassMemberships({ limit: 50 }, { signal }), 200),
  staleTime: 0,
});

/** `['classes']`: the instructor's classes, newest first. */
export const myClassesQuery = queryOptions({
  queryKey: getListMyClassesQueryKey(),
  queryFn: async ({ signal }) => successOf(await listMyClasses({ limit: 50 }, { signal }), 200),
  staleTime: 0,
});

/** `['class', id]`: invalidated by `class.member_joined`. */
export const classQuery = (classId: string) =>
  queryOptions({
    queryKey: getGetClassQueryKey(classId),
    queryFn: async ({ signal }) => successOf(await getClass(classId, { signal }), 200),
    staleTime: 0,
  });

/** The class report, computed by the server on each read. */
export const classReportQuery = (classId: string) =>
  queryOptions({
    queryKey: getGetClassReportQueryKey(classId),
    queryFn: async ({ signal }) => successOf(await getClassReport(classId, { signal }), 200),
    staleTime: 0,
  });

/** `['misconceptions', status?]`: the author's misconceptions, most recently updated first. */
export const myMisconceptionsQuery = (status?: QMisconceptionStatusParameter) =>
  queryOptions({
    queryKey: getListMyMisconceptionsQueryKey(status === undefined ? {} : { status }),
    queryFn: async ({ signal }) =>
      successOf(
        await listMyMisconceptions(status === undefined ? { limit: 50 } : { status, limit: 50 }, { signal }),
        200,
      ),
    staleTime: 0,
  });

/** `['misconception', id]`: the author's view, with its version for `If-Match`. */
export const misconceptionQuery = (misconceptionId: string) =>
  queryOptions({
    queryKey: getGetMisconceptionQueryKey(misconceptionId),
    queryFn: async ({ signal }) => successOf(await getMisconception(misconceptionId, { signal }), 200),
    staleTime: 0,
  });

/** A page of an administration list: 50 rows, after the given cursor (frontend guide section 7.3, dense tables). */
const page = (cursor: string | undefined) => (cursor === undefined ? { limit: 50 } : { limit: 50, cursor });

/** `['reviews']`: IN_REVIEW, oldest submission first; invalidated by `admin.review_submitted`. */
export const reviewQueueQuery = (cursor?: string) =>
  queryOptions({
    queryKey: getListReviewQueueQueryKey(page(cursor)),
    queryFn: async ({ signal }) => successOf(await listReviewQueue(page(cursor), { signal }), 200),
    staleTime: 0,
  });

/** The misconception under review, any author and status. */
export const reviewMisconceptionQuery = (misconceptionId: string) =>
  queryOptions({
    queryKey: getGetReviewMisconceptionQueryKey(misconceptionId),
    queryFn: async ({ signal }) => successOf(await getReviewMisconception(misconceptionId, { signal }), 200),
    staleTime: 0,
  });

/** `['flags']`: reported replies, newest first; invalidated by `admin.turn_flagged`. */
export const turnFlagsQuery = (cursor?: string) =>
  queryOptions({
    queryKey: getListTurnFlagsQueryKey(page(cursor)),
    queryFn: async ({ signal }) => successOf(await listTurnFlags(page(cursor), { signal }), 200),
    staleTime: 0,
  });

/** Accounts, newest first, or the one with this exact e-mail address. */
export const adminAccountsQuery = (email?: string, cursor?: string) => {
  const params = email === undefined ? page(cursor) : { email, limit: 50 };
  return queryOptions({
    queryKey: getListAdminAccountsQueryKey(params),
    queryFn: async ({ signal }) => successOf(await listAdminAccounts(params, { signal }), 200),
    staleTime: 0,
  });
};

/** One account as an administrator sees it, with its version for `If-Match`. */
export const adminAccountQuery = (accountId: string) =>
  queryOptions({
    queryKey: getGetAdminAccountQueryKey(accountId),
    queryFn: async ({ signal }) => successOf(await getAdminAccount(accountId, { signal }), 200),
    staleTime: 0,
  });

/** S-01 to S-09 with their version for `If-Match`. */
export const settingsQuery = queryOptions({
  queryKey: getGetSettingsQueryKey(),
  queryFn: async ({ signal }) => successOf(await getSettings({ signal }), 200),
  staleTime: 0,
});

/** The audit log, newest first. */
export const auditEventsQuery = (cursor?: string) =>
  queryOptions({
    queryKey: getListAuditEventsQueryKey(page(cursor)),
    queryFn: async ({ signal }) => successOf(await listAuditEvents(page(cursor), { signal }), 200),
    staleTime: 0,
  });
