import { describe, expect, it } from 'vitest';
import { createSseParser, type SseFrame } from './sseParser';

const parseAll = (...chunks: string[]): SseFrame[] => {
  const frames: SseFrame[] = [];
  const push = createSseParser((frame) => frames.push(frame));
  chunks.forEach(push);
  return frames;
};

describe('createSseParser', () => {
  it('reads id, event and data up to a blank line', () => {
    expect(parseAll('id: 1842\nevent: turn.completed\ndata: {"sequence":1842}\n\n')).toEqual([
      { id: '1842', event: 'turn.completed', data: '{"sequence":1842}' },
    ]);
  });

  it('joins frames cut anywhere across chunks', () => {
    expect(parseAll('id: 1\nev', 'ent: a\ndata: {"x"', ':1}\n', '\nid: 2\ndata: {}\n\n')).toEqual([
      { id: '1', event: 'a', data: '{"x":1}' },
      { id: '2', event: undefined, data: '{}' },
    ]);
  });

  it('ignores comments such as the open and keep-alive lines', () => {
    expect(parseAll(': open\n\n: keepalive\n\ndata: {}\n\n')).toEqual([
      { id: undefined, event: undefined, data: '{}' },
    ]);
  });

  it('accepts CRLF line breaks and several data lines', () => {
    expect(parseAll('data: a\r\ndata: b\r\n\r\n')).toEqual([{ id: undefined, event: undefined, data: 'a\nb' }]);
  });

  it('waits for the blank line before dispatching', () => {
    expect(parseAll('id: 3\ndata: {}\n')).toEqual([]);
  });
});
