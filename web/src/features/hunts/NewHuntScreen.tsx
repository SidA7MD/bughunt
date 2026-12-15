import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useNavigate } from '@tanstack/react-router';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ApiError } from '../../api/fetcher';
import {
  createHunt,
  getGetHuntQueryKey,
  type Difficulty,
  type Language,
  type Topic,
} from '../../api/generated/bug-hunt';
import { subjectsQuery, topicsQuery } from '../../api/queries';
import { useOnline } from '../../lib/useOnline';
import { Button } from '../../ui/Button';
import { ErrorPanel } from '../../ui/ErrorPanel';

type Choice = { subjectId?: string; topic?: Topic; difficulty?: Difficulty; language?: Language };

/**
 * `/hunts/new` (frontend guide section 6.1): subject, topic, difficulty and language on one page. Only difficulties
 * and languages with a published misconception are offered. The idempotency key is created on the tap.
 *
 * "Practise this topic" (report, debrief) opens it with the subject and topic already chosen.
 */
export const NewHuntScreen = ({
  subjectId,
  topicId,
}: { subjectId?: string | undefined; topicId?: string | undefined } = {}) => {
  const { t, i18n } = useTranslation();
  const online = useOnline();
  const navigate = useNavigate();
  const client = useQueryClient();
  const [picked, setPicked] = useState<Choice>(subjectId === undefined ? {} : { subjectId });
  // The topic asked for in the address, until the learner picks something themselves.
  const [preselect, setPreselect] = useState(topicId);
  const [codeSwitching, setCodeSwitching] = useState(false);
  const subjects = useQuery(subjectsQuery);
  const topics = useQuery({
    ...topicsQuery(picked.subjectId ?? ''),
    enabled: picked.subjectId !== undefined,
  });
  const playable = (topics.data?.items ?? []).filter((topic) => topic.availableDifficulties.length > 0);
  const preselected =
    preselect === undefined || picked.topic !== undefined
      ? undefined
      : playable.find((topic) => topic.id === preselect);
  const choice: Choice = preselected === undefined ? picked : { ...picked, topic: preselected };
  const setChoice = (next: Choice) => {
    setPreselect(undefined);
    setPicked(next);
  };

  const start = useMutation({
    mutationFn: async ({ key, topic, difficulty, language }: Required<Omit<Choice, 'subjectId'>> & { key: string }) => {
      const response = await createHunt(
        { topicId: topic.id, language, difficulty, codeSwitching },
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
  });

  const ready = choice.topic !== undefined && choice.difficulty !== undefined && choice.language !== undefined;

  return (
    <main className="mx-auto w-full max-w-[720px] px-4 py-12">
      <h1 className="font-display text-[28px] font-semibold">{t('newHunt.title')}</h1>

      <Step title={t('newHunt.subject')}>
        {subjects.isPending && <p aria-busy="true">{t('state.loading')}</p>}
        {subjects.isError && (
          <ErrorPanel error={subjects.error} offline={!online} onRetry={() => void subjects.refetch()} />
        )}
        {subjects.data?.items.map((subject) => (
          <Option
            key={subject.id}
            selected={choice.subjectId === subject.id}
            onSelect={() => {
              setChoice({ subjectId: subject.id });
            }}
          >
            {localized(subject.names, i18n.language)}
          </Option>
        ))}
      </Step>

      {choice.subjectId !== undefined && (
        <Step title={t('newHunt.topic')}>
          {topics.isPending && <p aria-busy="true">{t('state.loading')}</p>}
          {topics.isError && (
            <ErrorPanel error={topics.error} offline={!online} onRetry={() => void topics.refetch()} />
          )}
          {topics.isSuccess && playable.length === 0 && <p className="text-mute">{t('newHunt.noTopic')}</p>}
          {playable.map((topic) => (
            <Option
              key={topic.id}
              selected={choice.topic?.id === topic.id}
              onSelect={() => {
                if (choice.subjectId !== undefined) {
                  setChoice({ subjectId: choice.subjectId, topic });
                }
              }}
            >
              {localized(topic.names, i18n.language)}
            </Option>
          ))}
        </Step>
      )}

      {choice.topic !== undefined && (
        <Step title={t('newHunt.difficulty')}>
          {choice.topic.availableDifficulties.map((difficulty) => (
            <Option
              key={difficulty}
              selected={choice.difficulty === difficulty}
              onSelect={() => {
                setChoice({ ...choice, difficulty });
              }}
            >
              <span className="block font-semibold">{t(`difficulty.${difficulty}`)}</span>
              <span className="block text-[13px] text-mute">{t(`difficulty.${difficulty}_HINT`)}</span>
            </Option>
          ))}
        </Step>
      )}

      {choice.topic !== undefined && (
        <Step title={t('newHunt.language')}>
          {choice.topic.availableLanguages.map((language) => (
            <Option
              key={language}
              selected={choice.language === language}
              onSelect={() => {
                setChoice({ ...choice, language });
              }}
            >
              <span lang={language}>{t(`language.${language}`)}</span>
            </Option>
          ))}
          <label className="mt-2 flex min-h-11 w-full items-center gap-3">
            <input
              type="checkbox"
              className="size-5"
              checked={codeSwitching}
              onChange={(event) => {
                setCodeSwitching(event.target.checked);
              }}
            />
            {t('newHunt.codeSwitching')}
          </label>
        </Step>
      )}

      {start.isError && (
        <div className="mt-8">
          <ErrorPanel
            error={start.error}
            offline={!online}
            onRetry={() => {
              start.reset();
            }}
          />
        </div>
      )}

      <Button
        variant="primary"
        className="mt-10"
        disabled={!ready || !online || start.isPending}
        onClick={() => {
          if (choice.topic && choice.difficulty && choice.language) {
            start.mutate({
              key: crypto.randomUUID(),
              topic: choice.topic,
              difficulty: choice.difficulty,
              language: choice.language,
            });
          }
        }}
      >
        {online ? t('newHunt.start') : t('state.offlineShort')}
      </Button>
    </main>
  );
};

const localized = (names: { ar: string; fr: string; en: string }, language: string): string =>
  language === 'ar' ? names.ar : language === 'fr' ? names.fr : names.en;

const Step = ({ title, children }: { title: string; children: React.ReactNode }) => (
  <section className="mt-10">
    <h2 className="font-display text-[20px] font-semibold">{title}</h2>
    <div role="radiogroup" aria-label={title} className="mt-3 flex flex-wrap gap-2">
      {children}
    </div>
  </section>
);

/** A large choice; the selected one is bold on a filled background, never a coloured line (AGENTS.md section 7). */
const Option = ({
  selected,
  onSelect,
  children,
}: {
  selected: boolean;
  onSelect: () => void;
  children: React.ReactNode;
}) => (
  <button
    type="button"
    role="radio"
    aria-checked={selected}
    onClick={onSelect}
    className={`min-h-11 rounded-[8px] border border-rule px-4 py-2 text-start ${
      selected ? 'bg-wash font-semibold' : 'font-medium hover:bg-wash'
    }`}
  >
    {children}
  </button>
);
