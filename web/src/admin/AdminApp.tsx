import { QueryClientProvider, type QueryClient } from '@tanstack/react-query';
import { RouterProvider } from '@tanstack/react-router';
import { useEffect, useState } from 'react';
import { onSuspended, onUpdateRequired } from '../api/fetcher';
import { session } from '../api/session';
import { useRealtime } from '../realtime/useRealtime';
import { SuspendedScreen, UpdateScreen } from '../ui/BlockingScreens';
import { adminRouter } from './router';

/** The administration application: same session, interceptor and signals as the learner application. */
export const AdminApp = ({ queryClient }: { queryClient: QueryClient }) => {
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
  useEffect(
    () =>
      session.subscribe(() => {
        if (!session.isSignedIn()) {
          queryClient.clear();
          setSuspended(false);
          void adminRouter.navigate({ to: '/sign-in' });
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
        <RouterProvider router={adminRouter} />
      )}
    </QueryClientProvider>
  );
};
