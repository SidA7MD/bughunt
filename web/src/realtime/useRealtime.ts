import type { QueryClient } from '@tanstack/react-query';
import { useEffect } from 'react';
import { session } from '../api/session';
import { createEventStream } from './eventStream';
import { createInvalidator } from './invalidation';

/** One event stream while signed in and visible; closed in the background (docs/06-realtime.md section 5). */
export const useRealtime = (client: QueryClient) => {
  useEffect(() => {
    const invalidator = createInvalidator(client);
    const stream = createEventStream({
      onSignal: (signal) => {
        invalidator.signal(signal);
      },
      onResync: () => {
        invalidator.resync();
      },
    });
    const update = () => {
      if (session.isSignedIn() && document.visibilityState === 'visible') {
        stream.start();
      } else {
        stream.stop();
      }
    };
    update();
    const stop = session.subscribe(update);
    document.addEventListener('visibilitychange', update);
    return () => {
      stop();
      document.removeEventListener('visibilitychange', update);
      stream.stop();
    };
  }, [client]);
};
