import { useMutation, useQuery, useQueryClient, type QueryClient } from '@tanstack/react-query';
import { Link } from '@tanstack/react-router';
import { useEffect, useId, useRef, useState, type KeyboardEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { ApiError } from '../../api/fetcher';
import {
  abandonHunt,
  createDiagnosis,
  createHint,
  createTurn,
  flagTurn,
  getDiagnosis,
  getGetHuntQueryKey,
  getListTurnsQueryKey,
  TurnFlagReason,
  type Diagnosis,
  type Hunt,
  type Turn,
} from '../../api/generated/bug-hunt';
import { huntQuery, turnsQuery } from '../../api/queries';
import { useOnline } from '../../lib/useOnline';
import { diagnosisKey } from '../../realtime/invalidation';
import { BugMark } from '../../ui/BugMark';
import { Button } from '../../ui/Button';
import { ErrorPanel } from '../../ui/ErrorPanel';
import { MessageText } from '../../ui/MessageText';

/** Codes shown in place, next to what caused them (frontend guide section 10); others go to the error panel. */
const INLINE = new Set([
  'HUNT_VERSION_MISMATCH',
  'HUNT_NOT_ACTIVE',
  'HUNT_BUSY',
  'MESSAGE_REJECTED',
  'DAILY_TURN_QUOTA_REACHED',
  'SERVICE_UNAVAILABLE',
  'DIAGNOSIS_ALREADY_MATCHED',
  'HINT_LIMIT_REACHED',
  'VALIDATION_FAILED',
]);
const POLL_AFTER_MS = 3000;
const POLL_EVERY_MS = 1000;
const POLL_MAX = 30;

/** `/hunts/:huntId` (frontend guide section 5). Buttons come only from `hunt.allowedActions`. */
export const HuntScreen = ({ huntId }: { huntId: string }) => {
  const { t } = useTranslation();
  const online = useOnline();
  const hunt = useQuery(huntQuery(huntId));
  const turns = useQuery(turnsQuery(huntId));

  if (hunt.isPending || turns.isPending) {
    return (
      <main className="mx-auto w-full max-w-[720px] px-4 py-12" aria-busy="true">
        <p>{t('state.loading')}</p>
      </main>
    );
  }
  if (hunt.isError || turns.isError) {
    const failed = hunt.isError ? hunt : turns;
    return (
      <main className="mx-auto w-full max-w-[720px] px-4 py-12">
        <ErrorPanel error={failed.error} offline={!online} onRetry={() => void failed.refetch()} />
      </main>
    );
  }
  return <HuntView hunt={hunt.data} turns={turns.data} online={online} />;
};

const HuntView = ({ hunt, turns, online }: { hunt: Hunt; turns: Turn[]; online: boolean }) => {
  const { t, i18n } = useTranslation();
  const client = useQueryClient();
  const composerId = useId();
  const [text, setText] = useState('');
  const [problem, setProblem] = useState<string | undefined>(undefined);
  const [failure, setFailure] = useState<unknown>(undefined);
  const [diagnoses, setDiagnoses] = useState<string[]>([]);
  const [sheetOpen, setSheetOpen] = useState(false);
  const [confirmGiveUp, setConfirmGiveUp] = useState(false);
  const silent = usePendingPoll(client, hunt);
  const allowed = new Set(hunt.allowedActions);
  const resolved = !['ACTIVE', 'CORRECTING'].includes(hunt.status);
  const aha = hunt.status === 'SOLVED';

  const pendingDiagnosis = hunt.pendingDiagnosisId;
  const shownDiagnoses =
    pendingDiagnosis !== null && !diagnoses.includes(pendingDiagnosis) ? [...diagnoses, pendingDiagnosis] : diagnoses;

  const refused = async (error: unknown) => {
    if (error instanceof ApiError && INLINE.has(error.code)) {
      setProblem(error.code);
      setFailure(undefined);
      if (['HUNT_VERSION_MISMATCH', 'HUNT_NOT_ACTIVE', 'HUNT_BUSY', 'HINT_LIMIT_REACHED'].includes(error.code)) {
        await client.invalidateQueries({ queryKey: getGetHuntQueryKey(hunt.id) });
        await client.invalidateQueries({ queryKey: getListTurnsQueryKey(hunt.id) });
      }
    } else {
      setProblem(undefined);
      setFailure(error);
    }
  };

  const send = useMutation({
    mutationFn: async ({ key, message }: { key: string; message: string }) => {
      const response = await createTurn(
        hunt.id,
        { huntVersion: hunt.version, message },
        { headers: { 'Idempotency-Key': key } },
      );
      if (response.status !== 202) {
        throw new ApiError(response.status, 'INTERNAL_ERROR');
      }
      return response.data;
    },
    onSuccess: (turn) => {
      setText('');
      setProblem(undefined);
      setFailure(undefined);
      // The one optimistic edit allowed on a hunt (frontend guide section 8.3): it is now waiting for this turn.
      client.setQueryData(getGetHuntQueryKey(hunt.id), {
        ...hunt,
        pendingTurnId: turn.id,
        allowedActions: whilePending(hunt),
      });
      client.setQueryData<Turn[]>(getListTurnsQueryKey(hunt.id), (old) => [...(old ?? []), turn]);
    },
    onError: refused,
  });

  const giveUp = useMutation({
    mutationFn: async (key: string) => {
      const response = await abandonHunt(
        hunt.id,
        { huntVersion: hunt.version },
        { headers: { 'Idempotency-Key': key } },
      );
      if (response.status !== 200) {
        throw new ApiError(response.status, 'INTERNAL_ERROR');
      }
      return response.data;
    },
    onSuccess: async (revealed) => {
      setConfirmGiveUp(false);
      client.setQueryData(getGetHuntQueryKey(hunt.id), revealed);
      await client.invalidateQueries({ queryKey: getListTurnsQueryKey(hunt.id) });
    },
    onError: refused,
  });

  const hint = useMutation({
    mutationFn: async (key: string) => {
      const response = await createHint(
        hunt.id,
        { huntVersion: hunt.version },
        { headers: { 'Idempotency-Key': key } },
      );
      if (response.status !== 201) {
        throw new ApiError(response.status, 'INTERNAL_ERROR');
      }
      return response.data;
    },
    onSuccess: async () => {
      setProblem(undefined);
      setFailure(undefined);
      // The hint is read back in the hunt, whose version it changed.
      await client.invalidateQueries({ queryKey: getGetHuntQueryKey(hunt.id) });
    },
    onError: refused,
  });

  // The cost is known once a hint was taken: every hint of a hunt costs the same (S-06 fixed at creation).
  const hintCost = hunt.hints[0]?.pointsCost;

  const submit = (message: string) => {
    const trimmed = message.trim();
    if (trimmed !== '' && allowed.has('SEND_TURN') && online && !send.isPending) {
      send.mutate({ key: crypto.randomUUID(), message: trimmed });
    }
  };

  const onKeyDown = (event: KeyboardEvent<HTMLTextAreaElement>) => {
    if (event.key === 'Enter' && !event.shiftKey) {
      event.preventDefault();
      submit(text);
    }
  };

  const status = statusKey(hunt, problem, silent);

  return (
    <main className="mx-auto flex min-h-[calc(100dvh-57px)] w-full max-w-[720px] flex-col px-4">
      <header className="flex items-center gap-3 border-b border-rule py-3">
        <Link to="/" aria-label={t('hunt.back')} className="flex min-h-11 min-w-11 items-center justify-center">
          <span aria-hidden="true" className="rtl:-scale-x-100">
            ←
          </span>
        </Link>
        <div className="min-w-0 flex-1">
          <p className="truncate font-semibold">{localized(hunt.topic.names, i18n.language)}</p>
          <p className="truncate text-[13px] text-mute" dir="auto">
            {hunt.student.displayName}
          </p>
        </div>
        <BugMark form={aha ? 'released' : hunt.status === 'ACTIVE' ? 'hidden' : 'pinned'} />
        <dl className="flex gap-3 text-[13px] text-mute">
          <div>
            <dt className="sr-only">{t('hunt.turnsLeftLabel')}</dt>
            <dd>{t('hunt.turnsLeft', { count: hunt.turnLimit - hunt.turnCount })}</dd>
          </div>
          <div>
            <dt className="sr-only">{t('hunt.attemptsLeftLabel')}</dt>
            <dd>{t('hunt.attemptsLeft', { count: hunt.diagnosisAttemptLimit - hunt.diagnosisAttemptsUsed })}</dd>
          </div>
        </dl>
      </header>

      <div role="log" aria-live="polite" aria-label={t('hunt.conversation')} className="flex-1 py-6">
        <ol className="space-y-4">
          {turns.length === 0 && <li className="text-mute">{t('hunt.empty', { name: hunt.student.displayName })}</li>}
          {turns.map((turn) => (
            <TurnItem
              key={turn.id}
              turn={turn}
              hunt={hunt}
              online={online}
              onResend={
                allowed.has('SEND_TURN')
                  ? () => {
                      submit(turn.learnerMessage);
                    }
                  : undefined
              }
            />
          ))}
          {shownDiagnoses.map((id) => (
            <DiagnosisCard
              key={id}
              huntId={hunt.id}
              diagnosisId={id}
              attemptsLeft={hunt.diagnosisAttemptLimit - hunt.diagnosisAttemptsUsed}
            />
          ))}
        </ol>
      </div>

      <p role="status" className="py-2 font-medium">
        {t(status, { name: hunt.student.displayName })}
      </p>

      {failure !== undefined && (
        <ErrorPanel
          error={failure}
          offline={!online}
          onRetry={() => {
            setFailure(undefined);
          }}
        />
      )}

      {resolved ? (
        <Revealed hunt={hunt} />
      ) : (
        <div className="sticky bottom-0 space-y-3 border-t border-rule bg-paper py-3">
          {hunt.hints.length > 0 && (
            <ol aria-label={t('hunt.hints')} className="space-y-2">
              {hunt.hints.map((revealed) => (
                <li key={revealed.id} className="rounded-[8px] border border-rule px-3 py-2">
                  <p className="text-[13px] text-mute">{t('hunt.hintLevel', { level: revealed.level })}</p>
                  <p dir="auto" lang={revealed.language}>
                    {revealed.text}
                  </p>
                </li>
              ))}
            </ol>
          )}
          <label htmlFor={composerId} className="sr-only">
            {t('hunt.composer')}
          </label>
          <div className="flex items-end gap-2">
            <textarea
              id={composerId}
              dir="auto"
              lang={hunt.language}
              rows={2}
              maxLength={2000}
              value={text}
              disabled={!allowed.has('SEND_TURN')}
              placeholder={t('hunt.composerPlaceholder')}
              onChange={(event) => {
                setText(event.target.value);
              }}
              onKeyDown={onKeyDown}
              className="block min-h-11 w-full resize-none rounded-[8px] border border-rule bg-paper px-3 py-2 text-[17px] text-ink disabled:opacity-60"
            />
            <Button
              variant={hunt.status === 'CORRECTING' ? 'primary' : 'outline'}
              disabled={!allowed.has('SEND_TURN') || !online || send.isPending || text.trim() === ''}
              onClick={() => {
                submit(text);
              }}
            >
              {online ? t('hunt.action.send') : t('state.offlineShort')}
            </Button>
          </div>
          <div className="flex flex-wrap gap-2">
            {allowed.has('SUBMIT_DIAGNOSIS') && (
              <Button
                variant="primary"
                onClick={() => {
                  setSheetOpen(true);
                }}
              >
                {t('hunt.action.diagnose')}
              </Button>
            )}
            {allowed.has('REQUEST_HINT') && (
              <Button
                disabled={hint.isPending || !online}
                onClick={() => {
                  hint.mutate(crypto.randomUUID());
                }}
              >
                {hintCost === undefined ? t('hunt.action.hintCosts') : t('hunt.action.hintCost', { points: hintCost })}
              </Button>
            )}
            {allowed.has('ABANDON') && !confirmGiveUp && (
              <Button
                onClick={() => {
                  setConfirmGiveUp(true);
                }}
              >
                {t('hunt.action.giveUp')}
              </Button>
            )}
          </div>
          {confirmGiveUp && (
            <div role="group" aria-label={t('hunt.giveUpQuestion')} className="rounded-[12px] border border-rule p-4">
              <p className="font-semibold">{t('hunt.giveUpQuestion')}</p>
              <div className="mt-3 flex gap-2">
                <Button
                  variant="primary"
                  disabled={giveUp.isPending || !online}
                  onClick={() => {
                    giveUp.mutate(crypto.randomUUID());
                  }}
                >
                  {t('hunt.reveal')}
                </Button>
                <Button
                  onClick={() => {
                    setConfirmGiveUp(false);
                  }}
                >
                  {t('hunt.keepTeaching')}
                </Button>
              </div>
            </div>
          )}
        </div>
      )}

      {sheetOpen && (
        <DiagnosisSheet
          hunt={hunt}
          online={online}
          onClose={() => {
            setSheetOpen(false);
          }}
          onAccepted={(diagnosis) => {
            setSheetOpen(false);
            setProblem(undefined);
            setDiagnoses((list) => [...list, diagnosis.id]);
            client.setQueryData(getGetHuntQueryKey(hunt.id), {
              ...hunt,
              pendingDiagnosisId: diagnosis.id,
              allowedActions: whilePending(hunt),
            });
            client.setQueryData(diagnosisKey(hunt.id, diagnosis.id), diagnosis);
          }}
          onRefused={refused}
        />
      )}
    </main>
  );
};

/** While a turn or diagnosis is pending, only hints and abandonment stay open (docs/modules/hunts.md section 3). */
const whilePending = (hunt: Hunt): Hunt['allowedActions'] =>
  hunt.allowedActions.filter((action) => action === 'REQUEST_HINT' || action === 'ABANDON');

/** The status line (frontend guide section 5.3), or the inline reason the last action was refused. */
const statusKey = (hunt: Hunt, problem: string | undefined, silent: boolean): string => {
  if (problem !== undefined) {
    return `hunt.problem.${problem}`;
  }
  if (silent) {
    return 'hunt.status.silent';
  }
  switch (hunt.status) {
    case 'SOLVED':
      return 'hunt.status.solved';
    case 'REVEALED':
      return 'hunt.status.revealed';
    case 'EXPIRED':
      return 'hunt.status.expired';
    case 'CORRECTING':
      return hunt.pendingTurnId !== null ? 'hunt.status.thinking' : 'hunt.status.correcting';
    default:
      return hunt.pendingTurnId !== null
        ? 'hunt.status.thinking'
        : hunt.pendingDiagnosisId !== null
          ? 'hunt.status.judging'
          : 'hunt.status.active';
  }
};

/**
 * Fallback when no signal arrives (frontend guide section 5.7): after 3 seconds, reload every second, 30 times at
 * most. Returns true when the student stayed silent after all of them.
 */
const usePendingPoll = (client: QueryClient, hunt: Hunt): boolean => {
  const pending = hunt.pendingTurnId ?? hunt.pendingDiagnosisId;
  // The pending item the student stayed silent on: a new turn or diagnosis is never reported silent.
  const [silentOn, setSilentOn] = useState<string | null>(null);
  useEffect(() => {
    if (pending === null) {
      return undefined;
    }
    let polls = 0;
    let interval: ReturnType<typeof setInterval> | undefined;
    const start = setTimeout(() => {
      interval = setInterval(() => {
        polls += 1;
        void client.invalidateQueries({ queryKey: getGetHuntQueryKey(hunt.id) });
        void client.invalidateQueries({ queryKey: getListTurnsQueryKey(hunt.id) });
        void client.invalidateQueries({ queryKey: diagnosisKey(hunt.id) });
        if (polls >= POLL_MAX) {
          clearInterval(interval);
          setSilentOn(pending);
        }
      }, POLL_EVERY_MS);
    }, POLL_AFTER_MS);
    return () => {
      clearTimeout(start);
      if (interval !== undefined) {
        clearInterval(interval);
      }
    };
  }, [client, hunt.id, pending]);
  return pending !== null && silentOn === pending;
};

const TurnItem = ({
  turn,
  hunt,
  online,
  onResend,
}: {
  turn: Turn;
  hunt: Hunt;
  online: boolean;
  onResend: (() => void) | undefined;
}) => {
  const { t } = useTranslation();
  const reply = turn.studentReply;
  return (
    <>
      <li className="flex justify-end">
        <div className="max-w-[85%] rounded-[8px] border border-rule px-4 py-2 text-[17px]">
          <MessageText text={turn.learnerMessage} lang={hunt.language} />
          {turn.status === 'FAILED' && (
            <p className="mt-2 flex flex-wrap items-center gap-2 text-[13px] font-semibold">
              <span aria-hidden="true">!</span>
              {t(turn.failureCode === 'REPLY_BLOCKED' ? 'hunt.turnBlocked' : 'hunt.turnFailed')}
              {onResend !== undefined && (
                <Button className="min-h-8 px-2 py-0 text-[13px]" onClick={onResend}>
                  {t('hunt.sendAgain')}
                </Button>
              )}
            </p>
          )}
        </div>
      </li>
      {turn.status === 'PENDING' && (
        <li className="flex justify-start" aria-hidden="true">
          <div className="rounded-[8px] bg-wash px-4 py-2 text-mute">…</div>
        </li>
      )}
      {reply !== null && (
        <li className="flex justify-start">
          <div className="max-w-[85%] rounded-[8px] bg-wash px-4 py-2 text-[17px]">
            <p className="sr-only">{hunt.student.displayName}</p>
            <MessageText text={reply.text} lang={reply.language} />
            {reply.reaction !== 'NEUTRAL' && (
              <p className={`mt-1 text-[13px] ${reply.reaction === 'AHA' ? 'font-semibold' : 'text-mute'}`}>
                {t(`reaction.${reply.reaction}`)}
              </p>
            )}
            <FlagReply huntId={hunt.id} turnId={turn.id} online={online} />
          </div>
        </li>
      )}
    </>
  );
};

/** A diagnosis and, once judged, its translated feedback (frontend guide section 5.4). Red only for a MATCH. */
const DiagnosisCard = ({
  huntId,
  diagnosisId,
  attemptsLeft,
}: {
  huntId: string;
  diagnosisId: string;
  attemptsLeft: number;
}) => {
  const { t } = useTranslation();
  const diagnosis = useQuery({
    queryKey: diagnosisKey(huntId, diagnosisId),
    queryFn: async ({ signal }): Promise<Diagnosis> => {
      const response = await getDiagnosis(huntId, diagnosisId, { signal });
      if (response.status !== 200) {
        throw new ApiError(response.status, 'INTERNAL_ERROR');
      }
      return response.data;
    },
    staleTime: 0,
  });
  const data = diagnosis.data;
  if (data === undefined) {
    return null;
  }
  const match = data.verdict === 'MATCH';
  return (
    <li className="rounded-[12px] border border-rule p-4">
      <p className="text-[13px] text-mute">{t('hunt.yourDiagnosis')}</p>
      <MessageText text={data.statement} />
      <p className="mt-2 flex items-center gap-2 font-semibold">
        {match && <BugMark form="pinned" size={20} />}
        {data.status === 'PENDING' && t('hunt.status.judging')}
        {data.status === 'FAILED' && t('hunt.diagnosisFailed')}
        {data.feedbackCode !== null && t(`feedback.${data.feedbackCode}`)}
      </p>
      {data.status === 'EVALUATED' && !match && (
        <p className="text-[13px] text-mute">{t('hunt.attemptsLeft', { count: attemptsLeft })}</p>
      )}
    </li>
  );
};

/** The diagnosis sheet: focus on open, Esc closes and gives focus back (frontend guide sections 5.4 and 11). */
const DiagnosisSheet = ({
  hunt,
  online,
  onClose,
  onAccepted,
  onRefused,
}: {
  hunt: Hunt;
  online: boolean;
  onClose: () => void;
  onAccepted: (diagnosis: Diagnosis) => void;
  onRefused: (error: unknown) => Promise<void>;
}) => {
  const { t } = useTranslation();
  const titleId = useId();
  const fieldId = useId();
  const [statement, setStatement] = useState('');
  const opener = useRef<Element | null>(null);
  const field = useRef<HTMLTextAreaElement>(null);
  useEffect(() => {
    opener.current = document.activeElement;
    field.current?.focus();
    const close = (event: globalThis.KeyboardEvent) => {
      if (event.key === 'Escape') {
        onClose();
      }
    };
    document.addEventListener('keydown', close);
    return () => {
      document.removeEventListener('keydown', close);
      if (opener.current instanceof HTMLElement) {
        opener.current.focus();
      }
    };
  }, [onClose]);

  const submit = useMutation({
    mutationFn: async (key: string) => {
      const response = await createDiagnosis(
        hunt.id,
        { huntVersion: hunt.version, statement: statement.trim() },
        { headers: { 'Idempotency-Key': key } },
      );
      if (response.status !== 202) {
        throw new ApiError(response.status, 'INTERNAL_ERROR');
      }
      return response.data;
    },
    onSuccess: onAccepted,
    onError: async (error) => {
      onClose();
      await onRefused(error);
    },
  });
  const length = statement.trim().length;

  return (
    <div
      role="dialog"
      aria-modal="true"
      aria-labelledby={titleId}
      className="fixed inset-0 z-10 flex items-end bg-paper/80"
    >
      <div className="mx-auto w-full max-w-[720px] rounded-t-[12px] border border-rule bg-paper p-6">
        <h2 id={titleId} className="font-display text-[20px] font-semibold">
          {t('hunt.action.diagnose')}
        </h2>
        <p className="mt-1 text-mute">{t('hunt.diagnosisHint')}</p>
        <label htmlFor={fieldId} className="sr-only">
          {t('hunt.action.diagnose')}
        </label>
        <textarea
          ref={field}
          id={fieldId}
          dir="auto"
          rows={3}
          maxLength={500}
          value={statement}
          onChange={(event) => {
            setStatement(event.target.value);
          }}
          className="mt-4 block w-full rounded-[8px] border border-rule bg-paper px-3 py-2 text-ink"
        />
        <p className="mt-1 flex justify-between text-[13px] text-mute">
          <span>{t('hunt.attemptsLeft', { count: hunt.diagnosisAttemptLimit - hunt.diagnosisAttemptsUsed })}</span>
          <span dir="ltr">{length}/500</span>
        </p>
        <div className="mt-4 flex gap-2">
          <Button
            variant="primary"
            disabled={length < 10 || !online || submit.isPending}
            onClick={() => {
              submit.mutate(crypto.randomUUID());
            }}
          >
            {t('hunt.submitDiagnosis')}
          </Button>
          <Button onClick={onClose}>{t('hunt.cancel')}</Button>
        </div>
      </div>
    </div>
  );
};

/** A resolved hunt (frontend guide section 5.3): the outcome, the score and one primary button, the debrief. */
const Revealed = ({ hunt }: { hunt: Hunt }) => {
  const { t } = useTranslation();
  return (
    <section className="border-t border-rule py-6">
      <h2 className="font-display text-[20px] font-semibold">{t(`hunt.outcome.${hunt.outcome ?? 'MISSED'}`)}</h2>
      {hunt.score !== null && <p className="mt-2 font-semibold">{t('hunt.points', { points: hunt.score.points })}</p>}
      <div className="mt-6 flex flex-wrap gap-2">
        <Link
          to="/hunts/$huntId/debrief"
          params={{ huntId: hunt.id }}
          className="inline-flex min-h-11 items-center rounded-[8px] border border-ink bg-ink px-4 font-medium text-paper hover:opacity-90"
        >
          {t('hunt.seeDebrief')}
        </Link>
        <Link
          to="/hunts/new"
          className="inline-flex min-h-11 items-center rounded-[8px] border border-rule px-4 font-medium hover:bg-wash"
        >
          {t('hunt.playAgain')}
        </Link>
      </div>
    </section>
  );
};

/**
 * Report a bad reply (BR-04): one reason, an optional comment, asked inline. A report is never read back, so the
 * screen remembers it was sent; TURN_ALREADY_FLAGGED means the same.
 */
const FlagReply = ({ huntId, turnId, online }: { huntId: string; turnId: string; online: boolean }) => {
  const { t } = useTranslation();
  const groupId = useId();
  const commentId = useId();
  const [open, setOpen] = useState(false);
  const [reason, setReason] = useState<TurnFlagReason | undefined>(undefined);
  const [comment, setComment] = useState('');
  const [key, setKey] = useState<string | undefined>(undefined);
  const flag = useMutation({
    mutationFn: async (idempotencyKey: string) => {
      if (reason === undefined) {
        throw new ApiError(400, 'VALIDATION_FAILED');
      }
      const trimmed = comment.trim();
      const response = await flagTurn(
        huntId,
        turnId,
        { reason, comment: trimmed === '' ? null : trimmed },
        { headers: { 'Idempotency-Key': idempotencyKey } },
      );
      if (response.status !== 201) {
        throw new ApiError(response.status, 'INTERNAL_ERROR');
      }
      return response.data;
    },
  });
  const reported = flag.isSuccess || (flag.error instanceof ApiError && flag.error.code === 'TURN_ALREADY_FLAGGED');

  if (reported) {
    return <p className="mt-2 text-[13px] text-mute">{t('hunt.flag.sent')}</p>;
  }
  if (!open) {
    return (
      <button
        type="button"
        className="mt-1 min-h-8 text-[13px] text-mute underline underline-offset-2"
        onClick={() => {
          setOpen(true);
          setKey(crypto.randomUUID());
        }}
      >
        {t('hunt.flag.open')}
      </button>
    );
  }
  return (
    <fieldset aria-labelledby={groupId} className="mt-3 rounded-[12px] border border-rule bg-paper p-4">
      <legend id={groupId} className="font-semibold">
        {t('hunt.flag.question')}
      </legend>
      <div className="mt-2 space-y-1">
        {Object.values(TurnFlagReason).map((value) => (
          <label key={value} className="flex min-h-11 items-center gap-2">
            <input
              type="radio"
              name={groupId}
              value={value}
              checked={reason === value}
              onChange={() => {
                setReason(value);
              }}
            />
            {t(`hunt.flag.reason.${value}`)}
          </label>
        ))}
      </div>
      <label htmlFor={commentId} className="mt-2 block text-[13px] text-mute">
        {t('hunt.flag.comment')}
      </label>
      <textarea
        id={commentId}
        dir="auto"
        rows={2}
        maxLength={500}
        value={comment}
        onChange={(event) => {
          setComment(event.target.value);
        }}
        className="mt-1 block w-full rounded-[8px] border border-rule bg-paper px-3 py-2 text-ink"
      />
      {flag.isError && (
        <p role="alert" className="mt-2 flex items-center gap-2 text-[13px] font-semibold">
          <span aria-hidden="true">!</span>
          {t(
            flag.error instanceof ApiError && flag.error.code === 'TURN_NOT_COMPLETED'
              ? 'errors.TURN_NOT_COMPLETED'
              : 'hunt.flag.failed',
          )}
        </p>
      )}
      <div className="mt-3 flex gap-2">
        <Button
          variant="primary"
          disabled={reason === undefined || !online || flag.isPending || key === undefined}
          onClick={() => {
            if (key !== undefined) {
              flag.mutate(key);
            }
          }}
        >
          {t('hunt.flag.send')}
        </Button>
        <Button
          onClick={() => {
            setOpen(false);
            setReason(undefined);
            setComment('');
          }}
        >
          {t('hunt.cancel')}
        </Button>
      </div>
    </fieldset>
  );
};

const localized = (names: { ar: string; fr: string; en: string }, language: string): string =>
  language === 'ar' ? names.ar : language === 'fr' ? names.fr : names.en;
