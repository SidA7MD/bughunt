import { useQuery } from '@tanstack/react-query';
import { Link } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import type { ConceptResult, MisconceptionResult } from '../../api/generated/bug-hunt';
import { reportQuery, subjectsQuery } from '../../api/queries';
import { formattingLocale } from '../../i18n/language';
import { useOnline } from '../../lib/useOnline';
import { BugMark } from '../../ui/BugMark';
import { ErrorPanel } from '../../ui/ErrorPanel';

/** Blind spots first: they are the real gaps (frontend guide section 6.3). */
const GROUPS: ConceptResult[] = ['BLIND_SPOT', 'DETECTED_NOT_CORRECTED', 'MASTERED'];

/**
 * `/report` (frontend guide section 6.3, BR-10): the three counts, then every misconception met, grouped by its best
 * result. The subject filter lives in the address.
 */
export const ReportScreen = ({ subjectId }: { subjectId?: string | undefined }) => {
  const { t, i18n } = useTranslation();
  const online = useOnline();
  const report = useQuery(reportQuery(subjectId));
  const subjects = useQuery(subjectsQuery);

  return (
    <main className="mx-auto w-full max-w-[720px] px-4 py-12">
      <h1 className="font-display text-[28px] font-semibold">{t('report.title')}</h1>

      {subjects.isSuccess && subjects.data.items.length > 0 && (
        <nav aria-label={t('report.filter')} className="mt-6 flex flex-wrap gap-2">
          <FilterLink selected={subjectId === undefined} label={t('report.allSubjects')} />
          {subjects.data.items.map((subject) => (
            <FilterLink
              key={subject.id}
              subjectId={subject.id}
              selected={subjectId === subject.id}
              label={localized(subject.names, i18n.language)}
            />
          ))}
        </nav>
      )}

      {report.isPending && (
        <p className="mt-8" aria-busy="true">
          {t('state.loading')}
        </p>
      )}
      {report.isError && (
        <div className="mt-8">
          <ErrorPanel error={report.error} offline={!online} onRetry={() => void report.refetch()} />
        </div>
      )}
      {report.isSuccess && <ReportView items={report.data.misconceptions} totals={report.data.totals} />}
    </main>
  );
};

const ReportView = ({
  items,
  totals,
}: {
  items: MisconceptionResult[];
  totals: { mastered: number; detectedNotCorrected: number; blindSpots: number };
}) => {
  const { t } = useTranslation();
  if (items.length === 0) {
    return (
      <div className="mt-8">
        <p className="text-mute">{t('report.empty')}</p>
        <Link
          to="/hunts/new"
          className="mt-6 inline-flex min-h-11 items-center rounded-[8px] border border-ink bg-ink px-4 font-medium text-paper hover:opacity-90"
        >
          {t('start.play')}
        </Link>
      </div>
    );
  }
  return (
    <>
      <dl className="mt-8 grid grid-cols-3 gap-4 border-y border-rule py-4">
        <Count label={t('report.MASTERED')} value={totals.mastered} />
        <Count label={t('report.DETECTED_NOT_CORRECTED')} value={totals.detectedNotCorrected} />
        <Count label={t('report.BLIND_SPOT')} value={totals.blindSpots} />
      </dl>
      {GROUPS.map((group) => {
        const rows = items.filter((item) => item.result === group);
        if (rows.length === 0) {
          return null;
        }
        return (
          <section key={group} aria-labelledby={`group-${group}`} className="mt-10">
            <h2 id={`group-${group}`} className="font-display text-[20px] font-semibold">
              {t(`report.${group}`)}
            </h2>
            <ul className="mt-4 divide-y divide-rule border-y border-rule">
              {rows.map((item) => (
                <Row key={item.misconceptionId} item={item} />
              ))}
            </ul>
          </section>
        );
      })}
    </>
  );
};

const Row = ({ item }: { item: MisconceptionResult }) => {
  const { t, i18n } = useTranslation();
  const lastPlayed = new Intl.DateTimeFormat(formattingLocale(i18n.language), { dateStyle: 'medium' }).format(
    new Date(item.lastPlayedAt),
  );
  return (
    <li className="flex items-start gap-3 py-4">
      <span className="pt-1">
        {item.result === 'BLIND_SPOT' ? (
          <BugMark form="pinned" size={20} />
        ) : (
          <span aria-hidden="true" className="inline-block size-5 rounded-full border-2 border-ink" />
        )}
      </span>
      <div className="min-w-0 flex-1">
        <p className="font-semibold" dir="auto">
          {item.title}
        </p>
        <p className="text-[13px] text-mute">
          {localized(item.topic.names, i18n.language)} · {t('report.timesPlayed', { count: item.timesPlayed })} ·{' '}
          {t('report.lastPlayed', { date: lastPlayed })}
        </p>
        <Link
          to="/hunts/new"
          search={{ subjectId: item.topic.subjectId, topicId: item.topic.id }}
          className="mt-1 inline-flex min-h-11 items-center font-medium underline underline-offset-2"
        >
          {t('report.practise')}
        </Link>
      </div>
    </li>
  );
};

const Count = ({ label, value }: { label: string; value: number }) => {
  const { t } = useTranslation();
  return (
    <div>
      <dt className="text-[13px] text-mute">{label}</dt>
      <dd className="font-display text-[28px] font-semibold">{t('report.count', { value })}</dd>
    </div>
  );
};

/** Selected by weight and a filled background, never a coloured line (frontend guide section 2.2). */
const FilterLink = ({ subjectId, selected, label }: { subjectId?: string; selected: boolean; label: string }) => (
  <Link
    to="/report"
    search={subjectId === undefined ? {} : { subjectId }}
    aria-current={selected ? 'page' : undefined}
    className={`inline-flex min-h-11 items-center rounded-[8px] border border-rule px-3 ${
      selected ? 'bg-wash font-semibold' : 'hover:bg-wash'
    }`}
  >
    {label}
  </Link>
);

const localized = (names: { ar: string; fr: string; en: string }, language: string): string =>
  language === 'ar' ? names.ar : language === 'fr' ? names.fr : names.en;
