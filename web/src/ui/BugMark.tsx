import { useTranslation } from 'react-i18next';

type Form = 'hidden' | 'pinned' | 'released';

/**
 * The bug mark (frontend guide section 2.6): the only red in the product, always with a text label. Hidden: grey
 * outline with a question mark. Pinned: filled red on a pin line. Released: lifts off the pin and fades (the AHA).
 */
export const BugMark = ({ form, size = 28 }: { form: Form; size?: number }) => {
  const { t } = useTranslation();
  const red = form !== 'hidden';
  return (
    <span role="img" aria-label={t(`hunt.bug.${form}`)} className="inline-flex shrink-0 items-center">
      <svg width={size} height={size} viewBox="0 0 28 28" aria-hidden="true" focusable="false">
        {form !== 'hidden' && <line x1="14" y1="1" x2="14" y2="7" stroke="currentColor" strokeWidth="1.5" />}
        <g className={form === 'released' ? 'bug-released' : undefined}>
          <ellipse
            cx="14"
            cy="16"
            rx="7"
            ry="9"
            fill={red ? 'var(--bug)' : 'none'}
            stroke={red ? 'var(--bug)' : 'var(--mute)'}
            strokeWidth="1.5"
          />
          <circle
            cx="14"
            cy="7.5"
            r="3"
            fill={red ? 'var(--bug)' : 'none'}
            stroke={red ? 'var(--bug)' : 'var(--mute)'}
          />
          <path
            d="M7 13 L2 11 M7 17 L2 17 M7 21 L3 24 M21 13 L26 11 M21 17 L26 17 M21 21 L25 24"
            stroke={red ? 'var(--bug)' : 'var(--mute)'}
            strokeWidth="1.5"
            strokeLinecap="round"
          />
          {form === 'hidden' && (
            <text x="14" y="20" textAnchor="middle" fontSize="10" fontWeight="600" fill="var(--mute)">
              ?
            </text>
          )}
        </g>
      </svg>
    </span>
  );
};
