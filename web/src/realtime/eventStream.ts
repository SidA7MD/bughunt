import { refreshOnce, session } from '../api/session';
import { requestHeaders } from '../api/fetcher';
import type { RealtimeEvent, SyncPage } from '../api/generated/bug-hunt';
import { createSseParser } from './sseParser';

type Options = {
  onSignal: (signal: RealtimeEvent) => void;
  /** `resyncRequired`: the feed was purged past our sequence; caches must be reloaded. */
  onResync: () => void;
  /** Delays before reconnecting, in seconds (docs/06-realtime.md section 5). */
  delays?: readonly number[];
  random?: () => number;
};

const DELAYS = [1, 2, 5, 10, 30] as const;
const POLL_SECONDS = 30;

/**
 * Our own SSE client over fetch: the browser's EventSource cannot send the Authorization header. Signals only;
 * the application reloads through REST. Every signal goes through one gate that drops sequences already processed,
 * so the stream, a resume and `sync` can overlap without effect.
 */
export const createEventStream = ({ onSignal, onResync, delays = DELAYS, random = Math.random }: Options) => {
  let lastSequence = 0;
  let failures = 0;
  let controller: AbortController | undefined;
  let timer: ReturnType<typeof setTimeout> | undefined;
  let running = false;

  const accept = (signal: RealtimeEvent) => {
    if (signal.sequence > lastSequence) {
      lastSequence = signal.sequence;
      onSignal(signal);
    }
  };

  const headers = (): Record<string, string> => {
    const all = requestHeaders();
    const token = session.accessToken();
    return token === undefined ? all : { ...all, Authorization: `Bearer ${token}` };
  };

  /** Catch-up until `hasMore` is false (docs/06-realtime.md section 5). */
  const sync = async (): Promise<void> => {
    let more = true;
    while (more && running) {
      const response = await fetch(`/v1/sync?since=${String(lastSequence)}&limit=200`, {
        headers: headers(),
        credentials: 'same-origin',
      });
      if (response.status === 401 && (await refreshOnce(requestHeaders())) === 'refreshed') {
        continue;
      }
      if (!response.ok) {
        return;
      }
      const page = (await response.json()) as SyncPage;
      if (page.resyncRequired) {
        onResync();
      }
      page.events.forEach(accept);
      more = page.hasMore;
    }
  };

  const schedule = (seconds: number, action: () => void) => {
    const jitter = 1 + (random() * 0.4 - 0.2);
    timer = setTimeout(action, seconds * 1000 * jitter);
  };

  const reconnectLater = () => {
    if (!running) {
      return;
    }
    failures += 1;
    if (failures > 3) {
      // After three failures, poll sync while still trying to reopen the stream now and then.
      schedule(POLL_SECONDS, () => {
        void sync().finally(() => void connect());
      });
      return;
    }
    schedule(delays[Math.min(failures - 1, delays.length - 1)] ?? POLL_SECONDS, () => void connect());
  };

  const connect = async (): Promise<void> => {
    if (!running) {
      return;
    }
    controller = new AbortController();
    const resume: Record<string, string> = lastSequence > 0 ? { 'Last-Event-ID': String(lastSequence) } : {};
    try {
      const response = await fetch('/v1/events', {
        headers: { ...headers(), ...resume, Accept: 'text/event-stream' },
        credentials: 'same-origin',
        signal: controller.signal,
      });
      if (response.status === 401) {
        // The stream closes when the access token expires: refresh, then reopen at once.
        if ((await refreshOnce(requestHeaders())) === 'refreshed') {
          void connect();
        } else {
          session.clear();
        }
        return;
      }
      if (!response.ok || response.body === null) {
        reconnectLater();
        return;
      }
      failures = 0;
      const parse = createSseParser((frame) => {
        try {
          accept(JSON.parse(frame.data) as RealtimeEvent);
        } catch {
          // Not a signal: ignored, sync keeps the client right.
        }
      });
      const reader = response.body.pipeThrough(new TextDecoderStream()).getReader();
      for (;;) {
        const { done, value } = await reader.read();
        if (done) {
          break;
        }
        parse(value);
      }
      reconnectLater();
    } catch {
      reconnectLater();
    }
  };

  return {
    /** Opens the stream after a catch-up, as on return to the foreground. */
    start(): void {
      if (running) {
        return;
      }
      running = true;
      failures = 0;
      void sync()
        .catch(() => undefined)
        .finally(() => void connect());
    },
    /** Closes the stream (background tab, sign-out); the last sequence is kept for the next start. */
    stop(): void {
      running = false;
      if (timer !== undefined) {
        clearTimeout(timer);
      }
      controller?.abort();
    },
    lastSequence: (): number => lastSequence,
  };
};
