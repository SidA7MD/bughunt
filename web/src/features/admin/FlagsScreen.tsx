import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { turnFlagsQuery } from '../../api/queries';
import { useOnline } from '../../lib/useOnline';
import { ErrorPanel } from '../../ui/ErrorPanel';
import { MessageText } from '../../ui/MessageText';
import { Pager, useCursors, useDateTime } from './parts';

/**
 * `/flags` (frontend guide section 4.3): reported replies, newest first, for prompt review. Only the reported turn
 * is shown, never the rest of the conversation (docs/modules/admin.md section 3).
 */
export const FlagsScreen = () => {
  const { t } = useTranslation();
  const online = useOnline();
  const time = useDateTime();
  const pages = useCursors();
  const flags = useQuery(turnFlagsQuery(pages.cursor));

  return (
    <main className="mx-auto w-full max-w-[1120px] px-4 py-8">
      <h1 className="font-display text-[28px] font-semibold">{t('admin.flags.title')}</h1>
      <p className="mt-2 text-mute">{t('admin.flags.lead')}</p>
      {flags.isPending && (
        <p className="mt-8" aria-busy="true">
          {t('state.loading')}
        </p>
      )}
      {flags.isError && (
        <div className="mt-8">
          <ErrorPanel error={flags.error} offline={!online} onRetry={() => void flags.refetch()} />
        </div>
      )}
      {flags.isSuccess &&
        (flags.data.items.length === 0 ? (
          <p className="mt-8 text-mute">{t('admin.flags.empty')}</p>
        ) : (
          <ul className="mt-8 divide-y divide-rule border-y border-rule">
            {flags.data.items.map((item) => (
              <li key={item.flag.id} className="py-4">
                <p className="flex flex-wrap gap-x-4 gap-y-1 text-[14px] text-mute">
                  <span className="font-semibold text-ink">{t(`hunt.flag.reason.${item.flag.reason}`)}</span>
                  <span>{time(item.flag.createdAt)}</span>
                  <span>{t('admin.flags.turn', { number: item.turnNumber })}</span>
                </p>
                <p className="mt-1 font-medium" dir="auto">
                  {t('admin.flags.misconception', { title: item.misconceptionTitle })}
                </p>
                <div className="mt-3 grid gap-3 md:grid-cols-2">
                  <div className="rounded-[8px] border border-rule p-3">
                    <p className="text-[13px] font-semibold text-mute">{t('admin.flags.learner')}</p>
                    <MessageText text={item.learnerMessage} />
                  </div>
                  <div className="rounded-[8px] border border-rule bg-wash p-3">
                    <p className="text-[13px] font-semibold text-mute">{t('admin.flags.student')}</p>
                    <MessageText text={item.studentReply} />
                  </div>
                </div>
                {item.comment !== null && (
                  <div className="mt-3">
                    <p className="text-[13px] font-semibold text-mute">{t('admin.flags.comment')}</p>
                    <p dir="auto">{item.comment}</p>
                  </div>
                )}
              </li>
            ))}
          </ul>
        ))}
      {flags.isSuccess && (
        <Pager
          hasPrevious={pages.hasPrevious}
          nextCursor={flags.data.nextCursor}
          onPrevious={pages.previous}
          onNext={pages.next}
        />
      )}
    </main>
  );
};
