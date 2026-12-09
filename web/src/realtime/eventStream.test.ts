import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { session } from '../api/session';
import { createEventStream } from './eventStream';

const signal = (sequence: number) => ({
  sequence,
  type: 'report.updated',
  resourceType: 'REPORT',
  resourceId: '0194b1c2-4e51-7a72-8d05-e5f607182901',
  parentId: null,
  resourceVersion: null,
  occurredAt: '2026-12-09T13:41:15Z',
});

const frame = (sequence: number) =>
  `id: ${String(sequence)}\nevent: report.updated\ndata: ${JSON.stringify(signal(sequence))}\n\n`;

/** A stream body that sends its frames, then stays open until aborted. */
const openStream = (text: string, signalAbort: AbortSignal | undefined) =>
  new Response(
    new ReadableStream<Uint8Array>({
      start(controller) {
        controller.enqueue(new TextEncoder().encode(text));
        signalAbort?.addEventListener('abort', () => {
          controller.error(new DOMException('aborted', 'AbortError'));
        });
      },
    }),
    { status: 200, headers: { 'Content-Type': 'text/event-stream' } },
  );

const page = (sequences: number[], hasMore = false, resyncRequired = false) =>
  new Response(JSON.stringify({ events: sequences.map(signal), hasMore, resyncRequired }), { status: 200 });

describe('createEventStream', () => {
  beforeEach(() => {
    session.store({ accessToken: 'access', refreshToken: 'R'.repeat(43) });
  });

  afterEach(() => {
    vi.unstubAllGlobals();
    session.clear();
  });

  it('catches up with sync, then streams, and processes each sequence once', async () => {
    const seen: number[] = [];
    const fetchMock = vi.fn((url: string, init: RequestInit) => {
      if (url.startsWith('/v1/sync?since=0')) {
        return Promise.resolve(page([1, 2], true));
      }
      if (url.startsWith('/v1/sync?since=2')) {
        return Promise.resolve(page([3]));
      }
      return Promise.resolve(openStream(frame(3) + frame(4), init.signal ?? undefined));
    });
    vi.stubGlobal('fetch', fetchMock);
    const stream = createEventStream({ onSignal: (s) => seen.push(s.sequence), onResync: vi.fn() });

    stream.start();

    await vi.waitFor(() => {
      expect(seen).toEqual([1, 2, 3, 4]);
    });
    const streamCall = fetchMock.mock.calls.find(([url]) => url === '/v1/events');
    const headers = new Headers(streamCall?.[1].headers);
    expect(headers.get('Last-Event-ID')).toBe('3');
    expect(headers.get('Authorization')).toBe('Bearer access');
    stream.stop();
  });

  it('reopens after a cut with Last-Event-ID, so nothing is lost or repeated', async () => {
    const seen: number[] = [];
    let opens = 0;
    vi.stubGlobal(
      'fetch',
      vi.fn((url: string, init: RequestInit) => {
        if (url.startsWith('/v1/sync')) {
          return Promise.resolve(page([]));
        }
        opens += 1;
        if (opens === 1) {
          // The connection drops right after two events.
          return Promise.resolve(new Response(frame(1) + frame(2), { status: 200 }));
        }
        return Promise.resolve(openStream(frame(2) + frame(3), init.signal ?? undefined));
      }),
    );
    const stream = createEventStream({ onSignal: (s) => seen.push(s.sequence), onResync: vi.fn(), delays: [0] });

    stream.start();

    await vi.waitFor(() => {
      expect(seen).toEqual([1, 2, 3]);
    });
    stream.stop();
  });

  it('asks for a resync when the feed was purged past our sequence', async () => {
    const onResync = vi.fn();
    vi.stubGlobal(
      'fetch',
      vi.fn((url: string, init: RequestInit) =>
        Promise.resolve(url.startsWith('/v1/sync') ? page([7], false, true) : openStream('', init.signal ?? undefined)),
      ),
    );
    const stream = createEventStream({ onSignal: vi.fn(), onResync });

    stream.start();

    await vi.waitFor(() => {
      expect(onResync).toHaveBeenCalledOnce();
    });
    expect(stream.lastSequence()).toBe(7);
    stream.stop();
  });
});
