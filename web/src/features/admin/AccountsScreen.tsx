import { useQuery } from '@tanstack/react-query';
import { Link, useNavigate } from '@tanstack/react-router';
import { useId, useState, type SyntheticEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { adminAccountsQuery } from '../../api/queries';
import { useOnline } from '../../lib/useOnline';
import { Button } from '../../ui/Button';
import { ErrorPanel } from '../../ui/ErrorPanel';
import { CELL, HEAD, Pager, TABLE, useCursors, useDateTime } from './parts';

/** `/accounts` (frontend guide section 4.3): newest first, or the account of one exact address; filter in the URL. */
export const AccountsScreen = ({ email }: { email: string | undefined }) => {
  const { t } = useTranslation();
  const online = useOnline();
  const navigate = useNavigate();
  const time = useDateTime();
  const fieldId = useId();
  const pages = useCursors();
  const [search, setSearch] = useState(email ?? '');
  const accounts = useQuery(adminAccountsQuery(email, pages.cursor));

  const submit = (event: SyntheticEvent) => {
    event.preventDefault();
    const address = search.trim();
    void navigate({ to: '/accounts', search: address === '' ? {} : { email: address } });
  };

  return (
    <main className="mx-auto w-full max-w-[1120px] px-4 py-8">
      <h1 className="font-display text-[28px] font-semibold">{t('admin.accounts.title')}</h1>
      <form onSubmit={submit} className="mt-6 flex flex-wrap items-end gap-2">
        <div className="min-w-0 flex-1">
          <label htmlFor={fieldId} className="block font-medium">
            {t('admin.accounts.search')}
          </label>
          <input
            id={fieldId}
            type="email"
            dir="ltr"
            autoComplete="off"
            maxLength={254}
            value={search}
            onChange={(event) => {
              setSearch(event.target.value);
            }}
            className="mt-1 block w-full rounded-[8px] border border-rule bg-paper px-3 py-2 text-ink"
          />
        </div>
        <Button type="submit" variant="primary">
          {t('admin.accounts.find')}
        </Button>
        {email !== undefined && (
          <Button
            onClick={() => {
              void navigate({ to: '/accounts', search: {} });
            }}
          >
            {t('admin.accounts.all')}
          </Button>
        )}
      </form>
      {accounts.isPending && (
        <p className="mt-8" aria-busy="true">
          {t('state.loading')}
        </p>
      )}
      {accounts.isError && (
        <div className="mt-8">
          <ErrorPanel error={accounts.error} offline={!online} onRetry={() => void accounts.refetch()} />
        </div>
      )}
      {accounts.isSuccess &&
        (accounts.data.items.length === 0 ? (
          <p className="mt-8 text-mute">{t('admin.accounts.empty')}</p>
        ) : (
          <div className="mt-8 overflow-x-auto">
            <table className={TABLE}>
              <thead>
                <tr>
                  <th className={HEAD}>{t('admin.accounts.email')}</th>
                  <th className={HEAD}>{t('admin.accounts.name')}</th>
                  <th className={HEAD}>{t('admin.accounts.roles')}</th>
                  <th className={HEAD}>{t('admin.accounts.status')}</th>
                  <th className={HEAD}>{t('admin.accounts.created')}</th>
                </tr>
              </thead>
              <tbody>
                {accounts.data.items.map((account) => (
                  <tr key={account.id}>
                    <td className={CELL}>
                      <Link
                        to="/accounts/$accountId"
                        params={{ accountId: account.id }}
                        className="font-semibold underline"
                        dir="ltr"
                      >
                        {account.email}
                      </Link>
                    </td>
                    <td className={CELL} dir="auto">
                      {account.displayName ?? t('admin.accounts.noName')}
                    </td>
                    <td className={CELL}>{account.roles.map((role) => t(`admin.role.${role}`)).join(', ')}</td>
                    <td className={CELL}>{t(`admin.accountStatus.${account.status}`)}</td>
                    <td className={CELL}>{time(account.createdAt)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        ))}
      {accounts.isSuccess && (
        <Pager
          hasPrevious={pages.hasPrevious}
          nextCursor={accounts.data.nextCursor}
          onPrevious={pages.previous}
          onNext={pages.next}
        />
      )}
    </main>
  );
};
