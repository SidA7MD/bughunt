import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { auditEventsQuery } from '../../api/queries';
import { useOnline } from '../../lib/useOnline';
import { ErrorPanel } from '../../ui/ErrorPanel';
import { CELL, HEAD, Pager, TABLE, useCursors, useDateTime } from './parts';

/** `/audit` (frontend guide section 4.3): every administration change, newest first, chained by SHA-256. */
export const AuditScreen = () => {
  const { t } = useTranslation();
  const online = useOnline();
  const time = useDateTime();
  const pages = useCursors();
  const audit = useQuery(auditEventsQuery(pages.cursor));

  return (
    <main className="mx-auto w-full max-w-[1120px] px-4 py-8">
      <h1 className="font-display text-[28px] font-semibold">{t('admin.audit.title')}</h1>
      <p className="mt-2 text-mute">{t('admin.audit.lead')}</p>
      {audit.isPending && (
        <p className="mt-8" aria-busy="true">
          {t('state.loading')}
        </p>
      )}
      {audit.isError && (
        <div className="mt-8">
          <ErrorPanel error={audit.error} offline={!online} onRetry={() => void audit.refetch()} />
        </div>
      )}
      {audit.isSuccess &&
        (audit.data.items.length === 0 ? (
          <p className="mt-8 text-mute">{t('admin.audit.empty')}</p>
        ) : (
          <div className="mt-8 overflow-x-auto">
            <table className={TABLE}>
              <thead>
                <tr>
                  <th className={HEAD}>{t('admin.audit.sequence')}</th>
                  <th className={HEAD}>{t('admin.audit.time')}</th>
                  <th className={HEAD}>{t('admin.audit.action')}</th>
                  <th className={HEAD}>{t('admin.audit.changes')}</th>
                  <th className={HEAD}>{t('admin.audit.reason')}</th>
                  <th className={HEAD}>{t('admin.audit.actor')}</th>
                  <th className={HEAD}>{t('admin.audit.hash')}</th>
                </tr>
              </thead>
              <tbody>
                {audit.data.items.map((event) => (
                  <tr key={event.id}>
                    <td className={CELL}>{event.sequence}</td>
                    <td className={CELL}>{time(event.occurredAt)}</td>
                    <td className={CELL}>
                      {t(`admin.action.${event.action}`)}
                      {event.targetId !== null && (
                        <span className="block font-mono text-[12px] text-mute" dir="ltr">
                          {event.targetId}
                        </span>
                      )}
                    </td>
                    <td className={CELL}>
                      <ul>
                        {event.changes.map((change) => (
                          <li key={change.field} dir="ltr" className="font-mono text-[13px]">
                            {change.field}: {change.before ?? t('admin.none')} → {change.after ?? t('admin.none')}
                          </li>
                        ))}
                      </ul>
                    </td>
                    <td className={CELL} dir="auto">
                      {event.reason ?? '-'}
                    </td>
                    <td className={CELL}>
                      <span className="font-mono text-[12px]" dir="ltr" title={event.actorId}>
                        {event.actorId.slice(0, 8)}
                      </span>
                    </td>
                    <td className={CELL}>
                      <span className="font-mono text-[12px]" dir="ltr" title={event.hash}>
                        {event.hash.slice(0, 12)}
                      </span>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        ))}
      {audit.isSuccess && (
        <Pager
          hasPrevious={pages.hasPrevious}
          nextCursor={audit.data.nextCursor}
          onPrevious={pages.previous}
          onNext={pages.next}
        />
      )}
    </main>
  );
};
