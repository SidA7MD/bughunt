import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { appConfigQuery } from '../api/queries';
import { Button } from './Button';

/** 426 APP_VERSION_UNSUPPORTED from any request: a blocking update screen (frontend guide section 8.1). */
export const UpdateScreen = () => {
  const { t } = useTranslation();
  return (
    <main className="mx-auto w-full max-w-[720px] px-4 py-12">
      <h1 className="font-display text-[28px] font-semibold">{t('update.title')}</h1>
      <p className="mt-4 text-mute">{t('update.body')}</p>
      <Button
        variant="primary"
        className="mt-8"
        onClick={() => {
          window.location.reload();
        }}
      >
        {t('update.action')}
      </Button>
    </main>
  );
};

/** 403 ACCOUNT_SUSPENDED: the support contact, and sign-out (docs/03-errors.md section 3). */
export const SuspendedScreen = ({ onSignOut }: { onSignOut: () => void }) => {
  const { t } = useTranslation();
  const config = useQuery(appConfigQuery);
  return (
    <main className="mx-auto w-full max-w-[720px] px-4 py-12">
      <h1 className="font-display text-[28px] font-semibold">{t('suspended.title')}</h1>
      <p className="mt-4 text-mute">{t('suspended.body')}</p>
      {config.isSuccess && (
        <p className="mt-4" dir="ltr">
          <a className="underline" href={`mailto:${config.data.supportEmail}`}>
            {config.data.supportEmail}
          </a>
        </p>
      )}
      <Button className="mt-8" onClick={onSignOut}>
        {t('settings.signOut')}
      </Button>
    </main>
  );
};
