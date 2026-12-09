import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ApiError } from '../api/fetcher';
import { Button } from './Button';

type Props = { error: unknown; offline: boolean; onRetry: () => void };

const KNOWN = new Set([
  'APP_VERSION_UNSUPPORTED',
  'INTERNAL_ERROR',
  'MALFORMED_REQUEST',
  'NOT_FOUND',
  'RATE_LIMITED',
  'SERVICE_UNAVAILABLE',
  'VALIDATION_FAILED',
]);

/**
 * A failed screen: the translated code, never the server's text; the trace id for support on unexpected errors.
 * Errors are ink with an icon, never red alone (frontend guide sections 2.2 and 10).
 */
export const ErrorPanel = ({ error, offline, onRetry }: Props) => {
  const { t } = useTranslation();
  const [copied, setCopied] = useState(false);
  const code = error instanceof ApiError && KNOWN.has(error.code) ? error.code : 'INTERNAL_ERROR';
  const traceId = error instanceof ApiError ? error.traceId : undefined;

  const copy = async () => {
    if (traceId === undefined) {
      return;
    }
    try {
      await navigator.clipboard.writeText(traceId);
      setCopied(true);
    } catch {
      setCopied(false);
    }
  };

  return (
    <section role="alert" className="rounded-[12px] border border-rule p-6">
      <p className="flex items-start gap-3 font-semibold">
        <span
          aria-hidden="true"
          className="inline-flex size-6 shrink-0 items-center justify-center rounded-full border-2 border-ink text-sm"
        >
          !
        </span>
        <span>{offline ? t('state.offline') : t(`errors.${code}`)}</span>
      </p>
      {!offline && traceId !== undefined && code === 'INTERNAL_ERROR' && (
        <p className="mt-3 flex items-center gap-3 text-[13px] text-mute">
          <span dir="ltr">{t('state.traceId', { traceId })}</span>
          <Button className="min-h-8 px-2 py-0 text-[13px]" onClick={() => void copy()}>
            {copied ? t('state.copied') : t('state.copy')}
          </Button>
        </p>
      )}
      <Button variant="primary" className="mt-4" onClick={onRetry}>
        {t('state.retry')}
      </Button>
    </section>
  );
};
