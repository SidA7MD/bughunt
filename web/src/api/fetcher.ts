import { APP_VERSION } from '../lib/appVersion';
import { currentLanguage } from '../i18n/language';

/**
 * An API refusal. Screens read `code` only and translate it; `title` and `detail` are never kept
 * (frontend guide section 8.1, AGENTS.md section 5).
 */
export class ApiError extends Error {
  readonly status: number;
  readonly code: string;
  readonly traceId: string | undefined;
  readonly retryAfterSeconds: number | undefined;

  constructor(status: number, code: string, traceId?: string, retryAfterSeconds?: number) {
    super(code);
    this.name = 'ApiError';
    this.status = status;
    this.code = code;
    this.traceId = traceId;
    this.retryAfterSeconds = retryAfterSeconds;
  }
}

type UpdateListener = () => void;
const updateListeners = new Set<UpdateListener>();

/** Called on 426 APP_VERSION_UNSUPPORTED, so the application shows its update screen. */
export const onUpdateRequired = (listener: UpdateListener): (() => void) => {
  updateListeners.add(listener);
  return () => {
    updateListeners.delete(listener);
  };
};

/** Headers every request carries (frontend guide section 8.1, step 1). */
export const requestHeaders = (): Record<string, string> => ({
  'X-App-Platform': 'WEB',
  'X-App-Version': APP_VERSION,
  'X-Request-Id': crypto.randomUUID(),
  'Accept-Language': currentLanguage(),
});

const readProblem = async (response: Response): Promise<ApiError> => {
  const retryHeader = Number(response.headers.get('Retry-After'));
  const retryAfter = Number.isInteger(retryHeader) && retryHeader >= 0 ? retryHeader : undefined;
  try {
    const problem: unknown = await response.json();
    if (problem !== null && typeof problem === 'object' && 'code' in problem && typeof problem.code === 'string') {
      const traceId = 'traceId' in problem && typeof problem.traceId === 'string' ? problem.traceId : undefined;
      return new ApiError(response.status, problem.code, traceId, retryAfter);
    }
  } catch {
    // Not a problem document (proxy page, empty body): handled as an unexpected error below.
  }
  return new ApiError(response.status, 'INTERNAL_ERROR', undefined, retryAfter);
};

/** Fetch used by the generated client: same origin, contract headers, errors as `ApiError`. */
export const apiFetch = async <T>(url: string, init?: RequestInit): Promise<T> => {
  const headers = new Headers(init?.headers);
  for (const [name, value] of Object.entries(requestHeaders())) {
    headers.set(name, value);
  }
  const response = await fetch(url, { ...init, headers, credentials: 'same-origin' });
  if (!response.ok) {
    const error = await readProblem(response);
    if (error.code === 'APP_VERSION_UNSUPPORTED') {
      updateListeners.forEach((listener) => {
        listener();
      });
    }
    throw error;
  }
  const data: unknown = response.status === 204 ? undefined : await response.json();
  return { data, status: response.status, headers: response.headers } as T;
};
