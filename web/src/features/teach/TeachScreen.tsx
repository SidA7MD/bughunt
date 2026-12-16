import { useQuery } from '@tanstack/react-query';
import { Link } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { MisconceptionStatus, type QMisconceptionStatusParameter } from '../../api/generated/bug-hunt';
import { myMisconceptionsQuery } from '../../api/queries';
import { useOnline } from '../../lib/useOnline';
import { ErrorPanel } from '../../ui/ErrorPanel';
import { localized } from '../../lib/localized';

/** `/teach` (frontend guide section 4.2): my misconceptions by status, newest change first. */
export const TeachScreen = ({ status }: { status?: QMisconceptionStatusParameter | undefined }) => {
  const { t, i18n } = useTranslation();
  const online = useOnline();
  const list = useQuery(myMisconceptionsQuery(status));

  return (
    <main className="mx-auto w-full max-w-[1120px] px-4 py-12">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <h1 className="font-display text-[28px] font-semibold">{t('teach.title')}</h1>
        <div className="flex flex-wrap gap-2">
          <Link
            to="/teach/classes"
            className="inline-flex min-h-11 items-center rounded-[8px] border border-rule px-4 font-medium hover:bg-wash"
          >
            {t('teach.classes')}
          </Link>
          <Link
            to="/teach/misconceptions/new"
            className="inline-flex min-h-11 items-center rounded-[8px] border border-ink bg-ink px-4 font-medium text-paper hover:opacity-90"
          >
            {t('teach.new')}
          </Link>
        </div>
      </div>

      <nav aria-label={t('teach.filter')} className="mt-6 flex flex-wrap gap-2">
        <Filter selected={status === undefined} label={t('teach.all')} />
        {Object.values(MisconceptionStatus).map((value) => (
          <Filter key={value} status={value} selected={status === value} label={t(`teach.status.${value}`)} />
        ))}
      </nav>

      {list.isPending && (
        <p className="mt-8" aria-busy="true">
          {t('state.loading')}
        </p>
      )}
      {list.isError && (
        <div className="mt-8">
          <ErrorPanel error={list.error} offline={!online} onRetry={() => void list.refetch()} />
        </div>
      )}
      {list.isSuccess &&
        (list.data.items.length === 0 ? (
          <p className="mt-8 text-mute">{t('teach.empty')}</p>
        ) : (
          <ul className="mt-8 divide-y divide-rule border-y border-rule">
            {list.data.items.map((item) => (
              <li key={item.id}>
                <Link
                  to="/teach/misconceptions/$misconceptionId"
                  params={{ misconceptionId: item.id }}
                  className="flex min-h-11 flex-wrap items-center justify-between gap-2 py-3 hover:bg-wash"
                >
                  <span>
                    <span className="block font-semibold" dir="auto" lang={item.language}>
                      {item.title}
                    </span>
                    <span className="block text-[13px] text-mute">
                      {localized(item.topic.names, i18n.language)} · {t(`difficulty.${item.difficulty}`)} ·{' '}
                      {t(`language.${item.language}`)}
                    </span>
                  </span>
                  <span className="text-[13px] font-semibold">{t(`teach.status.${item.status}`)}</span>
                </Link>
              </li>
            ))}
          </ul>
        ))}
    </main>
  );
};

/** Selected by weight and a filled background, never a coloured line (frontend guide section 2.2). */
const Filter = ({
  status,
  selected,
  label,
}: {
  status?: QMisconceptionStatusParameter;
  selected: boolean;
  label: string;
}) => (
  <Link
    to="/teach"
    search={status === undefined ? {} : { status }}
    aria-current={selected ? 'page' : undefined}
    className={`inline-flex min-h-11 items-center rounded-[8px] border border-rule px-3 ${
      selected ? 'bg-wash font-semibold' : 'hover:bg-wash'
    }`}
  >
    {label}
  </Link>
);
