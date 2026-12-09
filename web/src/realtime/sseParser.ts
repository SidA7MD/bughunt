/** One server-sent event: `id`, `event` and `data` lines up to a blank line. Comments are not frames. */
export type SseFrame = { id: string | undefined; event: string | undefined; data: string };

/**
 * Incremental parser of the `text/event-stream` format: chunks may cut a line anywhere. Field names and the blank
 * line follow the HTML standard; `retry` is ignored because reconnection follows docs/06-realtime.md section 5.
 */
export const createSseParser = (onFrame: (frame: SseFrame) => void): ((chunk: string) => void) => {
  let buffer = '';
  let id: string | undefined;
  let event: string | undefined;
  let data: string[] = [];

  const dispatch = () => {
    if (data.length > 0) {
      onFrame({ id, event, data: data.join('\n') });
    }
    id = undefined;
    event = undefined;
    data = [];
  };

  const line = (text: string) => {
    if (text === '') {
      dispatch();
      return;
    }
    if (text.startsWith(':')) {
      return;
    }
    const colon = text.indexOf(':');
    const field = colon === -1 ? text : text.slice(0, colon);
    const value = colon === -1 ? '' : text.slice(colon + 1).replace(/^ /, '');
    if (field === 'id') {
      id = value;
    } else if (field === 'event') {
      event = value;
    } else if (field === 'data') {
      data.push(value);
    }
  };

  return (chunk: string) => {
    buffer += chunk;
    let end = buffer.search(/\r\n|\r|\n/);
    while (end !== -1) {
      const breakLength = buffer.startsWith('\r\n', end) ? 2 : 1;
      line(buffer.slice(0, end));
      buffer = buffer.slice(end + breakLength);
      end = buffer.search(/\r\n|\r|\n/);
    }
  };
};
