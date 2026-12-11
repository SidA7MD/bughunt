import {
  Link,
  Outlet,
  createRootRoute,
  createRoute,
  createRouter,
  redirect,
  useRouterState,
} from '@tanstack/react-router';
import { useSyncExternalStore } from 'react';
import { useTranslation } from 'react-i18next';
import { session } from '../api/session';
import { SignInScreen } from '../features/auth/SignInScreen';
import { HuntListScreen } from '../features/hunts/HuntListScreen';
import { HuntScreen } from '../features/hunts/HuntScreen';
import { NewHuntScreen } from '../features/hunts/NewHuntScreen';
import { SettingsScreen } from '../features/settings/SettingsScreen';
import { StartScreen } from '../features/start/StartScreen';
import { LanguageSwitcher } from '../ui/LanguageSwitcher';

const useSignedIn = (): boolean =>
  useSyncExternalStore(
    (listener) => session.subscribe(listener),
    () => session.isSignedIn(),
    () => false,
  );

/** The hunt screen is one task, full height: no navigation, a single back arrow (frontend guide section 4.4). */
const HUNT_SCREEN = /^\/hunts\/(?!new$)[^/]+$/;

const NAV_LINK = 'flex min-h-11 items-center rounded-[8px] px-3 font-medium';

const Layout = () => {
  const { t } = useTranslation();
  const signedIn = useSignedIn();
  const path = useRouterState({ select: (state) => state.location.pathname });
  if (signedIn && HUNT_SCREEN.test(path)) {
    return (
      <div className="min-h-dvh bg-paper text-ink">
        <Outlet />
      </div>
    );
  }
  return (
    <div className="min-h-dvh bg-paper text-ink">
      <header className="border-b border-rule">
        <div className="mx-auto flex w-full max-w-[1120px] items-center justify-between gap-4 px-4 py-3">
          <Link to="/" className="font-display text-[20px] font-semibold">
            {t('app.name')}
          </Link>
          <nav aria-label={t('nav.label')} className="flex items-center gap-2">
            {signedIn ? (
              <>
                <Link
                  to="/"
                  className={NAV_LINK}
                  activeOptions={{ exact: true }}
                  activeProps={{ className: 'bg-wash font-semibold' }}
                >
                  {t('nav.play')}
                </Link>
                <Link
                  to="/hunts"
                  className={NAV_LINK}
                  activeOptions={{ exact: true }}
                  activeProps={{ className: 'bg-wash font-semibold' }}
                >
                  {t('nav.hunts')}
                </Link>
                <Link to="/settings" className={NAV_LINK} activeProps={{ className: 'bg-wash font-semibold' }}>
                  {t('nav.settings')}
                </Link>
              </>
            ) : (
              <LanguageSwitcher />
            )}
          </nav>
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

/** Screens of a signed-in account: without a session, go to sign-in and come back afterwards. */
const requireSession = ({ location }: { location: { href: string } }) => {
  if (!session.isSignedIn()) {
    // eslint-disable-next-line @typescript-eslint/only-throw-error -- TanStack Router's redirect protocol.
    throw redirect({ to: '/sign-in', search: { redirect: location.href } });
  }
};

const rootRoute = createRootRoute({ component: Layout, notFoundComponent: NotFound });

const signInRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/sign-in',
  validateSearch: (search: Record<string, unknown>): { redirect?: string } =>
    typeof search.redirect === 'string' ? { redirect: search.redirect } : {},
  component: function SignIn() {
    const { redirect: target } = signInRoute.useSearch();
    return <SignInScreen redirect={target} />;
  },
});

const startRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/',
  beforeLoad: requireSession,
  component: StartScreen,
});

const settingsRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/settings',
  beforeLoad: requireSession,
  component: SettingsScreen,
});

const newHuntRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/hunts/new',
  beforeLoad: requireSession,
  component: NewHuntScreen,
});

const huntListRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/hunts',
  beforeLoad: requireSession,
  component: HuntListScreen,
});

const huntRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/hunts/$huntId',
  beforeLoad: requireSession,
  component: function Hunt() {
    const { huntId } = huntRoute.useParams();
    // Keyed by hunt: moving to another hunt starts from a clean screen (composer, sheet, diagnoses).
    return <HuntScreen key={huntId} huntId={huntId} />;
  },
});

export const router = createRouter({
  routeTree: rootRoute.addChildren([signInRoute, startRoute, settingsRoute, newHuntRoute, huntListRoute, huntRoute]),
});

declare module '@tanstack/react-router' {
  interface Register {
    router: typeof router;
  }
}
