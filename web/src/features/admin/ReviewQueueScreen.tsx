import { useQuery } from '@tanstack/react-query';
import { Link } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { reviewQueueQuery } from '../../api/queries';
import { localized } from '../../lib/localized';
import { useOnline } from '../../lib/useOnline';
import { ErrorPanel } from '../../ui/ErrorPanel';
import { CELL, HEAD, Pager, TABLE, useCursors, useDateTime } from './parts';

/** `/reviews` (frontend guide section 4.3): misconceptions waiting for review, oldest submission first. */
export const ReviewQueueScreen = () => {
  const { t, i18n } = useTranslation();
  const online = useOnline();
  const time = useDateTime();
  const pages = useCursors();
  const queue = useQuery(reviewQueueQuery(pages.cursor));

  return (
    <main className="mx-auto w-full max-w-[1120px] px-4 py-8">
      <h1 className="font-display text-[28px] font-semibold">{t('admin.reviews.title')}</h1>
      <p className="mt-2 text-mute">{t('admin.reviews.lead')}</p>
      {queue.isPending && (
        <p className="mt-8" aria-busy="true">
          {t('state.loading')}
        </p>
      )}
      {queue.isError && (
        <div className="mt-8">
          <ErrorPanel error={queue.error} offline={!online} onRetry={() => void queue.refetch()} />
        </div>
      )}
      {queue.isSuccess &&
        (queue.data.items.length === 0 ? (
          <p className="mt-8 text-mute">{t('admin.reviews.empty')}</p>
        ) : (
          <div className="mt-8 overflow-x-auto">
            <table className={TABLE}>
              <thead>
                <tr>
                  <th className={HEAD}>{t('admin.reviews.name')}</th>
                  <th className={HEAD}>{t('admin.reviews.topic')}</th>
                  <th className={HEAD}>{t('admin.reviews.language')}</th>
                  <th className={HEAD}>{t('admin.reviews.difficulty')}</th>
                  <th className={HEAD}>{t('admin.reviews.submitted')}</th>
                </tr>
              </thead>
              <tbody>
                {queue.data.items.map((item) => (
                  <tr key={item.id}>
                    <td className={CELL}>
                      <Link
                        to="/reviews/$misconceptionId"
                        params={{ misconceptionId: item.id }}
                        className="font-semibold underline"
                        dir="auto"
                      >
                        {item.title}
                      </Link>
                    </td>
                    <td className={CELL}>{localized(item.topic.names, i18n.language)}</td>
                    <td className={CELL}>{t(`language.${item.language}`)}</td>
                    <td className={CELL}>{t(`difficulty.${item.difficulty}`)}</td>
                    <td className={CELL}>{time(item.updatedAt)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        ))}
      {queue.isSuccess && (
        <Pager
          hasPrevious={pages.hasPrevious}
          nextCursor={queue.data.nextCursor}
          onPrevious={pages.previous}
          onNext={pages.next}
        />
      )}
    </main>
  );
};
