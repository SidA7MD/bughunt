import { Outlet, createRootRoute, createRoute, createRouter } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { StartScreen } from '../features/start/StartScreen';
import { LanguageSwitcher } from '../ui/LanguageSwitcher';

const Layout = () => {
  const { t } = useTranslation();
  return (
    <div className="min-h-dvh bg-paper text-ink">
      <header className="border-b border-rule">
        <div className="mx-auto flex w-full max-w-[1120px] items-center justify-between gap-4 px-4 py-3">
          <span className="font-display text-[20px] font-semibold">{t('app.name')}</span>
          <LanguageSwitcher />
        </div>
      </header>
      <Outlet />
    </div>
  );
};

const NotFound = () => {
  const { t } = useTranslation();
  return (
    <main className="mx-auto w-full max-w-[720px] px-4 py-12">
      <p className="font-semibold">{t('errors.NOT_FOUND')}</p>
    </main>
  );
};

const rootRoute = createRootRoute({ component: Layout, notFoundComponent: NotFound });
const startRoute = createRoute({ getParentRoute: () => rootRoute, path: '/', component: StartScreen });

export const router = createRouter({ routeTree: rootRoute.addChildren([startRoute]) });

declare module '@tanstack/react-router' {
  interface Register {
    router: typeof router;
  }
}
