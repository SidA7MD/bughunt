export const LANGUAGES = ['ar', 'fr', 'en'] as const;
export type Language = (typeof LANGUAGES)[number];

const STORAGE_KEY = 'bughunt.language';
const FALLBACK: Language = 'en';

export const isLanguage = (value: unknown): value is Language =>
  typeof value === 'string' && (LANGUAGES as readonly string[]).includes(value);

/** Arabic is written right to left; French and English left to right. */
export const directionOf = (language: Language): 'rtl' | 'ltr' => (language === 'ar' ? 'rtl' : 'ltr');

/**
 * Western digits in all three languages (frontend guide section 2.4): every formatter gets the `latn`
 * numbering system, which plain `ar` would not use.
 */
export const formattingLocale = (language: string): string => `${language}-u-nu-latn`;

let current: Language = FALLBACK;

export const currentLanguage = (): Language => current;

/** The stored choice, otherwise the first browser language we support, otherwise English. */
export const initialLanguage = (): Language => {
  try {
    const stored = window.localStorage.getItem(STORAGE_KEY);
    if (isLanguage(stored)) {
      return stored;
    }
  } catch {
    // Storage blocked (private window, policy): fall through to the browser languages.
  }
  for (const tag of window.navigator.languages) {
    const base = tag.toLowerCase().split('-')[0];
    if (isLanguage(base)) {
      return base;
    }
  }
  return FALLBACK;
};

/** Sets `<html lang dir>`, remembers the choice, and loads the Arabic fonts only when Arabic is shown. */
export const applyLanguage = (language: Language): void => {
  current = language;
  document.documentElement.lang = language;
  document.documentElement.dir = directionOf(language);
  try {
    window.localStorage.setItem(STORAGE_KEY, language);
  } catch {
    // The choice simply is not remembered.
  }
  if (language === 'ar') {
    void import('./arabicFonts');
  }
};
