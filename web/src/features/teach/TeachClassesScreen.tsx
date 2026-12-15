import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Link } from '@tanstack/react-router';
import { useId, useState, type SyntheticEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { ApiError } from '../../api/fetcher';
import { createClass } from '../../api/generated/bug-hunt';
import { myClassesQuery } from '../../api/queries';
import { useOnline } from '../../lib/useOnline';
import { Button } from '../../ui/Button';
import { ErrorPanel } from '../../ui/ErrorPanel';

/** `/teach/classes` (frontend guide section 4.2): my classes and their join codes, and a new class. */
export const TeachClassesScreen = () => {
  const { t } = useTranslation();
  const online = useOnline();
  const client = useQueryClient();
  const nameId = useId();
  const classes = useQuery(myClassesQuery);
  const [name, setName] = useState('');
  const create = useMutation({
    mutationFn: async (key: string) => {
      const response = await createClass({ name: name.trim() }, { headers: { 'Idempotency-Key': key } });
      if (response.status !== 201) {
        throw new ApiError(response.status, 'INTERNAL_ERROR');
      }
      return response.data;
    },
    onSuccess: async () => {
      setName('');
      await client.invalidateQueries({ queryKey: myClassesQuery.queryKey });
    },
  });
  const submit = (event: SyntheticEvent) => {
    event.preventDefault();
    if (name.trim() !== '' && online && !create.isPending) {
      create.mutate(crypto.randomUUID());
    }
  };

  return (
    <main className="mx-auto w-full max-w-[720px] px-4 py-12">
      <Link to="/teach" className="inline-flex min-h-11 items-center gap-2 text-mute">
        <span aria-hidden="true" className="rtl:-scale-x-100">
          ←
        </span>
        {t('teach.title')}
      </Link>
      <h1 className="mt-4 font-display text-[28px] font-semibold">{t('teach.classes')}</h1>

      <form onSubmit={submit} className="mt-8 flex flex-wrap items-end gap-2">
        <div className="min-w-0 flex-1">
          <label htmlFor={nameId} className="block font-medium">
            {t('teach.className')}
          </label>
          <input
            id={nameId}
            dir="auto"
            maxLength={80}
            value={name}
            onChange={(event) => {
              setName(event.target.value);
            }}
            className="mt-1 block w-full rounded-[8px] border border-rule bg-paper px-3 py-2 text-ink"
          />
        </div>
        <Button type="submit" variant="primary" disabled={name.trim() === '' || !online || create.isPending}>
          {t('teach.createClass')}
        </Button>
      </form>
      {create.isError && (
        <div className="mt-4">
          <ErrorPanel
            error={create.error}
            offline={!online}
            onRetry={() => {
              create.reset();
            }}
          />
        </div>
      )}

      {classes.isPending && (
        <p className="mt-8" aria-busy="true">
          {t('state.loading')}
        </p>
      )}
      {classes.isError && (
        <div className="mt-8">
          <ErrorPanel error={classes.error} offline={!online} onRetry={() => void classes.refetch()} />
        </div>
      )}
      {classes.isSuccess &&
        (classes.data.items.length === 0 ? (
          <p className="mt-8 text-mute">{t('teach.noClasses')}</p>
        ) : (
          <ul className="mt-8 divide-y divide-rule border-y border-rule">
            {classes.data.items.map((group) => (
              <li key={group.id}>
                <Link
                  to="/teach/classes/$classId"
                  params={{ classId: group.id }}
                  className="flex min-h-11 flex-wrap items-center justify-between gap-2 py-3 hover:bg-wash"
                >
                  <span className="font-semibold" dir="auto">
                    {group.name}
                  </span>
                  <span className="text-[13px] text-mute">
                    <span dir="ltr" className="font-mono">
                      {group.joinCode}
                    </span>{' '}
                    · {t('teach.members', { count: group.memberCount, limit: group.memberLimit })}
                  </span>
                </Link>
              </li>
            ))}
          </ul>
        ))}
    </main>
  );
};
