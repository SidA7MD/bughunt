import { useMutation } from '@tanstack/react-query';
import { useNavigate } from '@tanstack/react-router';
import { useId, useState, type SyntheticEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { ApiError } from '../../api/fetcher';
import { signIn } from '../../api/generated/bug-hunt';
import { session } from '../../api/session';
import { changeLanguage } from '../../i18n';
import { isLanguage } from '../../i18n/language';
import { APP_VERSION } from '../../lib/appVersion';
import { installationId } from '../../lib/installation';
import { useOnline } from '../../lib/useOnline';
import { Button } from '../../ui/Button';
import { ErrorPanel } from '../../ui/ErrorPanel';

/** Sign-in with an e-mail address only (ADR 0013): no code, no e-mail sent. */
export const SignInScreen = ({ redirect }: { redirect: string | undefined }) => {
  const { t } = useTranslation();
  const online = useOnline();
  const navigate = useNavigate();
  const fieldId = useId();
  const errorId = useId();
  const [email, setEmail] = useState('');

  const mutation = useMutation({
    mutationFn: async (address: string) => {
      const response = await signIn({
        email: address,
        device: { installationId: installationId(), platform: 'WEB', appVersion: APP_VERSION },
      });
      if (response.status !== 200) {
        throw new ApiError(response.status, 'INTERNAL_ERROR');
      }
      return response.data;
    },
    onSuccess: async (tokens) => {
      session.store(tokens);
      if (isLanguage(tokens.account.language)) {
        await changeLanguage(tokens.account.language);
      }
      await navigate({ to: redirect !== undefined && redirect.startsWith('/') ? redirect : '/' });
    },
  });

  const fieldError =
    mutation.error instanceof ApiError && mutation.error.code === 'VALIDATION_FAILED' ? t('signIn.invalidEmail') : null;

  const submit = (event: SyntheticEvent) => {
    event.preventDefault();
    mutation.mutate(email.trim());
  };

  return (
    <main className="mx-auto w-full max-w-[480px] px-4 py-12">
      <h1 className="font-display text-[28px] font-semibold">{t('signIn.title')}</h1>
      <p className="mt-4 text-mute">{t('signIn.lead')}</p>
      <form className="mt-8" onSubmit={submit} noValidate>
        <label htmlFor={fieldId} className="block font-medium">
          {t('signIn.email')}
        </label>
        <input
          id={fieldId}
          type="email"
          name="email"
          autoComplete="email"
          inputMode="email"
          dir="ltr"
          required
          maxLength={254}
          value={email}
          onChange={(event) => {
            setEmail(event.target.value);
          }}
          aria-invalid={fieldError !== null}
          aria-describedby={fieldError !== null ? errorId : undefined}
          className="mt-2 block min-h-11 w-full rounded-[8px] border border-rule bg-paper px-3 text-ink"
        />
        {fieldError !== null && (
          <p id={errorId} className="mt-2 font-semibold">
            {fieldError}
          </p>
        )}
        <Button
          type="submit"
          variant="primary"
          className="mt-6 w-full"
          disabled={mutation.isPending || !online || email.trim() === ''}
        >
          {online ? t('signIn.submit') : t('state.offlineShort')}
        </Button>
      </form>
      {mutation.isError && fieldError === null && (
        <div className="mt-6">
          <ErrorPanel
            error={mutation.error}
            offline={!online}
            onRetry={() => {
              mutation.mutate(email.trim());
            }}
          />
        </div>
      )}
    </main>
  );
};
