import { APP_VERSION } from '../lib/appVersion';
import { currentLanguage } from '../i18n/language';
import { refreshOnce, session } from './session';

/**
 * An API refusal. Screens read `code` only and translate it; `title` and `detail` are never kept
 * (frontend guide section 8.1, AGENTS.md section 5).
 */
export class ApiError extends Error {
  readonly status: number;
  readonly code: string;
  readonly traceId: string | undefined;
  readonly retryAfterSeconds: number | undefined;
  /** Paths of the fields named in the problem's `errors`, to mark them on the form; never their text. */
  readonly fields: string[];

  constructor(status: number, code: string, traceId?: string, retryAfterSeconds?: number, fields: string[] = []) {
    super(code);
    this.name = 'ApiError';
    this.status = status;
    this.code = code;
    this.traceId = traceId;
    this.retryAfterSeconds = retryAfterSeconds;
    this.fields = fields;
  }
}

type Listener = () => void;
const updateListeners = new Set<Listener>();
const suspendedListeners = new Set<Listener>();

const subscribe = (listeners: Set<Listener>, listener: Listener): (() => void) => {
  listeners.add(listener);
  return () => {
    listeners.delete(listener);
  };
};

const emit = (listeners: Set<Listener>): void => {
  listeners.forEach((listener) => {
    listener();
  });
};

/** 426 APP_VERSION_UNSUPPORTED from any request: the application shows its update screen. */
export const onUpdateRequired = (listener: Listener): (() => void) => subscribe(updateListeners, listener);

/** 403 ACCOUNT_SUSPENDED: the application shows the suspension screen. */
export const onSuspended = (listener: Listener): (() => void) => subscribe(suspendedListeners, listener);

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
      const errors = 'errors' in problem && Array.isArray(problem.errors) ? (problem.errors as unknown[]) : [];
      const fields = errors.flatMap((error) =>
        error !== null && typeof error === 'object' && 'field' in error && typeof error.field === 'string'
          ? [error.field]
          : [],
      );
      return new ApiError(response.status, problem.code, traceId, retryAfter, fields);
    }
  } catch {
    // Not a problem document (proxy page, empty body): handled as an unexpected error below.
  }
  return new ApiError(response.status, 'INTERNAL_ERROR', undefined, retryAfter);
};

/** Sends with the current access token: a replay after a refresh carries the new one and the same other headers. */
const send = (url: string, init: RequestInit | undefined): Promise<Response> => {
  const headers = new Headers(init?.headers);
  for (const [name, value] of Object.entries(requestHeaders())) {
    headers.set(name, value);
  }
  const accessToken = session.accessToken();
  if (accessToken !== undefined) {
    headers.set('Authorization', `Bearer ${accessToken}`);
  }
  return fetch(url, { ...init, headers, credentials: 'same-origin' });
};

/**
 * Fetch used by the generated client: same origin, contract headers, errors as `ApiError`.
 *
 * Interceptor order of the frontend guide section 8.1: after a page load, the stored refresh token first gets an
 * access token; on 401 TOKEN_EXPIRED, one shared refresh then one replay with the same Idempotency-Key; any other 401
 * ends the session; 426 and 403 ACCOUNT_SUSPENDED are announced to the application.
 */
export const apiFetch = async <T>(url: string, init?: RequestInit): Promise<T> => {
  if (session.accessToken() === undefined && session.refreshToken() !== undefined) {
    if ((await refreshOnce(requestHeaders())) === 'ended') {
      session.clear();
    }
  }
  let response = await send(url, init);
  if (response.status === 401) {
    const error = await readProblem(response.clone());
    if (error.code === 'TOKEN_EXPIRED' && (await refreshOnce(requestHeaders())) === 'refreshed') {
      response = await send(url, init);
    } else {
      session.clear();
    }
  }
  if (!response.ok) {
    const error = await readProblem(response);
    if (error.status === 401) {
      session.clear();
    } else if (error.code === 'APP_VERSION_UNSUPPORTED') {
      emit(updateListeners);
    } else if (error.code === 'ACCOUNT_SUSPENDED') {
      emit(suspendedListeners);
    }
    throw error;
  }
  const data: unknown = response.status === 204 || response.status === 304 ? undefined : await response.json();
  return { data, status: response.status, headers: response.headers } as T;
};
