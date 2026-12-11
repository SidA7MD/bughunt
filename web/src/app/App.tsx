import { QueryClient, QueryClientProvider, useQuery } from '@tanstack/react-query';
import { RouterProvider } from '@tanstack/react-router';
import { useEffect, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ApiError, onSuspended, onUpdateRequired } from '../api/fetcher';
import { appConfigQuery } from '../api/queries';
import { session } from '../api/session';
import { createEventStream } from '../realtime/eventStream';
import { createInvalidator } from '../realtime/invalidation';
import { Button } from '../ui/Button';
import { router } from './router';

/** Retries only what may succeed later: network failures and 503, twice at most (docs/03-errors.md section 4). */
const retry = (failureCount: number, error: unknown): boolean => {
  if (error instanceof ApiError) {
    return error.status === 503 && failureCount < 2;
  }
  return failureCount < 2;
};

export const createQueryClient = (): QueryClient =>
  new QueryClient({ defaultOptions: { queries: { retry, refetchOnWindowFocus: false } } });

/** 426 APP_VERSION_UNSUPPORTED from any request: a blocking update screen (frontend guide section 8.1). */
const UpdateScreen = () => {
  const { t } = useTranslation();
  return (
    <main className="mx-auto w-full max-w-[720px] px-4 py-12">
      <h1 className="font-display text-[28px] font-semibold">{t('update.title')}</h1>
      <p className="mt-4 text-mute">{t('update.body')}</p>
      <Button
        variant="primary"
        className="mt-8"
        onClick={() => {
          window.location.reload();
        }}
      >
        {t('update.action')}
      </Button>
    </main>
  );
};

/** 403 ACCOUNT_SUSPENDED: the support contact, and sign-out (docs/03-errors.md section 3). */
const SuspendedScreen = ({ onSignOut }: { onSignOut: () => void }) => {
  const { t } = useTranslation();
  const config = useQuery(appConfigQuery);
  return (
    <main className="mx-auto w-full max-w-[720px] px-4 py-12">
      <h1 className="font-display text-[28px] font-semibold">{t('suspended.title')}</h1>
      <p className="mt-4 text-mute">{t('suspended.body')}</p>
      {config.isSuccess && (
        <p className="mt-4" dir="ltr">
          <a className="underline" href={`mailto:${config.data.supportEmail}`}>
            {config.data.supportEmail}
          </a>
        </p>
      )}
      <Button className="mt-8" onClick={onSignOut}>
        {t('settings.signOut')}
      </Button>
    </main>
  );
};

/** One event stream while signed in and visible; closed in the background (docs/06-realtime.md section 5). */
const useRealtime = (client: QueryClient) => {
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
