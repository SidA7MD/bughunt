import { useQuery } from '@tanstack/react-query';
import { Link } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import type { Class, ClassReport } from '../../api/generated/bug-hunt';
import { classQuery, classReportQuery } from '../../api/queries';
import { useOnline } from '../../lib/useOnline';
import { BugMark } from '../../ui/BugMark';
import { ErrorPanel } from '../../ui/ErrorPanel';
import { localized } from '../../lib/localized';

/**
 * `/teach/classes/:classId` (frontend guide section 7.2, ADR 0008): the join code, aggregates per misconception the
 * server shows (5 plays at least), and the totals of learners who chose to share. Never a conversation.
 */
export const ClassReportScreen = ({ classId }: { classId: string }) => {
  const { t } = useTranslation();
  const online = useOnline();
  const group = useQuery(classQuery(classId));
  const report = useQuery(classReportQuery(classId));

  if (group.isPending || report.isPending) {
    return (
      <main className="mx-auto w-full max-w-[1120px] px-4 py-12" aria-busy="true">
        <p>{t('state.loading')}</p>
      </main>
    );
  }
  if (group.isError || report.isError) {
    const failed = group.isError ? group : report;
    return (
      <main className="mx-auto w-full max-w-[1120px] px-4 py-12">
        <ErrorPanel error={failed.error} offline={!online} onRetry={() => void failed.refetch()} />
      </main>
    );
  }
  return <ReportView group={group.data} report={report.data} />;
};

const ReportView = ({ group, report }: { group: Class; report: ClassReport }) => {
  const { t, i18n } = useTranslation();
  return (
    <main className="mx-auto w-full max-w-[1120px] px-4 py-12">
      <Link to="/teach/classes" className="inline-flex min-h-11 items-center gap-2 text-mute">
        <span aria-hidden="true" className="rtl:-scale-x-100">
          ←
        </span>
        {t('teach.classes')}
      </Link>
      <h1 className="mt-4 font-display text-[28px] font-semibold" dir="auto">
        {group.name}
      </h1>
      <p className="mt-2">
        {t('teach.joinCode')}{' '}
        <span dir="ltr" className="font-mono text-[20px] font-semibold tracking-[0.2em]">
          {group.joinCode}
        </span>
      </p>
      <dl className="mt-6 grid grid-cols-2 gap-4 border-y border-rule py-4 sm:max-w-[480px]">
        <div>
          <dt className="text-[13px] text-mute">{t('teach.memberCount')}</dt>
          <dd className="font-display text-[28px] font-semibold">{t('report.count', { value: report.memberCount })}</dd>
        </div>
        <div>
          <dt className="text-[13px] text-mute">{t('teach.sharingCount')}</dt>
          <dd className="font-display text-[28px] font-semibold">
            {t('report.count', { value: report.consentingMemberCount })}
          </dd>
        </div>
      </dl>

      <section aria-labelledby="class-misconceptions" className="mt-10">
        <h2 id="class-misconceptions" className="font-display text-[20px] font-semibold">
          {t('teach.byMisconception')}
        </h2>
        <p className="mt-1 text-[13px] text-mute">{t('teach.threshold')}</p>
        {report.misconceptions.length === 0 ? (
          <p className="mt-4 text-mute">{t('teach.notEnoughPlays')}</p>
        ) : (
          <table className="mt-4 w-full border-collapse text-start">
            <thead>
              <tr className="border-b border-rule text-[13px] text-mute">
                <th scope="col" className="py-2 text-start font-medium">
                  {t('teach.misconception')}
                </th>
                <th scope="col" className="py-2 text-end font-medium">
                  {t('teach.plays')}
                </th>
                <th scope="col" className="py-2 text-end font-medium">
                  {t('teach.spotted')}
                </th>
                <th scope="col" className="py-2 text-end font-medium">
                  {t('teach.fixed')}
                </th>
              </tr>
            </thead>
            <tbody>
              {report.misconceptions.map((stat) => (
                <tr key={stat.misconceptionId} className="border-b border-rule">
                  <td className="py-3">
                    <span className="flex items-center gap-2">
                      {stat.spottedPercent < 50 && <BugMark form="pinned" size={20} />}
                      <span className="font-semibold" dir="auto">
                        {stat.title}
                      </span>
                    </span>
                    <span className="block text-[13px] text-mute">{localized(stat.topic.names, i18n.language)}</span>
                  </td>
                  <td className="py-3 text-end">{t('report.count', { value: stat.plays })}</td>
                  <td className="py-3 text-end">{t('teach.percent', { value: stat.spottedPercent })}</td>
                  <td className="py-3 text-end">{t('teach.percent', { value: stat.fixedPercent })}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </section>

      <section aria-labelledby="class-learners" className="mt-10">
        <h2 id="class-learners" className="font-display text-[20px] font-semibold">
          {t('teach.learners')}
        </h2>
        <p className="mt-1 text-[13px] text-mute">{t('teach.consentNote')}</p>
        {report.learners.length === 0 ? (
          <p className="mt-4 text-mute">{t('teach.noLearners')}</p>
        ) : (
          <table className="mt-4 w-full border-collapse">
            <thead>
              <tr className="border-b border-rule text-[13px] text-mute">
                <th scope="col" className="py-2 text-start font-medium">
                  {t('teach.learner')}
                </th>
                <th scope="col" className="py-2 text-end font-medium">
                  {t('report.MASTERED')}
                </th>
                <th scope="col" className="py-2 text-end font-medium">
                  {t('report.DETECTED_NOT_CORRECTED')}
                </th>
                <th scope="col" className="py-2 text-end font-medium">
                  {t('report.BLIND_SPOT')}
                </th>
              </tr>
            </thead>
            <tbody>
              {report.learners.map((learner, index) => (
                <tr key={`${learner.displayName}-${String(index)}`} className="border-b border-rule">
                  <td className="py-3" dir="auto">
                    {learner.displayName}
                  </td>
                  <td className="py-3 text-end">{t('report.count', { value: learner.mastered })}</td>
                  <td className="py-3 text-end">{t('report.count', { value: learner.detectedNotCorrected })}</td>
                  <td className="py-3 text-end">{t('report.count', { value: learner.blindSpots })}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </section>
    </main>
  );
};
