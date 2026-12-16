import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useId, useState, type SyntheticEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { ApiError } from '../../api/fetcher';
import { updateSettings, type Settings, type SettingsUpdate } from '../../api/generated/bug-hunt';
import { settingsQuery } from '../../api/queries';
import { useOnline } from '../../lib/useOnline';
import { Button } from '../../ui/Button';
import { ErrorPanel } from '../../ui/ErrorPanel';
import { Confirmation, ReasonField, reasonIsValid, useDateTime } from './parts';

type Field = Exclude<keyof Settings, 'updatedAt' | 'version'>;

/** S-01 to S-09 with the bounds of docs/modules/admin.md section 2, in their order. */
const FIELDS: { field: Field; min: number; max: number }[] = [
  { field: 'turnLimit', min: 5, max: 100 },
  { field: 'diagnosisAttemptLimit', min: 1, max: 10 },
  { field: 'hintLimit', min: 0, max: 3 },
  { field: 'inactivityExpiryMinutes', min: 10, max: 10080 },
  { field: 'dailyHuntQuota', min: 1, max: 100 },
  { field: 'hintPenaltyPoints', min: 0, max: 100 },
  { field: 'dailyTurnQuota', min: 10, max: 2000 },
  { field: 'classMemberLimit', min: 1, max: 10000 },
  { field: 'maxActiveHunts', min: 1, max: 10 },
];

const parse = (text: string): number | null => (/^\d{1,5}$/.test(text.trim()) ? Number(text.trim()) : null);

/** `/settings` (frontend guide section 4.3): new values apply to hunts and classes created afterwards. */
export const SettingsScreen = () => {
  const { t } = useTranslation();
  const online = useOnline();
  const time = useDateTime();
  const settings = useQuery(settingsQuery);
  const [savedVersion, setSavedVersion] = useState<number | null>(null);

  return (
    <main className="mx-auto w-full max-w-[720px] px-4 py-8">
      <h1 className="font-display text-[28px] font-semibold">{t('admin.settings.title')}</h1>
      <p className="mt-2 text-mute">{t('admin.settings.lead')}</p>
      {settings.isPending && (
        <p className="mt-8" aria-busy="true">
          {t('state.loading')}
        </p>
      )}
      {settings.isError && (
        <div className="mt-8">
          <ErrorPanel error={settings.error} offline={!online} onRetry={() => void settings.refetch()} />
        </div>
      )}
      {settings.isSuccess && (
        <>
          <p className="mt-2 text-[13px] text-mute">
            {t('admin.settings.updated', { date: time(settings.data.updatedAt) })}
          </p>
          <SettingsForm key={settings.data.version} settings={settings.data} onSaved={setSavedVersion} />
          {savedVersion === settings.data.version && (
            <p className="mt-4 font-medium" role="status">
              {t('admin.saved')}
            </p>
          )}
        </>
      )}
    </main>
  );
};

const SettingsForm = ({ settings, onSaved }: { settings: Settings; onSaved: (version: number) => void }) => {
  const { t } = useTranslation();
  const online = useOnline();
  const client = useQueryClient();
  const baseId = useId();
  const [values, setValues] = useState<Record<Field, string>>(
    () => Object.fromEntries(FIELDS.map(({ field }) => [field, String(settings[field])])) as Record<Field, string>,
  );
  const [reason, setReason] = useState('');

  const invalid = new Set(
    FIELDS.filter(({ field, min, max }) => {
      const value = parse(values[field]);
      return value === null || value < min || value > max;
    }).map(({ field }) => field),
  );
  const changed = FIELDS.filter(({ field }) => !invalid.has(field) && parse(values[field]) !== settings[field]);
  const changes = changed.map(({ field }) =>
    t('admin.change', { field: t(`admin.settings.field.${field}`), before: settings[field], after: values[field] }),
  );

  const save = useMutation({
    mutationFn: async () => {
      const body: SettingsUpdate = { reason: reason.trim() };
      for (const { field } of changed) {
        body[field] = parse(values[field]) ?? settings[field];
      }
      const response = await updateSettings(body, { headers: { 'If-Match': `"${settings.version}"` } });
      if (response.status !== 200) {
        throw new ApiError(response.status, 'INTERNAL_ERROR');
      }
      return response.data;
    },
    onSuccess: (updated) => {
      onSaved(updated.version);
      client.setQueryData(settingsQuery.queryKey, updated);
    },
    onError: async (error) => {
      if (error instanceof ApiError && error.code === 'VERSION_MISMATCH') {
        await client.invalidateQueries({ queryKey: settingsQuery.queryKey });
      }
    },
  });
  // SETTING_VALUE_INVALID names the fields out of bounds: they are marked, never described with the server's text.
  const refused = new Set(save.error instanceof ApiError ? save.error.fields : []);

  const ready = changed.length > 0 && invalid.size === 0 && reasonIsValid(reason);
  const submit = (event: SyntheticEvent) => {
    event.preventDefault();
    if (ready && online && !save.isPending) {
      save.mutate();
    }
  };

  return (
    <form onSubmit={submit} className="mt-8">
      <div className="grid gap-4 sm:grid-cols-2">
        {FIELDS.map(({ field, min, max }) => {
          const id = `${baseId}-${field}`;
          const hint = `${id}-hint`;
          return (
            <div key={field}>
              <label htmlFor={id} className="block font-medium">
                {t(`admin.settings.field.${field}`)}
              </label>
              <input
                id={id}
                type="number"
                inputMode="numeric"
                dir="ltr"
                min={min}
                max={max}
                step={1}
                required
                aria-describedby={hint}
                aria-invalid={invalid.has(field) || refused.has(field)}
                value={values[field]}
                onChange={(event) => {
                  setValues((current) => ({ ...current, [field]: event.target.value }));
                }}
                className="mt-1 block w-full rounded-[8px] border border-rule bg-paper px-3 py-2 text-ink aria-invalid:border-2 aria-invalid:border-ink"
              />
              <p id={hint} className="mt-1 text-[13px] text-mute">
                {t('admin.settings.bounds', { min, max })}
              </p>
            </div>
          );
        })}
      </div>
      <ReasonField value={reason} onChange={setReason} />
      <Confirmation changes={changes} />
      <Button type="submit" variant="primary" className="mt-4" disabled={!ready || !online || save.isPending}>
        {t('admin.settings.save')}
      </Button>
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
