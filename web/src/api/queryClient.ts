import { QueryClient } from '@tanstack/react-query';
import { ApiError } from './fetcher';

/** Retries only what may succeed later: network failures and 503, twice at most (docs/03-errors.md section 4). */
const retry = (failureCount: number, error: unknown): boolean => {
  if (error instanceof ApiError) {
    return error.status === 503 && failureCount < 2;
  }
  return failureCount < 2;
};

export const createQueryClient = (): QueryClient =>
  new QueryClient({ defaultOptions: { queries: { retry, refetchOnWindowFocus: false } } });
