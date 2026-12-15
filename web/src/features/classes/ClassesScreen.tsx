import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useId, useState, type SyntheticEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { ApiError } from '../../api/fetcher';
import { joinClass, leaveClass, updateMe, type ClassMembership, type Me } from '../../api/generated/bug-hunt';
import { meQuery, membershipsQuery } from '../../api/queries';
import { formattingLocale } from '../../i18n/language';
import { useOnline } from '../../lib/useOnline';
import { Button } from '../../ui/Button';
import { ErrorPanel } from '../../ui/ErrorPanel';

const CODE = /^[A-HJ-NP-Z2-9]{6}$/;
/** Codes shown under the join form (frontend guide section 10). */
const JOIN_PROBLEMS = new Set(['CLASS_JOIN_CODE_INVALID', 'CLASS_FULL', 'ALREADY_CLASS_MEMBER', 'VALIDATION_FAILED']);

/**
 * `/classes` (frontend guide section 6.4, BR-14): my classes, joining with a code and a consent choice in plain words,
 * and leaving in one confirm step. Sharing needs a name the instructor can read, asked here when the account has none.
 */
export const ClassesScreen = () => {
  const { t } = useTranslation();
  const online = useOnline();
  const memberships = useQuery(membershipsQuery);
  const me = useQuery(meQuery);

  return (
    <main className="mx-auto w-full max-w-[720px] px-4 py-12">
      <h1 className="font-display text-[28px] font-semibold">{t('classes.title')}</h1>
      {me.isSuccess && <JoinForm me={me.data} online={online} />}

      <section aria-labelledby="my-classes" className="mt-12">
        <h2 id="my-classes" className="font-display text-[20px] font-semibold">
          {t('classes.mine')}
        </h2>
        {memberships.isPending && (
          <p className="mt-4" aria-busy="true">
            {t('state.loading')}
          </p>
        )}
        {memberships.isError && (
          <div className="mt-4">
            <ErrorPanel error={memberships.error} offline={!online} onRetry={() => void memberships.refetch()} />
          </div>
        )}
        {memberships.isSuccess &&
          (memberships.data.items.length === 0 ? (
            <p className="mt-4 text-mute">{t('classes.none')}</p>
          ) : (
            <ul className="mt-4 divide-y divide-rule border-y border-rule">
              {memberships.data.items.map((membership) => (
                <MembershipRow key={membership.id} membership={membership} online={online} />
              ))}
            </ul>
          ))}
      </section>
    </main>
  );
};

