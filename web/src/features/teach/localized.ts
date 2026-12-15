/** The name in the interface language (frontend guide section 9.1). */
export const localized = (names: { ar: string; fr: string; en: string }, language: string): string =>
  language === 'ar' ? names.ar : language === 'fr' ? names.fr : names.en;
