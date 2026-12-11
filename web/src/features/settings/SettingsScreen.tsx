import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useNavigate } from '@tanstack/react-router';
import { useId, useState, type SyntheticEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { ApiError } from '../../api/fetcher';
import { deleteMyAccount, logout, updateMe, type Me, type MeUpdate } from '../../api/generated/bug-hunt';
import { meQuery } from '../../api/queries';
import { session } from '../../api/session';
import { changeLanguage } from '../../i18n';
import { LANGUAGES, isLanguage } from '../../i18n/language';
import { useOnline } from '../../lib/useOnline';
import { Button } from '../../ui/Button';
import { ErrorPanel } from '../../ui/ErrorPanel';

/** `/settings`: name, language, sign out, delete account (frontend guide section 4.1). */
export const SettingsScreen = () => {
  const { t } = useTranslation();
  const online = useOnline();
  const me = useQuery(meQuery);

  if (me.isPending) {
    return (
      <main className="mx-auto w-full max-w-[720px] px-4 py-12" aria-busy="true">
        <p>{t('state.loading')}</p>
      </main>
    );
  }
  if (me.isError) {
    return (
      <main className="mx-auto w-full max-w-[720px] px-4 py-12">
        <ErrorPanel error={me.error} offline={!online} onRetry={() => void me.refetch()} />
      </main>
    );
  }
  // Keyed by version: a newer account (saved here or elsewhere) resets the form to what the server holds.
  return <SettingsForm key={me.data.version} me={me.data} online={online} />;
};

const SettingsForm = ({ me, online }: { me: Me; online: boolean }) => {
  const { t } = useTranslation();
  const client = useQueryClient();
  const navigate = useNavigate();
  const nameId = useId();
  const [name, setName] = useState(me.displayName ?? '');
  const [conflict, setConflict] = useState(false);
  const [confirmDelete, setConfirmDelete] = useState(false);
  const [deletionKey, setDeletionKey] = useState<string | undefined>(undefined);

  const update = useMutation({
    mutationFn: async (change: MeUpdate) => {
      const response = await updateMe(change, { headers: { 'If-Match': `"${String(me.version)}"` } });
      if (response.status !== 200) {
        throw new ApiError(response.status, 'INTERNAL_ERROR');
      }
      return response.data;
    },
    onSuccess: async (updated) => {
      setConflict(false);
      client.setQueryData(meQuery.queryKey, updated);
      if (isLanguage(updated.language)) {
        await changeLanguage(updated.language);
      }
    },
    onError: async (error) => {
      // Changed elsewhere meanwhile: show the current state and let the person choose again (docs/03 section 3).
      if (error instanceof ApiError && error.code === 'VERSION_MISMATCH') {
        setConflict(true);
        await client.invalidateQueries({ queryKey: meQuery.queryKey });
      }
    },
  });

  const signOut = useMutation({
    mutationFn: () => logout(),
    onSettled: async () => {
      session.clear();
      client.clear();
      await navigate({ to: '/sign-in' });
    },
  });

  const remove = useMutation({
    mutationFn: async (key: string) => {
      await deleteMyAccount(undefined, { headers: { 'Idempotency-Key': key } });
    },
    onSuccess: async () => {
      session.clear();
      client.clear();
      await navigate({ to: '/sign-in' });
    },
  });

  const saveName = (event: SyntheticEvent) => {
    event.preventDefault();
    update.mutate({ displayName: name.trim() });
  };

  return (
    <main className="mx-auto w-full max-w-[720px] px-4 py-12">
      <h1 className="font-display text-[28px] font-semibold">{t('settings.title')}</h1>
      <p className="mt-2 text-mute" dir="ltr">
        {me.email}
      </p>

      {conflict && (
        <p role="status" className="mt-6 rounded-[8px] border border-rule p-4 font-semibold">
          {t('settings.changedElsewhere')}
        </p>
      )}

      <form className="mt-10" onSubmit={saveName}>
        <label htmlFor={nameId} className="block font-medium">
          {t('settings.displayName')}
        </label>
        <div className="mt-2 flex gap-2">
          <input
            id={nameId}
            dir="auto"
            maxLength={40}
            value={name}
            onChange={(event) => {
              setName(event.target.value);
            }}
            className="block min-h-11 w-full rounded-[8px] border border-rule bg-paper px-3 text-ink"
          />
          <Button type="submit" disabled={!online || update.isPending || name.trim() === ''}>
            {t('settings.save')}
          </Button>
        </div>
      </form>

      <section className="mt-10" aria-labelledby="language-heading">
        <h2 id="language-heading" className="font-medium">
          {t('language.label')}
        </h2>
        <div role="radiogroup" aria-labelledby="language-heading" className="mt-2 flex gap-2">
          {LANGUAGES.map((language) => (
            <button
              key={language}
              type="button"
              role="radio"
              aria-checked={me.language === language}
              lang={language}
              disabled={!online || update.isPending}
              onClick={() => {
                update.mutate({ language });
              }}
              className={`min-h-11 rounded-[8px] border border-rule px-4 ${
                me.language === language ? 'bg-wash font-semibold' : 'font-medium text-mute hover:text-ink'
              }`}
            >
              {t(`language.${language}`)}
            </button>
          ))}
        </div>
      </section>

      {update.isError && !conflict && (
        <div className="mt-6">
          <ErrorPanel
            error={update.error}
            offline={!online}
            onRetry={() => {
              update.reset();
            }}
          />
        </div>
      )}

      <section className="mt-12 border-t border-rule pt-8">
        <Button
          onClick={() => {
            signOut.mutate();
          }}
          disabled={signOut.isPending}
        >
          {t('settings.signOut')}
        </Button>
      </section>

      <section className="mt-12 border-t border-rule pt-8" aria-labelledby="delete-heading">
        <h2 id="delete-heading" className="font-medium">
          {t('settings.deleteTitle')}
        </h2>
        <p className="mt-2 text-mute">{t('settings.deleteBody')}</p>
        {!confirmDelete ? (
          <Button
            className="mt-4"
            onClick={() => {
              setConfirmDelete(true);
            }}
          >
            {t('settings.delete')}
          </Button>
        ) : (
          <div className="mt-4 rounded-[8px] border border-ink p-4">
            <p className="font-semibold">{t('settings.deleteConfirm')}</p>
            <div className="mt-4 flex flex-wrap gap-2">
              <Button
                variant="primary"
                disabled={!online || remove.isPending}
                onClick={() => {
                  // The key is created on the tap and reused for any retry of this intention.
                  const key = deletionKey ?? crypto.randomUUID();
                  setDeletionKey(key);
                  remove.mutate(key);
                }}
              >
                {t('settings.deleteNow')}
              </Button>
              <Button
                onClick={() => {
                  setConfirmDelete(false);
                  setDeletionKey(undefined);
                }}
              >
                {t('settings.keepAccount')}
              </Button>
            </div>
            {remove.isError && (
              <div className="mt-4">
                <ErrorPanel
                  error={remove.error}
                  offline={!online}
                  onRetry={() => {
                    if (deletionKey !== undefined) {
                      remove.mutate(deletionKey);
                    }
                  }}
                />
              </div>
            )}
          </div>
        )}
      </section>
    </main>
  );
};
