import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { formattingLocale } from '../../i18n/language';
import { Button } from '../../ui/Button';

/** Date and time in the interface language, Western digits (frontend guide section 9.1). */
export const useDateTime = () => {
  const { i18n } = useTranslation();
  const format = new Intl.DateTimeFormat(formattingLocale(i18n.language), { dateStyle: 'medium', timeStyle: 'short' });
  return (iso: string): string => format.format(new Date(iso));
};

/** Page cursors of a list read newest or oldest first: the first page has none, each next page the previous cursor. */
export const useCursors = () => {
  const [cursors, setCursors] = useState<string[]>([]);
  return {
    cursor: cursors.at(-1),
    hasPrevious: cursors.length > 0,
    next: (cursor: string) => {
      setCursors((all) => [...all, cursor]);
    },
    previous: () => {
      setCursors((all) => all.slice(0, -1));
    },
  };
};

type PagerProps = {
  hasPrevious: boolean;
  nextCursor: string | null;
  onPrevious: () => void;
  onNext: (c: string) => void;
};

export const Pager = ({ hasPrevious, nextCursor, onPrevious, onNext }: PagerProps) => {
  const { t } = useTranslation();
  if (!hasPrevious && nextCursor === null) {
    return null;
  }
  return (
    <div className="mt-4 flex gap-2">
      <Button disabled={!hasPrevious} onClick={onPrevious}>
        {t('admin.previous')}
      </Button>
      <Button
        disabled={nextCursor === null}
        onClick={() => {
          if (nextCursor !== null) {
            onNext(nextCursor);
          }
        }}
      >
        {t('admin.next')}
      </Button>
    </div>
  );
};

/** A reason is required by every administration write and recorded in the audit log (frontend guide section 7.3). */
export const REASON_MIN = 5;
export const REASON_MAX = 500;

export const reasonIsValid = (reason: string): boolean =>
  reason.trim().length >= REASON_MIN && reason.trim().length <= REASON_MAX;

export const ReasonField = ({ value, onChange }: { value: string; onChange: (value: string) => void }) => {
  const { t } = useTranslation();
  const id = useId();
  const hintId = useId();
  return (
    <div className="mt-6">
      <label htmlFor={id} className="block font-medium">
        {t('admin.reason')}
      </label>
      <textarea
        id={id}
        dir="auto"
        rows={2}
        maxLength={REASON_MAX}
        required
        aria-describedby={hintId}
        value={value}
        onChange={(event) => {
          onChange(event.target.value);
        }}
        className="mt-1 block w-full rounded-[8px] border border-rule bg-paper px-3 py-2 text-ink"
      />
      <p id={hintId} className="mt-1 text-[13px] text-mute">
        {t('admin.reasonHint')}
      </p>
    </div>
  );
};

/** The confirmation line that repeats what will change before any write (frontend guide section 7.3). */
export const Confirmation = ({ changes }: { changes: string[] }) => {
  const { t } = useTranslation();
  return (
    <p className="mt-4 font-medium" aria-live="polite">
      {changes.length === 0 ? t('admin.nothing') : t('admin.changes', { changes: changes.join(', ') })}
    </p>
  );
};

export const TABLE = 'w-full border-collapse text-start text-[14px]';
export const HEAD = 'border-b border-rule py-2 pe-4 text-start font-semibold';
export const CELL = 'border-b border-rule py-2 pe-4 align-top';