const JoinForm = ({ me, online }: { me: Me; online: boolean }) => {
  const { t } = useTranslation();
  const client = useQueryClient();
  const codeId = useId();
  const nameId = useId();
  const consentId = useId();
  const [code, setCode] = useState('');
  const [consent, setConsent] = useState<boolean | undefined>(undefined);
  const [name, setName] = useState('');
  const [key, setKey] = useState(() => crypto.randomUUID());
  const needsName = consent === true && me.displayName === null;

  const join = useMutation({
    mutationFn: async () => {
      if (needsName) {
        const saved = await updateMe(
          { displayName: name.trim() },
          { headers: { 'If-Match': `"${String(me.version)}"` } },
        );
        if (saved.status !== 200) {
          throw new ApiError(saved.status, 'INTERNAL_ERROR');
        }
        client.setQueryData(meQuery.queryKey, saved.data);
      }
      const response = await joinClass(
        { joinCode: code, consentToShareResults: consent === true },
        { headers: { 'Idempotency-Key': key } },
      );
      if (response.status !== 201) {
        throw new ApiError(response.status, 'INTERNAL_ERROR');
      }
      return response.data;
    },
    onSuccess: async () => {
      setCode('');
      setConsent(undefined);
      setKey(crypto.randomUUID());
      await client.invalidateQueries({ queryKey: membershipsQuery.queryKey });
    },
    onError: () => {
      // A refused join is final for this key; a corrected attempt is a new request.
      setKey(crypto.randomUUID());
    },
  });

  const problem = join.error instanceof ApiError && JOIN_PROBLEMS.has(join.error.code) ? join.error.code : undefined;
  const ready =
    CODE.test(code) && consent !== undefined && (!needsName || name.trim().length > 0) && online && !join.isPending;

  const submit = (event: SyntheticEvent) => {
    event.preventDefault();
    if (ready) {
      join.mutate();
    }
  };

  return (
    <form onSubmit={submit} className="mt-8 rounded-[12px] border border-rule p-6">
      <h2 className="font-display text-[20px] font-semibold">{t('classes.join')}</h2>
      <label htmlFor={codeId} className="mt-4 block font-medium">
        {t('classes.code')}
      </label>
      <input
        id={codeId}
        dir="ltr"
        autoComplete="off"
        autoCapitalize="characters"
        spellCheck={false}
        maxLength={6}
        value={code}
        aria-invalid={problem === 'CLASS_JOIN_CODE_INVALID'}
        onChange={(event) => {
          setCode(event.target.value.toUpperCase().replace(/[^A-Z0-9]/g, ''));
        }}
        className="mt-2 block w-full max-w-[16rem] rounded-[8px] border border-rule bg-paper px-3 py-2 font-mono text-[28px] tracking-[0.4em] text-ink"
      />
      <fieldset className="mt-6" aria-describedby={consentId}>
        <legend className="font-medium">{t('classes.consentQuestion')}</legend>
        <p id={consentId} className="mt-1 text-[13px] text-mute">
          {t('classes.consentNote')}
        </p>
        <label className="mt-2 flex min-h-11 items-center gap-3">
          <input
            type="radio"
            name={consentId}
            checked={consent === true}
            onChange={() => {
              setConsent(true);
            }}
          />
          {t('classes.share')}
        </label>
        <label className="flex min-h-11 items-center gap-3">
          <input
            type="radio"
            name={consentId}
            checked={consent === false}
            onChange={() => {
              setConsent(false);
            }}
          />
          {t('classes.keepPrivate')}
        </label>
      </fieldset>
      {needsName && (
        <div className="mt-4">
          <label htmlFor={nameId} className="block font-medium">
            {t('classes.nameForInstructor')}
          </label>
          <input
            id={nameId}
            dir="auto"
            maxLength={40}
            value={name}
            onChange={(event) => {
              setName(event.target.value);
            }}
            className="mt-2 block w-full rounded-[8px] border border-rule bg-paper px-3 py-2 text-ink"
          />
        </div>
      )}
      {join.isError &&
        (problem === undefined ? (
          <div className="mt-4">
            <ErrorPanel
              error={join.error}
              offline={!online}
              onRetry={() => {
                join.reset();
              }}
            />
          </div>
        ) : (
          <p role="alert" className="mt-4 flex items-center gap-2 font-semibold">
            <span aria-hidden="true">!</span>
            {t(`errors.${problem}`)}
          </p>
        ))}
      <Button type="submit" variant="primary" className="mt-6" disabled={!ready}>
        {online ? t('classes.joinAction') : t('state.offlineShort')}
      </Button>
    </form>
  );
};

const MembershipRow = ({ membership, online }: { membership: ClassMembership; online: boolean }) => {
  const { t, i18n } = useTranslation();
  const client = useQueryClient();
  const [confirm, setConfirm] = useState(false);
  const leave = useMutation({
    mutationFn: async () => {
      const response = await leaveClass(membership.id);
      if (response.status !== 204) {
        throw new ApiError(response.status, 'INTERNAL_ERROR');
      }
    },
    onSettled: async () => {
      await client.invalidateQueries({ queryKey: membershipsQuery.queryKey });
    },
  });
  const joined = new Intl.DateTimeFormat(formattingLocale(i18n.language), { dateStyle: 'medium' }).format(
    new Date(membership.joinedAt),
  );
  return (
    <li className="py-4">
      <p className="font-semibold" dir="auto">
        {membership.className}
      </p>
      <p className="text-[13px] text-mute">
        {membership.instructorDisplayName !== null && (
          <span dir="auto">{t('classes.instructor', { name: membership.instructorDisplayName })} · </span>
        )}
        {t('classes.joinedOn', { date: joined })} ·{' '}
        {membership.consentToShareResults ? t('classes.sharing') : t('classes.private')}
      </p>
      {confirm ? (
        <div
          role="group"
          aria-label={t('classes.leaveQuestion')}
          className="mt-3 rounded-[12px] border border-rule p-4"
        >
          <p className="font-semibold">{t('classes.leaveQuestion')}</p>
          <div className="mt-3 flex gap-2">
            <Button
              variant="primary"
              disabled={leave.isPending || !online}
              onClick={() => {
                leave.mutate();
              }}
            >
              {t('classes.leave')}
            </Button>
            <Button
              onClick={() => {
                setConfirm(false);
              }}
            >
              {t('classes.stay')}
            </Button>
          </div>
        </div>
      ) : (
        <Button
          className="mt-2"
          onClick={() => {
            setConfirm(true);
          }}
        >
          {t('classes.leave')}
        </Button>
      )}
    </li>
  );
};
