import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  Link,
  Outlet,
  createRootRoute,
  createRoute,
  createRouter,
  redirect,
  useNavigate,
} from '@tanstack/react-router';
import { useEffect, useSyncExternalStore } from 'react';
import { useTranslation } from 'react-i18next';
import { logout } from '../api/generated/bug-hunt';
import { meQuery } from '../api/queries';
import { session } from '../api/session';
import { AccountScreen } from '../features/admin/AccountScreen';
import { AccountsScreen } from '../features/admin/AccountsScreen';
import { AuditScreen } from '../features/admin/AuditScreen';
import { FlagsScreen } from '../features/admin/FlagsScreen';
import { ReviewQueueScreen } from '../features/admin/ReviewQueueScreen';
import { ReviewScreen } from '../features/admin/ReviewScreen';
import { SettingsScreen } from '../features/admin/SettingsScreen';
import { SignInScreen } from '../features/auth/SignInScreen';
import { Button } from '../ui/Button';
import { LanguageSwitcher } from '../ui/LanguageSwitcher';

const useSignedIn = (): boolean =>
  useSyncExternalStore(
    (listener) => session.subscribe(listener),
    () => session.isSignedIn(),
    () => false,
  );

const NAV_LINK = 'flex min-h-11 items-center rounded-[8px] px-3 font-medium';
const ACTIVE = { className: 'bg-wash font-semibold' };

/** The account behind the session must be an administrator; anyone else gets an explanation, not empty screens. */
const AdminOnly = () => {
  const { t } = useTranslation();
  const me = useQuery(meQuery);
  if (me.isSuccess && !me.data.roles.includes('ADMIN')) {
    return (
      <main className="mx-auto w-full max-w-[720px] px-4 py-12">
        <p role="alert" className="font-semibold">
          {t('admin.notAdmin')}
        </p>
      </main>
    );
  }
  return <Outlet />;
};

const Layout = () => {
  const { t } = useTranslation();
  const signedIn = useSignedIn();
  const client = useQueryClient();
  const navigate = useNavigate();
  useEffect(() => {
    document.title = t('admin.title');
  }, [t]);
  const signOut = useMutation({
    mutationFn: () => logout(),
    onSettled: async () => {
      session.clear();
      client.clear();
      await navigate({ to: '/sign-in' });
    },
  });
  return (
    <div className="min-h-dvh bg-paper text-ink">
      <header className="border-b border-rule">
        <div className="mx-auto flex w-full max-w-[1120px] flex-wrap items-center justify-between gap-4 px-4 py-3">
          <Link to="/reviews" className="font-display text-[20px] font-semibold">
            {t('admin.title')}
          </Link>
          {signedIn && (
            <nav aria-label={t('admin.nav.label')} className="flex flex-wrap items-center gap-1">
              <Link to="/reviews" className={NAV_LINK} activeProps={ACTIVE}>
                {t('admin.nav.reviews')}
              </Link>
              <Link to="/flags" className={NAV_LINK} activeProps={ACTIVE}>
                {t('admin.nav.flags')}
              </Link>
              <Link to="/accounts" className={NAV_LINK} activeProps={ACTIVE}>
                {t('admin.nav.accounts')}
              </Link>
              <Link to="/settings" className={NAV_LINK} activeProps={ACTIVE}>
                {t('admin.nav.settings')}
              </Link>
              <Link to="/audit" className={NAV_LINK} activeProps={ACTIVE}>
                {t('admin.nav.audit')}
              </Link>
            </nav>
          )}
          <div className="flex items-center gap-2">
            <LanguageSwitcher />
            {signedIn && (
              <Button
                disabled={signOut.isPending}
                onClick={() => {
                  signOut.mutate();
                }}
              >
                {t('settings.signOut')}
              </Button>
            )}
          </div>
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
    return <SignInScreen redirect={target ?? '/reviews'} />;
  },
});

/** Every administration screen: a session, then the ADMIN role (the server checks both again, with Access). */
const adminRoute = createRoute({
  getParentRoute: () => rootRoute,
  id: 'admin',
  beforeLoad: requireSession,
  component: AdminOnly,
});

const homeRoute = createRoute({
  getParentRoute: () => adminRoute,
  path: '/',
  beforeLoad: () => {
    // eslint-disable-next-line @typescript-eslint/only-throw-error -- TanStack Router's redirect protocol.
    throw redirect({ to: '/reviews' });
  },
});

const reviewsRoute = createRoute({
  getParentRoute: () => adminRoute,
  path: '/reviews',
  component: ReviewQueueScreen,
});

const reviewRoute = createRoute({
  getParentRoute: () => adminRoute,
  path: '/reviews/$misconceptionId',
  component: function Review() {
    const { misconceptionId } = reviewRoute.useParams();
    return <ReviewScreen key={misconceptionId} misconceptionId={misconceptionId} />;
  },
});

const flagsRoute = createRoute({
  getParentRoute: () => adminRoute,
  path: '/flags',
  component: FlagsScreen,
});

const accountsRoute = createRoute({
  getParentRoute: () => adminRoute,
  path: '/accounts',
  validateSearch: (search: Record<string, unknown>): { email?: string } =>
    typeof search.email === 'string' && search.email.trim() !== '' ? { email: search.email.trim() } : {},
  component: function Accounts() {
    const { email } = accountsRoute.useSearch();
    return <AccountsScreen key={email ?? ''} email={email} />;
  },
});

const accountRoute = createRoute({
  getParentRoute: () => adminRoute,
  path: '/accounts/$accountId',
  component: function Account() {
    const { accountId } = accountRoute.useParams();
    return <AccountScreen key={accountId} accountId={accountId} />;
  },
});

const settingsRoute = createRoute({
  getParentRoute: () => adminRoute,
  path: '/settings',
  component: SettingsScreen,
});

const auditRoute = createRoute({
  getParentRoute: () => adminRoute,
  path: '/audit',
  component: AuditScreen,
});

export const adminRouter = createRouter({
  routeTree: rootRoute.addChildren([
    signInRoute,
    adminRoute.addChildren([
      homeRoute,
      reviewsRoute,
      reviewRoute,
      flagsRoute,
      accountsRoute,
      accountRoute,
      settingsRoute,
      auditRoute,
    ]),
  ]),
});

declare module '@tanstack/react-router' {
  interface Register {
    router: typeof adminRouter;
  }
}
