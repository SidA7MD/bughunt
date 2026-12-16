import { QueryClientProvider, type QueryClient } from '@tanstack/react-query';
import { RouterProvider } from '@tanstack/react-router';
import { useEffect, useState } from 'react';
import { onSuspended, onUpdateRequired } from '../api/fetcher';
import { session } from '../api/session';
import { useRealtime } from '../realtime/useRealtime';
import { SuspendedScreen, UpdateScreen } from '../ui/BlockingScreens';
import { router } from './router';

export const App = ({ queryClient }: { queryClient: QueryClient }) => {
  const [updateRequired, setUpdateRequired] = useState(false);
  const [suspended, setSuspended] = useState(false);
  useRealtime(queryClient);
  useEffect(
    () =>
      onUpdateRequired(() => {
        setUpdateRequired(true);
      }),
    [],
  );
  useEffect(
    () =>
      onSuspended(() => {
        setSuspended(true);
      }),
    [],
  );
  // The session ended (sign-out, refused refresh, deleted account): nothing cached may outlive it.
  useEffect(
    () =>
      session.subscribe(() => {
        if (!session.isSignedIn()) {
          queryClient.clear();
          setSuspended(false);
          void router.navigate({ to: '/sign-in' });
        }
      }),
    [queryClient],
  );

  return (
    <QueryClientProvider client={queryClient}>
      {updateRequired ? (
        <UpdateScreen />
      ) : suspended ? (
        <SuspendedScreen
          onSignOut={() => {
            session.clear();
          }}
        />
      ) : (
        <RouterProvider router={router} />
      )}
    </QueryClientProvider>
  );
};
