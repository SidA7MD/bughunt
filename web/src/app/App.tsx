import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { RouterProvider } from '@tanstack/react-router';
import { useEffect, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ApiError, onUpdateRequired } from '../api/fetcher';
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

export const App = ({ queryClient }: { queryClient: QueryClient }) => {
  const [updateRequired, setUpdateRequired] = useState(false);
  useEffect(
    () =>
      onUpdateRequired(() => {
        setUpdateRequired(true);
      }),
    [],
  );

  return (
    <QueryClientProvider client={queryClient}>
      {updateRequired ? <UpdateScreen /> : <RouterProvider router={router} />}
    </QueryClientProvider>
  );
};
