import {
  Link,
  Outlet,
  createRootRoute,
  createRoute,
  createRouter,
  redirect,
  useRouterState,
} from '@tanstack/react-router';
import { useQuery } from '@tanstack/react-query';
import { useSyncExternalStore } from 'react';
import { useTranslation } from 'react-i18next';
import { MisconceptionStatus, type QMisconceptionStatusParameter } from '../api/generated/bug-hunt';
import { meQuery } from '../api/queries';
import { session } from '../api/session';
import { SignInScreen } from '../features/auth/SignInScreen';
import { ClassesScreen } from '../features/classes/ClassesScreen';
import { HuntListScreen } from '../features/hunts/HuntListScreen';
import { DebriefScreen } from '../features/hunts/DebriefScreen';
import { HuntScreen } from '../features/hunts/HuntScreen';
import { NewHuntScreen } from '../features/hunts/NewHuntScreen';
import { ReportScreen } from '../features/report/ReportScreen';
import { SettingsScreen } from '../features/settings/SettingsScreen';
import { StartScreen } from '../features/start/StartScreen';
import { ClassReportScreen } from '../features/teach/ClassReportScreen';
import { MisconceptionEditor } from '../features/teach/MisconceptionEditor';
import { TeachClassesScreen } from '../features/teach/TeachClassesScreen';
import { TeachScreen } from '../features/teach/TeachScreen';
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
  // Instructor items appear only for accounts with the INSTRUCTOR role (frontend guide section 4.4).
  const me = useQuery({ ...meQuery, enabled: signedIn });
  const instructor = signedIn && me.data?.roles.includes('INSTRUCTOR') === true;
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
                <Link to="/report" className={NAV_LINK} activeProps={{ className: 'bg-wash font-semibold' }}>
                  {t('nav.report')}
                </Link>
                <Link to="/classes" className={NAV_LINK} activeProps={{ className: 'bg-wash font-semibold' }}>
                  {t('nav.classes')}
                </Link>
                {instructor && (
                  <Link to="/teach" className={NAV_LINK} activeProps={{ className: 'bg-wash font-semibold' }}>
                    {t('nav.teach')}
                  </Link>
                )}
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

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/** A uuid from the address, or nothing: anything else in the URL is ignored. */
const uuidParam = (value: unknown): string | undefined =>
  typeof value === 'string' && UUID.test(value) ? value : undefined;

const newHuntRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/hunts/new',
  beforeLoad: requireSession,
  validateSearch: (search: Record<string, unknown>): { subjectId?: string; topicId?: string } => {
    const subjectId = uuidParam(search.subjectId);
    const topicId = uuidParam(search.topicId);
    return subjectId === undefined ? {} : topicId === undefined ? { subjectId } : { subjectId, topicId };
  },
  component: function NewHunt() {
    const { subjectId, topicId } = newHuntRoute.useSearch();
    return <NewHuntScreen subjectId={subjectId} topicId={topicId} />;
  },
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

const debriefRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/hunts/$huntId/debrief',
  beforeLoad: requireSession,
  component: function Debrief() {
    const { huntId } = debriefRoute.useParams();
    return <DebriefScreen key={huntId} huntId={huntId} />;
  },
});

const reportRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/report',
  beforeLoad: requireSession,
  validateSearch: (search: Record<string, unknown>): { subjectId?: string } => {
    const subjectId = uuidParam(search.subjectId);
    return subjectId === undefined ? {} : { subjectId };
  },
  component: function Report() {
    const { subjectId } = reportRoute.useSearch();
    return <ReportScreen subjectId={subjectId} />;
  },
});

const classesRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/classes',
  beforeLoad: requireSession,
  component: ClassesScreen,
});

const STATUSES: readonly string[] = Object.values(MisconceptionStatus);

const teachRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/teach',
  beforeLoad: requireSession,
  validateSearch: (search: Record<string, unknown>): { status?: QMisconceptionStatusParameter } =>
    typeof search.status === 'string' && STATUSES.includes(search.status)
      ? { status: search.status as QMisconceptionStatusParameter }
      : {},
  component: function Teach() {
    const { status } = teachRoute.useSearch();
    return <TeachScreen status={status} />;
  },
});

const newMisconceptionRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/teach/misconceptions/new',
  beforeLoad: requireSession,
  component: function NewMisconception() {
    return <MisconceptionEditor />;
  },
});

const misconceptionRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/teach/misconceptions/$misconceptionId',
  beforeLoad: requireSession,
  component: function EditMisconception() {
    const { misconceptionId } = misconceptionRoute.useParams();
    return <MisconceptionEditor key={misconceptionId} misconceptionId={misconceptionId} />;
  },
});

const teachClassesRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/teach/classes',
  beforeLoad: requireSession,
  component: TeachClassesScreen,
});

const classReportRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/teach/classes/$classId',
  beforeLoad: requireSession,
  component: function ClassReport() {
    const { classId } = classReportRoute.useParams();
    return <ClassReportScreen key={classId} classId={classId} />;
  },
});

export const router = createRouter({
  routeTree: rootRoute.addChildren([
    signInRoute,
    startRoute,
    settingsRoute,
    newHuntRoute,
    huntListRoute,
    huntRoute,
    debriefRoute,
    reportRoute,
    classesRoute,
    teachRoute,
    newMisconceptionRoute,
    misconceptionRoute,
    teachClassesRoute,
    classReportRoute,
  ]),
});

declare module '@tanstack/react-router' {
  interface Register {
    router: typeof router;
  }
}
