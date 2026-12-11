import { useQuery } from '@tanstack/react-query';
import { Link } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { huntsQuery } from '../../api/queries';
import { useOnline } from '../../lib/useOnline';
import { ErrorPanel } from '../../ui/ErrorPanel';

/** `/hunts`: history, most recent activity first (listMyHunts). */
export const HuntListScreen = () => {
  const { t, i18n } = useTranslation();
  const online = useOnline();
  const hunts = useQuery(huntsQuery());

  return (
    <main className="mx-auto w-full max-w-[720px] px-4 py-12">
      <h1 className="font-display text-[28px] font-semibold">{t('hunts.title')}</h1>
      {hunts.isPending && (
        <p className="mt-6" aria-busy="true">
          {t('state.loading')}
        </p>
      )}
      {hunts.isError && (
        <div className="mt-6">
          <ErrorPanel error={hunts.error} offline={!online} onRetry={() => void hunts.refetch()} />
        </div>
      )}
      {hunts.isSuccess && hunts.data.items.length === 0 && <p className="mt-6 text-mute">{t('hunts.empty')}</p>}
      {hunts.isSuccess && hunts.data.items.length > 0 && (
        <ul className="mt-6 divide-y divide-rule border-y border-rule">
          {hunts.data.items.map((hunt) => (
            <li key={hunt.id}>
              <Link
                to="/hunts/$huntId"
                params={{ huntId: hunt.id }}
                className="flex min-h-11 items-center justify-between gap-4 py-3 hover:bg-wash"
              >
                <span className="font-medium">
                  {i18n.language === 'ar'
                    ? hunt.topic.names.ar
                    : i18n.language === 'fr'
                      ? hunt.topic.names.fr
                      : hunt.topic.names.en}
                </span>
                <span className="text-[13px] text-mute">
                  {t(`hunts.status.${hunt.status}`)}
                  {hunt.points !== null && ` · ${t('hunt.points', { points: hunt.points })}`}
                </span>
              </Link>
            </li>
          ))}
        </ul>
      )}
    </main>
  );
};
