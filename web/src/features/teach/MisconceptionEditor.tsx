import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Link, useNavigate } from '@tanstack/react-router';
import { useId, useState, type ReactNode, type SyntheticEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { ApiError } from '../../api/fetcher';
import {
  archiveMisconception,
  createMisconception,
  createTrialHunt,
  getGetHuntQueryKey,
  getGetMisconceptionQueryKey,
  getListMyMisconceptionsQueryKey,
  submitMisconception,
  updateMisconception,
  type Difficulty,
  type Language,
  type Misconception,
  type MisconceptionCreate,
  type MisconceptionUpdate,
} from '../../api/generated/bug-hunt';
import { misconceptionQuery, subjectsQuery, topicsQuery } from '../../api/queries';
import { useOnline } from '../../lib/useOnline';
import { Button } from '../../ui/Button';
import { ErrorPanel } from '../../ui/ErrorPanel';
import { localized } from '../../lib/localized';

const DIFFICULTIES: Difficulty[] = ['EASY', 'MEDIUM', 'HARD'];
const LANGUAGES: Language[] = ['ar', 'fr', 'en'];
const MAX_SYMPTOMS = 5;
const LEVELS = [1, 2, 3] as const;
const TAG = /^[a-z0-9-]{1,40}$/;
/** Refusals shown next to the actions (frontend guide section 10); others go to the error panel. */
const INLINE = new Set([
  'MISCONCEPTION_INCOMPLETE',
  'MISCONCEPTION_NOT_EDITABLE',
  'VERSION_MISMATCH',
  'TOPIC_NOT_AVAILABLE',
  'VALIDATION_FAILED',
  'ACTIVE_HUNT_LIMIT_REACHED',
  'DAILY_HUNT_QUOTA_REACHED',
]);

type Form = {
  subjectId: string;
  topicId: string;
  language: Language;
  difficulty: Difficulty;
  title: string;
  wrongBelief: string;
  whyTempting: string;
  correctConception: string;
  symptoms: string[];
  hints: [string, string, string];
  conceptTags: string;
  courseLabel: string;
};

const empty: Form = {
  subjectId: '',
  topicId: '',
  language: 'en',
  difficulty: 'EASY',
  title: '',
  wrongBelief: '',
  whyTempting: '',
  correctConception: '',
  symptoms: [''],
  hints: ['', '', ''],
  conceptTags: '',
  courseLabel: '',
};

const formOf = (m: Misconception): Form => ({
  subjectId: m.topic.subjectId,
  topicId: m.topic.id,
  language: m.language,
  difficulty: m.difficulty,
  title: m.title,
  wrongBelief: m.wrongBelief,
  whyTempting: m.whyTempting ?? '',
  correctConception: m.correctConception ?? '',
  symptoms: m.symptoms.length === 0 ? [''] : [...m.symptoms],
  hints: LEVELS.map((level) => m.hints.find((hint) => hint.level === level)?.text ?? '') as [string, string, string],
  conceptTags: m.conceptTags.join(', '),
  courseLabel: m.source.courseLabel ?? '',
});

const symptomsOf = (form: Form) => form.symptoms.map((s) => s.trim()).filter((s) => s !== '');
const hintsOf = (form: Form) =>
  LEVELS.flatMap((level) => {
    const text = (form.hints[level - 1] ?? '').trim();
    return text === '' ? [] : [{ level, text }];
  });
const tagsOf = (form: Form) =>
  form.conceptTags
    .split(',')
    .map((tag) => tag.trim().toLowerCase())
    .filter((tag) => tag !== '');
const textOrNull = (value: string) => (value.trim() === '' ? null : value.trim());

/** `/teach/misconceptions/new` and `/teach/misconceptions/:id` (frontend guide section 7.1). */
export const MisconceptionEditor = ({ misconceptionId }: { misconceptionId?: string | undefined }) => {
  const { t } = useTranslation();
  const online = useOnline();
  const existing = useQuery({
    ...misconceptionQuery(misconceptionId ?? ''),
    enabled: misconceptionId !== undefined,
  });

  if (misconceptionId === undefined) {
    return <EditorForm initial={empty} online={online} />;
  }
  if (existing.isPending) {
    return (
      <main className="mx-auto w-full max-w-[720px] px-4 py-12" aria-busy="true">
        <p>{t('state.loading')}</p>
      </main>
    );
  }
  if (existing.isError) {
    return (
      <main className="mx-auto w-full max-w-[720px] px-4 py-12">
        <ErrorPanel error={existing.error} offline={!online} onRetry={() => void existing.refetch()} />
      </main>
    );
  }
  // Keyed by version: a newer misconception (saved here or elsewhere) resets the form to what the server holds.
  return (
    <EditorForm
      key={existing.data.version}
      initial={formOf(existing.data)}
      misconception={existing.data}
      online={online}
    />
  );
};

const EditorForm = ({
  initial,
  misconception,
  online,
}: {
  initial: Form;
  misconception?: Misconception;
  online: boolean;
}) => {
  const { t, i18n } = useTranslation();
  const client = useQueryClient();
  const navigate = useNavigate();
  const [form, setForm] = useState<Form>(initial);
  const [problem, setProblem] = useState<{ code: string; fields: string[] } | undefined>(undefined);
  const [failure, setFailure] = useState<unknown>(undefined);
  const [confirmArchive, setConfirmArchive] = useState(false);
  const subjects = useQuery(subjectsQuery);
  const topics = useQuery({ ...topicsQuery(form.subjectId), enabled: form.subjectId !== '' });
  const editable = misconception === undefined || ['DRAFT', 'REJECTED'].includes(misconception.status);
  const set = <K extends keyof Form>(key: K, value: Form[K]) => {
    setForm((current) => ({ ...current, [key]: value }));
  };

  const refused = async (error: unknown) => {
    if (error instanceof ApiError && INLINE.has(error.code)) {
      setFailure(undefined);
      setProblem({ code: error.code, fields: error.fields });
      if (misconception !== undefined && ['VERSION_MISMATCH', 'MISCONCEPTION_NOT_EDITABLE'].includes(error.code)) {
        await client.invalidateQueries({ queryKey: getGetMisconceptionQueryKey(misconception.id) });
      }
    } else {
      setProblem(undefined);
      setFailure(error);
    }
  };
  const saved = async (updated: Misconception) => {
    setProblem(undefined);
    setFailure(undefined);
    client.setQueryData(getGetMisconceptionQueryKey(updated.id), updated);
    await client.invalidateQueries({ queryKey: getListMyMisconceptionsQueryKey().slice(0, 1) });
  };

  const save = useMutation({
    mutationFn: async (key: string): Promise<Misconception> => {
      if (misconception === undefined) {
        const body: MisconceptionCreate = {
          topicId: form.topicId,
          language: form.language,
          difficulty: form.difficulty,
          title: form.title.trim(),
          wrongBelief: form.wrongBelief.trim(),
          symptoms: symptomsOf(form),
          hints: hintsOf(form),
          conceptTags: tagsOf(form),
          courseLabel: textOrNull(form.courseLabel),
        };
        const correct = textOrNull(form.correctConception);
        const tempting = textOrNull(form.whyTempting);
        const response = await createMisconception(
          {
            ...body,
            ...(correct === null ? {} : { correctConception: correct }),
            ...(tempting === null ? {} : { whyTempting: tempting }),
          },
          { headers: { 'Idempotency-Key': key } },
        );
        if (response.status !== 201) {
          throw new ApiError(response.status, 'INTERNAL_ERROR');
        }
        return response.data;
      }
      const patch: MisconceptionUpdate = {
        topicId: form.topicId,
        difficulty: form.difficulty,
        title: form.title.trim(),
        wrongBelief: form.wrongBelief.trim(),
        correctConception: textOrNull(form.correctConception),
        whyTempting: textOrNull(form.whyTempting),
        symptoms: symptomsOf(form),
        hints: hintsOf(form),
        conceptTags: tagsOf(form),
        courseLabel: textOrNull(form.courseLabel),
      };
      const response = await updateMisconception(misconception.id, patch, {
        headers: { 'If-Match': `"${String(misconception.version)}"` },
      });
      if (response.status !== 200) {
        throw new ApiError(response.status, 'INTERNAL_ERROR');
      }
      return response.data;
    },
    onSuccess: async (result) => {
      await saved(result);
      if (misconception === undefined) {
        await navigate({ to: '/teach/misconceptions/$misconceptionId', params: { misconceptionId: result.id } });
      }
    },
    onError: refused,
  });

  const submit = useMutation({
    mutationFn: async (key: string) => {
      if (misconception === undefined) {
        throw new ApiError(404, 'NOT_FOUND');
      }
      const response = await submitMisconception(misconception.id, { headers: { 'Idempotency-Key': key } });
      if (response.status !== 200) {
        throw new ApiError(response.status, 'INTERNAL_ERROR');
      }
      return response.data;
    },
    onSuccess: saved,
    onError: refused,
  });

  const trial = useMutation({
    mutationFn: async (key: string) => {
      if (misconception === undefined) {
        throw new ApiError(404, 'NOT_FOUND');
      }
      const response = await createTrialHunt(
        misconception.id,
        {
          topicId: misconception.topic.id,
          language: misconception.language,
          difficulty: misconception.difficulty,
          codeSwitching: false,
        },
        { headers: { 'Idempotency-Key': key } },
      );
      if (response.status !== 201) {
        throw new ApiError(response.status, 'INTERNAL_ERROR');
      }
      return response.data;
    },
    onSuccess: async (hunt) => {
      client.setQueryData(getGetHuntQueryKey(hunt.id), hunt);
      await navigate({ to: '/hunts/$huntId', params: { huntId: hunt.id } });
    },
    onError: refused,
  });

  const archive = useMutation({
    mutationFn: async () => {
      if (misconception === undefined) {
        throw new ApiError(404, 'NOT_FOUND');
      }
      const response = await archiveMisconception(misconception.id);
      if (response.status !== 204) {
        throw new ApiError(response.status, 'INTERNAL_ERROR');
      }
    },
    onSuccess: async () => {
      await client.invalidateQueries({ queryKey: getListMyMisconceptionsQueryKey().slice(0, 1) });
      await navigate({ to: '/teach' });
    },
    onError: refused,
  });

  const checklist = [
    { key: 'correctConception', done: form.correctConception.trim() !== '' },
    { key: 'whyTempting', done: form.whyTempting.trim() !== '' },
    { key: 'symptoms', done: symptomsOf(form).length > 0 },
    { key: 'hints', done: hintsOf(form).length > 0 },
  ];
  const tagsValid = tagsOf(form).every((tag) => TAG.test(tag));
  const canSave =
    editable &&
    online &&
    form.topicId !== '' &&
    form.title.trim() !== '' &&
    form.wrongBelief.trim() !== '' &&
    tagsValid &&
    !save.isPending;
  const busy = save.isPending || submit.isPending || trial.isPending || archive.isPending;
  const missing = new Set(problem?.code === 'MISCONCEPTION_INCOMPLETE' ? problem.fields : []);

  const onSubmit = (event: SyntheticEvent) => {
    event.preventDefault();
    if (canSave) {
      save.mutate(crypto.randomUUID());
    }
  };

  return (
    <main className="mx-auto w-full max-w-[1120px] px-4 py-12">
      <Link to="/teach" className="inline-flex min-h-11 items-center gap-2 text-mute">
        <span aria-hidden="true" className="rtl:-scale-x-100">
          ←
        </span>
        {t('teach.title')}
      </Link>
      <div className="mt-4 flex flex-wrap items-baseline gap-3">
        <h1 className="font-display text-[28px] font-semibold">
          {misconception === undefined ? t('teach.new') : t('teach.edit')}
        </h1>
        {misconception !== undefined && (
          <span className="font-semibold">{t(`teach.status.${misconception.status}`)}</span>
        )}
      </div>
      {misconception?.rejectionReason != null && (
        <section role="note" className="mt-4 rounded-[12px] border border-ink p-4">
          <p className="font-semibold">
            {t('teach.rejected', { reason: t(`teach.reason.${misconception.rejectionReason}`) })}
          </p>
          {misconception.reviewComment !== null && (
            <p className="mt-1" dir="auto">
              {misconception.reviewComment}
            </p>
          )}
        </section>
      )}

      <div className="mt-8 grid gap-8 lg:grid-cols-[minmax(0,1fr)_280px]">
        <form onSubmit={onSubmit} className="min-w-0 space-y-6">
          <fieldset disabled={!editable || busy} className="space-y-6">
            <Field label={t('newHunt.subject')}>
              {(id) => (
                <select
                  id={id}
                  value={form.subjectId}
                  onChange={(event) => {
                    setForm((current) => ({ ...current, subjectId: event.target.value, topicId: '' }));
                  }}
                  className={INPUT}
                >
                  <option value="">{t('teach.choose')}</option>
                  {subjects.data?.items.map((subject) => (
                    <option key={subject.id} value={subject.id}>
                      {localized(subject.names, i18n.language)}
                    </option>
                  ))}
                </select>
              )}
            </Field>
            <Field label={t('newHunt.topic')}>
              {(id) => (
                <select
                  id={id}
                  value={form.topicId}
                  disabled={form.subjectId === ''}
                  onChange={(event) => {
                    set('topicId', event.target.value);
                  }}
                  className={INPUT}
                >
                  <option value="">{t('teach.choose')}</option>
                  {topics.data?.items.map((topic) => (
                    <option key={topic.id} value={topic.id}>
                      {localized(topic.names, i18n.language)}
                    </option>
                  ))}
                </select>
              )}
            </Field>
            <div className="grid gap-6 sm:grid-cols-2">
              <Field label={t('teach.language')}>
                {(id) => (
                  <select
                    id={id}
                    value={form.language}
                    disabled={misconception !== undefined}
                    onChange={(event) => {
                      set('language', event.target.value as Language);
                    }}
                    className={INPUT}
                  >
                    {LANGUAGES.map((language) => (
                      <option key={language} value={language}>
                        {t(`language.${language}`)}
                      </option>
                    ))}
                  </select>
                )}
              </Field>
              <Field label={t('newHunt.difficulty')}>
                {(id) => (
                  <select
                    id={id}
                    value={form.difficulty}
                    onChange={(event) => {
                      set('difficulty', event.target.value as Difficulty);
                    }}
                    className={INPUT}
                  >
                    {DIFFICULTIES.map((difficulty) => (
                      <option key={difficulty} value={difficulty}>
                        {t(`difficulty.${difficulty}`)}
                      </option>
                    ))}
                  </select>
                )}
              </Field>
            </div>
            <Field label={t('teach.field.title')}>
              {(id) => (
                <input
                  id={id}
                  dir="auto"
                  lang={form.language}
                  maxLength={120}
                  value={form.title}
                  onChange={(event) => {
                    set('title', event.target.value);
                  }}
                  className={INPUT}
                />
              )}
            </Field>
            <Area
              label={t('hunt.revealed.wrongBelief')}
              max={500}
              value={form.wrongBelief}
              lang={form.language}
              onChange={(value) => {
                set('wrongBelief', value);
              }}
            />
            <Area
              label={t('hunt.revealed.whyTempting')}
              max={1000}
              value={form.whyTempting}
              lang={form.language}
              missing={missing.has('whyTempting')}
              onChange={(value) => {
                set('whyTempting', value);
              }}
            />
            <Area
              label={t('hunt.revealed.correctConception')}
              max={1000}
              value={form.correctConception}
              lang={form.language}
              missing={missing.has('correctConception')}
              onChange={(value) => {
                set('correctConception', value);
              }}
            />
            <fieldset aria-invalid={missing.has('symptoms')} className="space-y-2">
              <legend className="font-medium">{t('teach.field.symptoms')}</legend>
              <p className="text-[13px] text-mute">{t('teach.field.symptomsHint')}</p>
              {form.symptoms.map((symptom, index) => (
                <div key={index} className="flex gap-2">
                  <input
                    aria-label={t('teach.field.symptom', { number: index + 1 })}
                    dir="auto"
                    lang={form.language}
                    maxLength={300}
                    value={symptom}
                    onChange={(event) => {
                      set(
                        'symptoms',
                        form.symptoms.map((s, i) => (i === index ? event.target.value : s)),
                      );
                    }}
                    className={INPUT}
                  />
                  {form.symptoms.length > 1 && (
                    <Button
                      aria-label={t('teach.field.removeSymptom', { number: index + 1 })}
                      onClick={() => {
                        set(
                          'symptoms',
                          form.symptoms.filter((_, i) => i !== index),
                        );
                      }}
                    >
                      ×
                    </Button>
                  )}
                </div>
              ))}
              {form.symptoms.length < MAX_SYMPTOMS && (
                <Button
                  onClick={() => {
                    set('symptoms', [...form.symptoms, '']);
                  }}
                >
                  {t('teach.field.addSymptom')}
                </Button>
              )}
            </fieldset>
            <fieldset aria-invalid={missing.has('hints')} className="space-y-2">
              <legend className="font-medium">{t('hunt.hints')}</legend>
              <p className="text-[13px] text-mute">{t('teach.field.hintsHint')}</p>
              {LEVELS.map((level) => (
                <input
                  key={level}
                  aria-label={t('hunt.hintLevel', { level })}
                  placeholder={t('hunt.hintLevel', { level })}
                  dir="auto"
                  lang={form.language}
                  maxLength={300}
                  value={form.hints[level - 1]}
                  onChange={(event) => {
                    const hints = [...form.hints] as [string, string, string];
                    hints[level - 1] = event.target.value;
                    set('hints', hints);
                  }}
                  className={INPUT}
                />
              ))}
            </fieldset>
            <Field label={t('teach.field.tags')} hint={t('teach.field.tagsHint')} invalid={!tagsValid}>
              {(id) => (
                <input
                  id={id}
                  dir="ltr"
                  value={form.conceptTags}
                  onChange={(event) => {
                    set('conceptTags', event.target.value);
                  }}
                  className={INPUT}
                />
              )}
            </Field>
            <Field label={t('teach.field.course')}>
              {(id) => (
                <input
                  id={id}
                  dir="auto"
                  maxLength={120}
                  value={form.courseLabel}
                  onChange={(event) => {
                    set('courseLabel', event.target.value);
                  }}
                  className={INPUT}
                />
              )}
            </Field>
          </fieldset>

          {problem !== undefined && (
            <p role="alert" className="flex items-start gap-2 font-semibold">
              <span aria-hidden="true">!</span>
              {t(`teach.problem.${problem.code}`)}
            </p>
          )}
          {failure !== undefined && (
            <ErrorPanel
              error={failure}
              offline={!online}
              onRetry={() => {
                setFailure(undefined);
              }}
            />
          )}

          <div className="flex flex-wrap gap-2">
            {editable && (
              <Button type="submit" variant={misconception === undefined ? 'primary' : 'outline'} disabled={!canSave}>
                {t('teach.save')}
              </Button>
            )}
            {misconception?.status === 'DRAFT' && (
              <Button
                variant="primary"
                disabled={busy || !online}
                onClick={() => {
                  submit.mutate(crypto.randomUUID());
                }}
              >
                {t('teach.submit')}
              </Button>
            )}
            {misconception !== undefined && (
              <Button
                disabled={busy || !online}
                onClick={() => {
                  trial.mutate(crypto.randomUUID());
                }}
              >
                {t('teach.trial')}
              </Button>
            )}
            {misconception !== undefined && (editable || misconception.status === 'PUBLISHED') && !confirmArchive && (
              <Button
                onClick={() => {
                  setConfirmArchive(true);
                }}
              >
                {editable ? t('teach.delete') : t('teach.archive')}
              </Button>
            )}
          </div>
          {confirmArchive && misconception !== undefined && (
            <div role="group" aria-label={t('teach.archiveQuestion')} className="rounded-[12px] border border-rule p-4">
              <p className="font-semibold">{editable ? t('teach.deleteQuestion') : t('teach.archiveQuestion')}</p>
              <div className="mt-3 flex gap-2">
                <Button
                  variant="primary"
                  disabled={busy || !online}
                  onClick={() => {
                    archive.mutate();
                  }}
                >
                  {editable ? t('teach.delete') : t('teach.archive')}
                </Button>
                <Button
                  onClick={() => {
                    setConfirmArchive(false);
                  }}
                >
                  {t('hunt.cancel')}
                </Button>
              </div>
            </div>
          )}
        </form>

        <aside aria-labelledby="checklist" className="h-fit rounded-[12px] border border-rule p-4">
          <h2 id="checklist" className="font-semibold">
            {t('teach.checklist')}
          </h2>
          <ul className="mt-3 space-y-2">
            {checklist.map((item) => (
              <li key={item.key} className="flex items-center gap-2">
                <span
                  aria-hidden="true"
                  className={`inline-flex size-5 items-center justify-center rounded-full border-2 border-ink text-[13px] ${
                    item.done ? 'bg-ink text-paper' : ''
                  }`}
                >
                  {item.done ? '✓' : ''}
                </span>
                <span className={item.done ? '' : 'font-semibold'}>
                  {t(`teach.check.${item.key}`)}
                  <span className="sr-only"> {item.done ? t('teach.done') : t('teach.missing')}</span>
                </span>
              </li>
            ))}
          </ul>
        </aside>
      </div>
    </main>
  );
};

const INPUT = 'block w-full rounded-[8px] border border-rule bg-paper px-3 py-2 text-ink disabled:opacity-60';

const Field = ({
  label,
  hint,
  invalid = false,
  children,
}: {
  label: string;
  hint?: string;
  invalid?: boolean;
  children: (id: string) => ReactNode;
}) => {
  const id = useId();
  return (
    <div>
      <label htmlFor={id} className="block font-medium">
        {label}
      </label>
      {hint !== undefined && <p className="text-[13px] text-mute">{hint}</p>}
      <div className="mt-1" aria-invalid={invalid}>
        {children(id)}
      </div>
    </div>
  );
};

const Area = ({
  label,
  max,
  value,
  lang,
  missing = false,
  onChange,
}: {
  label: string;
  max: number;
  value: string;
  lang: string;
  missing?: boolean;
  onChange: (value: string) => void;
}) => {
  const id = useId();
  return (
    <div>
      <label htmlFor={id} className="block font-medium">
        {label}
      </label>
      <textarea
        id={id}
        dir="auto"
        lang={lang}
        rows={3}
        maxLength={max}
        value={value}
        aria-invalid={missing}
        onChange={(event) => {
          onChange(event.target.value);
        }}
        className={`mt-1 ${INPUT}`}
      />
    </div>
  );
};
