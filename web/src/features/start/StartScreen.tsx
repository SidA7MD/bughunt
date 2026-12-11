import { useQuery } from '@tanstack/react-query';
import { Link } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { appConfigQuery, huntsQuery, meQuery } from '../../api/queries';
import { useOnline } from '../../lib/useOnline';
import { ErrorPanel } from '../../ui/ErrorPanel';

/**
 * Home: start a hunt, the hunts in progress, and what a hunt is, with the real limits read from getAppConfig (S-01,
 * S-02, S-03, S-05, S-09). Loading, error and offline states are part of the screen.
 */
export const StartScreen = () => {
  const { t, i18n } = useTranslation();
  const online = useOnline();
  const config = useQuery(appConfigQuery);
  const me = useQuery(meQuery);
  const active = useQuery(huntsQuery('ACTIVE'));
  const inProgress = Array.isArray(active.data?.items) ? active.data.items : [];
  const name = me.data?.displayName;

  return (
    <main className="mx-auto w-full max-w-[720px] px-4 py-12">
      {name !== undefined && name !== null && (
        <p className="mb-4 font-medium text-mute" dir="auto">
          {t('start.greeting', { name })}
        </p>
      )}
      <h1 className="font-display text-[28px] font-semibold leading-tight sm:text-[40px]">{t('start.title')}</h1>
      <p className="mt-4 text-mute">{t('start.lead')}</p>
      <Link
        to="/hunts/new"
        className="mt-8 inline-flex min-h-11 items-center rounded-[8px] border border-ink bg-ink px-4 font-medium text-paper hover:opacity-90"
      >
        {t('start.play')}
      </Link>

      {active.isSuccess && (
        <section aria-labelledby="in-progress" className="mt-12">
          <h2 id="in-progress" className="font-display text-[20px] font-semibold">
            {t('start.inProgress')}
          </h2>
          {inProgress.length === 0 ? (
            <p className="mt-4 text-mute">{t('start.noneInProgress')}</p>
          ) : (
            <ul className="mt-4 divide-y divide-rule border-y border-rule">
              {inProgress.map((hunt) => (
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
                    <span className="text-[13px] text-mute">{t(`hunts.status.${hunt.status}`)}</span>
                  </Link>
                </li>
              ))}
            </ul>
          )}
        </section>
      )}

      <section aria-labelledby="rules" aria-busy={config.isPending} className="mt-12">
        <h2 id="rules" className="font-display text-[20px] font-semibold">
          {t('start.rulesTitle')}
        </h2>
        {config.isPending && (
          <ul aria-label={t('state.loading')} className="mt-4 divide-y divide-rule border-y border-rule">
            {[0, 1, 2, 3, 4, 5].map((row) => (
              <li key={row} className="py-3">
                <span className="block h-[26px] w-2/3 rounded bg-wash" />
              </li>
            ))}
          </ul>
        )}
        {config.isError && (
          <div className="mt-4">
            <ErrorPanel error={config.error} offline={!online} onRetry={() => void config.refetch()} />
          </div>
        )}
        {config.isSuccess && (
          <ul className="mt-4 divide-y divide-rule border-y border-rule">
            <li className="py-3">{t('start.turns', { count: config.data.limits.turnLimit })}</li>
            <li className="py-3">{t('start.attempts', { count: config.data.limits.diagnosisAttemptLimit })}</li>
            <li className="py-3">{t('start.hints', { count: config.data.limits.hintLimit })}</li>
            <li className="py-3">{t('start.messageLength', { max: config.data.limits.maxMessageLength })}</li>
            <li className="py-3">{t('start.dailyHunts', { count: config.data.limits.dailyHuntQuota })}</li>
            <li className="py-3">{t('start.activeHunts', { count: config.data.limits.maxActiveHunts })}</li>
          </ul>
        )}
      </section>
    </main>
  );
};
