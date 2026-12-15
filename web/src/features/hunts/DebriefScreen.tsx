import { useQuery } from '@tanstack/react-query';
import { Link, Navigate } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { ApiError } from '../../api/fetcher';
import type { HuntDebrief, TopicSummary, Turn } from '../../api/generated/bug-hunt';
import { debriefQuery, reportQuery, turnsQuery } from '../../api/queries';
import { useOnline } from '../../lib/useOnline';
import { BugMark } from '../../ui/BugMark';
import { ErrorPanel } from '../../ui/ErrorPanel';
import { MessageText } from '../../ui/MessageText';

/**
 * `/hunts/:huntId/debrief` (frontend guide section 6.2, BR-09): what happened, revealed after resolution. While the
 * hunt is unresolved the server answers HUNT_NOT_RESOLVED and the screen goes back to the hunt.
 */
export const DebriefScreen = ({ huntId }: { huntId: string }) => {
  const { t } = useTranslation();
  const online = useOnline();
  const debrief = useQuery(debriefQuery(huntId));
  const turns = useQuery(turnsQuery(huntId));
  // Names of the topics to practise: they come from the report, which recommends the same ones.
  const report = useQuery(reportQuery());

  if (debrief.error instanceof ApiError && debrief.error.code === 'HUNT_NOT_RESOLVED') {
    return <Navigate to="/hunts/$huntId" params={{ huntId }} replace />;
  }
  if (debrief.isPending || turns.isPending) {
    return (
      <main className="mx-auto w-full max-w-[720px] px-4 py-12" aria-busy="true">
        <p>{t('state.loading')}</p>
      </main>
    );
  }
  if (debrief.isError || turns.isError) {
    const failed = debrief.isError ? debrief : turns;
    return (
      <main className="mx-auto w-full max-w-[720px] px-4 py-12">
        <ErrorPanel error={failed.error} offline={!online} onRetry={() => void failed.refetch()} />
      </main>
    );
  }
  const topics = new Map<string, TopicSummary>();
  (report.data?.misconceptions ?? []).forEach((item) => topics.set(item.topic.id, item.topic));
  return <DebriefView debrief={debrief.data} turns={turns.data} topics={topics} />;
};

