import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Link } from '@tanstack/react-router';
import { useState, type SyntheticEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { ApiError } from '../../api/fetcher';
import {
  getListAdminAccountsQueryKey,
  updateAdminAccount,
  type AccountStatus,
  type AdminAccount,
  type AdminAccountUpdate,
  type Role,
} from '../../api/generated/bug-hunt';
import { adminAccountQuery, meQuery } from '../../api/queries';
import { useOnline } from '../../lib/useOnline';
import { Button } from '../../ui/Button';
import { ErrorPanel } from '../../ui/ErrorPanel';
import { Confirmation, ReasonField, reasonIsValid, useDateTime } from './parts';

const ROLES: Role[] = ['LEARNER', 'INSTRUCTOR', 'ADMIN'];
const STATUSES: AccountStatus[] = ['ACTIVE', 'SUSPENDED'];

/**
 * `/accounts/:id` (frontend guide section 4.3): roles and status with a reason. An administrator never changes their
 * own account (two-person rule): the form says so and the server refuses it anyway.
 */
export const AccountScreen = ({ accountId }: { accountId: string }) => {
  const { t } = useTranslation();
  const online = useOnline();
  const time = useDateTime();
  const account = useQuery(adminAccountQuery(accountId));
  const me = useQuery(meQuery);
  // The form starts again from each new version; the confirmation of a save outlives it.
  const [savedVersion, setSavedVersion] = useState<number | null>(null);

  return (
    <main className="mx-auto w-full max-w-[720px] px-4 py-8">
      <Link to="/accounts" className="inline-flex min-h-11 items-center gap-2 text-mute">
        <span aria-hidden="true" className="rtl:-scale-x-100">
          ←
        </span>
        {t('admin.accounts.title')}
      </Link>
      {account.isPending && (
        <p className="mt-8" aria-busy="true">
          {t('state.loading')}
        </p>
      )}
      {account.isError && (
        <div className="mt-8">
          <ErrorPanel error={account.error} offline={!online} onRetry={() => void account.refetch()} />
        </div>
      )}
      {account.isSuccess && (
        <>
          <h1 className="mt-4 font-display text-[28px] font-semibold" dir="ltr">
            {account.data.email}
          </h1>
          <p className="mt-2 text-mute">
            <span dir="auto">{account.data.displayName ?? t('admin.accounts.noName')}</span> ·{' '}
            {time(account.data.createdAt)}
          </p>
          <AccountForm
            key={account.data.version}
            account={account.data}
            self={me.data?.id === account.data.id}
            onSaved={setSavedVersion}
          />
          {savedVersion === account.data.version && (
            <p className="mt-4 font-medium" role="status">
              {t('admin.saved')}
            </p>
          )}
        </>
      )}
    </main>
  );
};

type FormProps = { account: AdminAccount; self: boolean; onSaved: (version: number) => void };

const AccountForm = ({ account, self, onSaved }: FormProps) => {
  const { t } = useTranslation();
  const online = useOnline();
  const client = useQueryClient();
  const [roles, setRoles] = useState<Role[]>(account.roles);
  const [status, setStatus] = useState<AccountStatus>(account.status);
  const [reason, setReason] = useState('');

  const roleText = (list: Role[]) =>
    ROLES.filter((role) => list.includes(role))
      .map((role) => t(`admin.role.${role}`))
      .join(', ');
  const rolesChanged = roleText(roles) !== roleText(account.roles);
  const statusChanged = status !== account.status;
  const changes = [
    ...(rolesChanged
      ? [
          t('admin.change', {
            field: t('admin.account.roles'),
            before: roleText(account.roles),
            after: roleText(roles),
          }),
        ]
      : []),
    ...(statusChanged
      ? [
          t('admin.change', {
            field: t('admin.account.status'),
            before: t(`admin.accountStatus.${account.status}`),
            after: t(`admin.accountStatus.${status}`),
          }),
        ]
      : []),
  ];

  const save = useMutation({
    mutationFn: async () => {
      const body: AdminAccountUpdate = {
        reason: reason.trim(),
        ...(rolesChanged ? { roles: ROLES.filter((role) => roles.includes(role)) } : {}),
        ...(statusChanged ? { status } : {}),
      };
      const response = await updateAdminAccount(account.id, body, {
        headers: { 'If-Match': `"${account.version}"` },
      });
      if (response.status !== 200) {
        throw new ApiError(response.status, 'INTERNAL_ERROR');
      }
      return response.data;
    },
    onSuccess: async (updated) => {
      client.setQueryData(adminAccountQuery(account.id).queryKey, updated);
      onSaved(updated.version);
      await client.invalidateQueries({ queryKey: getListAdminAccountsQueryKey().slice(0, 1) });
    },
    onError: async (error) => {
      // Someone else changed it: show the current state (docs/03-errors.md, VERSION_MISMATCH).
      if (error instanceof ApiError && error.code === 'VERSION_MISMATCH') {
        await client.invalidateQueries({ queryKey: adminAccountQuery(account.id).queryKey });
      }
    },
  });

  const ready = changes.length > 0 && reasonIsValid(reason) && !self;
  const submit = (event: SyntheticEvent) => {
    event.preventDefault();
    if (ready && online && !save.isPending) {
      save.mutate();
    }
  };

  return (
    <form onSubmit={submit} className="mt-8">
      {self && (
        <p role="note" className="mb-6 rounded-[8px] border border-rule p-4 font-medium">
          {t('admin.account.self')}
        </p>
      )}
      <fieldset disabled={self}>
        <legend className="font-semibold">{t('admin.account.roles')}</legend>
        {ROLES.map((role) => (
          <label key={role} className="mt-2 flex min-h-11 items-center gap-3">
            <input
              type="checkbox"
              className="size-5"
              checked={roles.includes(role)}
              disabled={role === 'LEARNER'}
              onChange={(event) => {
                setRoles((current) =>
                  event.target.checked ? [...current, role] : current.filter((value) => value !== role),
                );
              }}
            />
            {t(`admin.role.${role}`)}
          </label>
        ))}
        <p className="mt-1 text-[13px] text-mute">{t('admin.account.learnerAlways')}</p>
      </fieldset>
      <fieldset disabled={self} className="mt-6">
        <legend className="font-semibold">{t('admin.account.status')}</legend>
        {STATUSES.map((value) => (
          <label key={value} className="mt-2 flex min-h-11 items-center gap-3">
            <input
              type="radio"
              name="status"
              className="size-5"
              checked={status === value}
              onChange={() => {
                setStatus(value);
              }}
            />
            {t(`admin.accountStatus.${value}`)}
          </label>
        ))}
        {status === 'SUSPENDED' && statusChanged && (
          <p className="mt-1 text-[13px] text-mute">{t('admin.account.suspendWarning')}</p>
        )}
      </fieldset>
      {!self && (
        <>
          <ReasonField value={reason} onChange={setReason} />
          <Confirmation changes={changes} />
          <Button type="submit" variant="primary" className="mt-4" disabled={!ready || !online || save.isPending}>
            {t('admin.account.save')}
          </Button>
        </>
      )}
      {save.isError && (
        <div className="mt-4">
          <ErrorPanel
            error={save.error}
            offline={!online}
            onRetry={() => {
              save.reset();
            }}
          />
        </div>
      )}
    </form>
  );
};
