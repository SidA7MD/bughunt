import type { ButtonHTMLAttributes } from 'react';

type Props = ButtonHTMLAttributes<HTMLButtonElement> & { variant?: 'primary' | 'outline' };

/** One primary action per screen: filled ink. Everything else: outline. Never red (frontend guide section 2.2). */
export const Button = ({ variant = 'outline', className = '', type = 'button', ...rest }: Props) => {
  const look =
    variant === 'primary'
      ? 'bg-ink text-paper border-ink hover:opacity-90'
      : 'bg-paper text-ink border-rule hover:bg-wash';
  return (
    <button
      type={type}
      className={`min-h-11 min-w-11 rounded-[8px] border px-4 py-2 font-medium ${look} ${className}`}
      {...rest}
    />
  );
};