const DebriefView = ({
  debrief,
  turns,
  topics,
}: {
  debrief: HuntDebrief;
  turns: Turn[];
  topics: Map<string, TopicSummary>;
}) => {
  const { t, i18n } = useTranslation();
  const m = debrief.misconception;
  const symptoms = new Set(debrief.symptomTurnNumbers);
  const score = debrief.score;
  const practise = debrief.recommendedTopicIds.flatMap((id) => {
    const topic = topics.get(id);
    return topic === undefined ? [] : [topic];
  });

  return (
    <main className="mx-auto w-full max-w-[720px] px-4 py-12">
      <Link
        to="/hunts/$huntId"
        params={{ huntId: debrief.huntId }}
        className="inline-flex min-h-11 items-center gap-2 text-mute"
      >
        <span aria-hidden="true" className="rtl:-scale-x-100">
          ←
        </span>
        {t('debrief.backToHunt')}
      </Link>
      <h1 className="mt-4 font-display text-[28px] font-semibold">{t(`hunt.outcome.${debrief.outcome}`)}</h1>

      <section aria-labelledby="misconception" className="mt-8 rounded-[12px] border border-rule p-6">
        <h2
          id="misconception"
          className="flex items-center gap-3 font-display text-[20px] font-semibold"
          dir="auto"
          lang={m.language}
        >
          <BugMark form="pinned" />
          {m.title}
        </h2>
        <dl className="mt-4 space-y-4" lang={m.language} dir="auto">
          <div>
            <dt className="text-[13px] text-mute">{t('hunt.revealed.wrongBelief')}</dt>
            <dd>{m.wrongBelief}</dd>
          </div>
          <div>
            <dt className="text-[13px] text-mute">{t('hunt.revealed.whyTempting')}</dt>
            <dd>{m.whyTempting}</dd>
          </div>
          <div>
            <dt className="text-[13px] text-mute">{t('hunt.revealed.correctConception')}</dt>
            <dd>{m.correctConception}</dd>
          </div>
        </dl>
      </section>

      <section aria-labelledby="replay" className="mt-12">
        <h2 id="replay" className="font-display text-[20px] font-semibold">
          {t('debrief.conversation')}
        </h2>
        {turns.length === 0 ? (
          <p className="mt-4 text-mute">{t('debrief.noTurns')}</p>
        ) : (
          <ol className="mt-4 space-y-4">
            {turns.map((turn) => (
              <li key={turn.id} className="space-y-2">
                <div className="flex justify-end">
                  <div className="max-w-[85%] rounded-[8px] border border-rule px-4 py-2">
                    <MessageText text={turn.learnerMessage} />
                  </div>
                </div>
                {turn.studentReply !== null && (
                  <div className="flex items-start gap-2">
                    <span className="w-6 shrink-0 pt-2">
                      {symptoms.has(turn.number) && (
                        <>
                          <span className="sr-only">{t('debrief.symptom')}</span>
                          <span aria-hidden="true" className="inline-flex">
                            <BugMark form="pinned" size={20} />
                          </span>
                        </>
                      )}
                    </span>
                    <div className="max-w-[85%] rounded-[8px] bg-wash px-4 py-2">
                      <MessageText text={turn.studentReply.text} lang={turn.studentReply.language} />
                      {debrief.correctionTurnNumber === turn.number && (
                        <p className="mt-1 text-[13px] font-semibold">{t('debrief.fixedHere')}</p>
                      )}
                    </div>
                  </div>
                )}
              </li>
            ))}
          </ol>
        )}
      </section>

      <section aria-labelledby="diagnoses" className="mt-12">
        <h2 id="diagnoses" className="font-display text-[20px] font-semibold">
          {t('debrief.diagnoses')}
        </h2>
        {debrief.diagnoses.length === 0 ? (
          <p className="mt-4 text-mute">{t('debrief.noDiagnoses')}</p>
        ) : (
          <ol className="mt-4 divide-y divide-rule border-y border-rule">
            {debrief.diagnoses.map((diagnosis) => (
              <li key={diagnosis.attemptNumber} className="py-3">
                <p className="text-[13px] text-mute">{t('debrief.attempt', { number: diagnosis.attemptNumber })}</p>
                <MessageText text={diagnosis.statement} />
                <p className="mt-1 flex items-center gap-2 font-semibold">
                  {diagnosis.verdict === 'MATCH' && <BugMark form="pinned" size={20} />}
                  {t(`feedback.${diagnosis.feedbackCode}`)}
                </p>
              </li>
            ))}
          </ol>
        )}
      </section>

      <section aria-labelledby="score" className="mt-12">
        <h2 id="score" className="font-display text-[20px] font-semibold">
          {t('debrief.score')}
        </h2>
        <dl className="mt-4 flex flex-wrap gap-x-6 gap-y-2">
          <Part label={t('debrief.find')} value={score.findPoints} />
          <Part label={t('debrief.fix')} value={score.fixPoints} />
          <Part label={t('debrief.hints')} value={-score.hintPenalty} />
          <Part label={t('debrief.efficiency')} value={score.efficiencyBonus} />
          <Part label={t('debrief.total')} value={score.points} strong />
        </dl>
      </section>

      <section aria-labelledby="practise" className="mt-12">
        <h2 id="practise" className="font-display text-[20px] font-semibold">
          {t('debrief.practise')}
        </h2>
        {practise.length === 0 ? (
          <p className="mt-4 text-mute">{t('debrief.nothingToPractise')}</p>
        ) : (
          <ul className="mt-4 divide-y divide-rule border-y border-rule">
            {practise.map((topic) => (
              <li key={topic.id}>
                <Link
                  to="/hunts/new"
                  search={{ subjectId: topic.subjectId, topicId: topic.id }}
                  className="flex min-h-11 items-center py-3 font-medium hover:bg-wash"
                >
                  {localized(topic.names, i18n.language)}
                </Link>
              </li>
            ))}
          </ul>
        )}
        <Link
          to="/hunts/new"
          className="mt-6 inline-flex min-h-11 items-center rounded-[8px] border border-ink bg-ink px-4 font-medium text-paper hover:opacity-90"
        >
          {t('hunt.playAgain')}
        </Link>
      </section>
    </main>
  );
};

const Part = ({ label, value, strong = false }: { label: string; value: number; strong?: boolean }) => {
  const { t } = useTranslation();
  return (
    <div className={strong ? 'font-semibold' : undefined}>
      <dt className="text-[13px] text-mute">{label}</dt>
      <dd>{t('debrief.points', { points: value })}</dd>
    </div>
  );
};

const localized = (names: { ar: string; fr: string; en: string }, language: string): string =>
  language === 'ar' ? names.ar : language === 'fr' ? names.fr : names.en;
