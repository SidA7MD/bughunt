import { useSyncExternalStore } from 'react';

const subscribe = (onChange: () => void): (() => void) => {
  window.addEventListener('online', onChange);
  window.addEventListener('offline', onChange);
  return () => {
    window.removeEventListener('online', onChange);
    window.removeEventListener('offline', onChange);
  };
};

/** Whether the browser believes it is online; every screen has an offline state. */
export const useOnline = (): boolean =>
  useSyncExternalStore(
    subscribe,
    () => window.navigator.onLine,
    () => true,
  );
