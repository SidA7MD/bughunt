import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Link, useNavigate } from '@tanstack/react-router';
import { useId, useState, type SyntheticEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { ApiError } from '../../api/fetcher';
import {
  RejectionReason,
  decideMisconceptionReview,
  getListReviewQueueQueryKey,
  type Misconception,
} from '../../api/generated/bug-hunt';
import { reviewMisconceptionQuery } from '../../api/queries';
import { localized } from '../../lib/localized';
import { useOnline } from '../../lib/useOnline';
import { Button } from '../../ui/Button';
import { ErrorPanel } from '../../ui/ErrorPanel';

type Decision = 'APPROVE' | 'REJECT';

const REASONS = Object.values(RejectionReason);
const isReason = (value: string): value is RejectionReason => (REASONS as string[]).includes(value);

/**
 * `/reviews/:id` (frontend guide sections 4.3 and 7.3): the misconception on the left, the decision on the right;
 * stacked on phones. The confirmation line repeats what the decision will do.
 */
export const ReviewScreen = ({ misconceptionId }: { misconceptionId: string }) => {
  const { t } = useTranslation();
  const online = useOnline();
  const misconception = useQuery(reviewMisconceptionQuery(misconceptionId));

  return (
    <main className="mx-auto w-full max-w-[1120px] px-4 py-8">
      <Link to="/reviews" className="inline-flex min-h-11 items-center gap-2 text-mute">
        <span aria-hidden="true" className="rtl:-scale-x-100">
          ←
        </span>
        {t('admin.reviews.title')}
      </Link>
      {misconception.isPending && (
        <p className="mt-8" aria-busy="true">
          {t('state.loading')}
        </p>
      )}
      {misconception.isError && (
        <div className="mt-8">
          <ErrorPanel error={misconception.error} offline={!online} onRetry={() => void misconception.refetch()} />
        </div>
      )}
      {misconception.isSuccess && (
        <div className="mt-4 grid gap-8 lg:grid-cols-[minmax(0,1fr)_360px]">
          <Content misconception={misconception.data} />
          {misconception.data.status === 'IN_REVIEW' ? (
            <DecisionForm misconception={misconception.data} />
          ) : (
            <p className="font-medium">
              {t('admin.review.status', { status: t(`teach.status.${misconception.data.status}`) })}
            </p>
          )}
        </div>
      )}
    </main>
  );
};

const Section = ({ title, children }: { title: string; children: React.ReactNode }) => (
  <section className="mt-6">
    <h2 className="font-semibold">{title}</h2>
    <div className="mt-1">{children}</div>
  </section>
);

/** Everything the review checks (docs/modules/misconceptions.md section 3), as text, never as HTML. */
const Content = ({ misconception: m }: { misconception: Misconception }) => {
  const { t, i18n } = useTranslation();
  return (
    <article lang={m.language}>
      <h1 className="font-display text-[28px] font-semibold" dir="auto">
        {m.title}
      </h1>
      <p className="mt-2 text-mute" lang={i18n.language}>
        {localized(m.topic.names, i18n.language)} · {t(`language.${m.language}`)} · {t(`difficulty.${m.difficulty}`)}
      </p>
      <Section title={t('admin.review.wrongBelief')}>
        <p dir="auto">{m.wrongBelief}</p>
      </Section>
      <Section title={t('admin.review.correctConception')}>
        <p dir="auto">{m.correctConception ?? '-'}</p>
      </Section>
      <Section title={t('admin.review.whyTempting')}>
        <p dir="auto">{m.whyTempting ?? '-'}</p>
      </Section>
      <Section title={t('admin.review.symptoms')}>
        <ul className="list-disc ps-5">
          {m.symptoms.map((symptom) => (
            <li key={symptom} dir="auto">
              {symptom}
            </li>
          ))}
        </ul>
      </Section>
      <Section title={t('admin.review.hints')}>
        <ul>
          {m.hints.map((hint) => (
            <li key={hint.level} className="mt-1">
              <span className="font-medium" lang={i18n.language}>
                {t('admin.review.hint', { level: hint.level })}
              </span>{' '}
              <span dir="auto">{hint.text}</span>
            </li>
          ))}
        </ul>
      </Section>
      <Section title={t('admin.review.source')}>
        <p dir="auto">{m.source.kind === 'CURATED' ? t('admin.review.curated') : (m.source.courseLabel ?? '-')}</p>
      </Section>
      {m.conceptTags.length > 0 && (
        <Section title={t('admin.review.tags')}>
          <p dir="ltr" className="font-mono text-[14px]">
            {m.conceptTags.join(', ')}
          </p>
        </Section>
      )}
    </article>
  );
};

const DecisionForm = ({ misconception }: { misconception: Misconception }) => {
  const { t } = useTranslation();
  const online = useOnline();
  const client = useQueryClient();
  const navigate = useNavigate();
  const reasonId = useId();
  const commentId = useId();
  const [decision, setDecision] = useState<Decision>('APPROVE');
  const [reason, setReason] = useState<RejectionReason | ''>('');
  const [comment, setComment] = useState('');
  const decide = useMutation({
    mutationFn: async (key: string) => {
      const response = await decideMisconceptionReview(
        misconception.id,
        {
          decision,
          rejectionReason: decision === 'REJECT' && reason !== '' ? reason : null,
          comment: comment.trim() === '' ? null : comment.trim(),
        },
        { headers: { 'Idempotency-Key': key } },
      );
      if (response.status !== 200) {
        throw new ApiError(response.status, 'INTERNAL_ERROR');
      }
      return response.data;
    },
    onSuccess: async () => {
      await client.invalidateQueries({ queryKey: getListReviewQueueQueryKey().slice(0, 1) });
      await navigate({ to: '/reviews' });
    },
  });
  const ready = decision === 'APPROVE' || reason !== '';
  const submit = (event: SyntheticEvent) => {
    event.preventDefault();
    if (ready && online && !decide.isPending) {
      // The key is made on the tap and reused for retries of this one decision (frontend guide section 8.2).
      decide.mutate(crypto.randomUUID());
    }
  };

  return (
    <form onSubmit={submit} className="self-start rounded-[12px] border border-rule p-6">
      <fieldset>
        <legend className="font-semibold">{t('admin.review.decision')}</legend>
        {(['APPROVE', 'REJECT'] as const).map((value) => (
          <label key={value} className="mt-2 flex min-h-11 items-center gap-3">
            <input
              type="radio"
              name="decision"
              value={value}
              checked={decision === value}
              onChange={() => {
                setDecision(value);
              }}
              className="size-5"
            />
            {value === 'APPROVE' ? t('admin.review.approve') : t('admin.review.reject')}
          </label>
        ))}
      </fieldset>
      {decision === 'REJECT' && (
        <div className="mt-4">
          <label htmlFor={reasonId} className="block font-medium">
            {t('admin.review.rejectionReason')}
          </label>
          <select
            id={reasonId}
            required
            value={reason}
            onChange={(event) => {
              setReason(isReason(event.target.value) ? event.target.value : '');
            }}
            className="mt-1 block min-h-11 w-full rounded-[8px] border border-rule bg-paper px-3 text-ink"
          >
            <option value="">{t('admin.review.chooseReason')}</option>
            {REASONS.map((value) => (
              <option key={value} value={value}>
                {t(`teach.reason.${value}`)}
              </option>
            ))}
          </select>
        </div>
      )}
      <div className="mt-4">
        <label htmlFor={commentId} className="block font-medium">
          {t('admin.review.comment')}
        </label>
        <textarea
          id={commentId}
          dir="auto"
          rows={3}
          maxLength={500}
          value={comment}
          onChange={(event) => {
            setComment(event.target.value);
          }}
          className="mt-1 block w-full rounded-[8px] border border-rule bg-paper px-3 py-2 text-ink"
        />
      </div>
      {ready && (
        <p className="mt-4 font-medium" aria-live="polite">
          {decision === 'APPROVE'
            ? t('admin.review.confirmApprove', { title: misconception.title })
            : t('admin.review.confirmReject', {
                title: misconception.title,
                reason: reason === '' ? '' : t(`teach.reason.${reason}`),
              })}
        </p>
      )}
      <Button type="submit" variant="primary" className="mt-4" disabled={!ready || !online || decide.isPending}>
        {t('admin.review.submit')}
      </Button>
      {decide.isError && (
        <div className="mt-4">
          <ErrorPanel
            error={decide.error}
            offline={!online}
            onRetry={() => {
              decide.reset();
            }}
          />
        </div>
      )}
    </form>
  );
};
