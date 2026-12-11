import { queryOptions } from '@tanstack/react-query';
import { ApiError } from './fetcher';
import { getAppConfig, getGetAppConfigQueryKey, getGetMeQueryKey, getMe } from './generated/bug-hunt';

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
