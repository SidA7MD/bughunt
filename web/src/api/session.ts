/**
 * Tokens of the signed-in account (frontend guide section 8.5). The access token lives in memory only; the refresh
 * token in sessionStorage, gone when the tab closes: an accepted risk of v1 (docs/07-security.md section 4).
 */

const REFRESH_KEY = 'bughunt.refreshToken';

export type Tokens = { accessToken: string; refreshToken: string };
type Listener = () => void;

let accessToken: string | undefined;
const listeners = new Set<Listener>();

const readRefresh = (): string | undefined => {
  try {
    return window.sessionStorage.getItem(REFRESH_KEY) ?? undefined;
  } catch {
    return undefined;
  }
};

const writeRefresh = (token: string | undefined): void => {
  try {
    if (token === undefined) {
      window.sessionStorage.removeItem(REFRESH_KEY);
    } else {
      window.sessionStorage.setItem(REFRESH_KEY, token);
    }
  } catch {
    // Storage blocked: the session simply ends with the page.
  }
};

const notify = (): void => {
  listeners.forEach((listener) => {
    listener();
  });
};

export const session = {
  accessToken: (): string | undefined => accessToken,
  refreshToken: (): string | undefined => readRefresh(),
  /** Signed in, or able to become so with the stored refresh token. */
  isSignedIn: (): boolean => accessToken !== undefined || readRefresh() !== undefined,
  store(tokens: Tokens): void {
    accessToken = tokens.accessToken;
    writeRefresh(tokens.refreshToken);
    notify();
  },
  clear(): void {
    const wasSignedIn = session.isSignedIn();
    accessToken = undefined;
    writeRefresh(undefined);
    if (wasSignedIn) {
      notify();
    }
  },
  subscribe(listener: Listener): () => void {
    listeners.add(listener);
    return () => {
      listeners.delete(listener);
    };
  },
};

export type RefreshOutcome = 'refreshed' | 'ended';

let refreshing: Promise<RefreshOutcome> | undefined;

/**
 * One refresh at a time: every request that met TOKEN_EXPIRED waits for the same one (docs/02 section 3). Calls the
 * endpoint directly, not through the client, so a refresh never triggers another refresh. A refused refresh ends the
 * session (the caller sends the person to sign-in, never loops); a network failure rejects and keeps the tokens.
 */
export const refreshOnce = (headers: Record<string, string>): Promise<RefreshOutcome> => {
  refreshing ??= (async (): Promise<RefreshOutcome> => {
    const refreshToken = readRefresh();
    if (refreshToken === undefined) {
      return 'ended';
    }
    const response = await fetch('/v1/auth/token-refreshes', {
      method: 'POST',
      headers: { ...headers, 'Content-Type': 'application/json' },
      body: JSON.stringify({ refreshToken }),
      credentials: 'same-origin',
    });
    if (!response.ok) {
      return 'ended';
    }
    session.store((await response.json()) as Tokens);
    return 'refreshed';
  })().finally(() => {
    refreshing = undefined;
  });
  return refreshing;
};
