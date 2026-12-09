import i18next from 'i18next';
import ICU from 'i18next-icu';
import { initReactI18next } from 'react-i18next';
import ar from './ar.json';
import en from './en.json';
import fr from './fr.json';
import { applyLanguage, formattingLocale, type Language } from './language';

export const resources = { ar, fr, en } as const;

/** i18next with ICU messages: plurals per language, Arabic's six forms included, Western digits everywhere. */
export const setUpI18n = async (language: Language): Promise<typeof i18next> => {
  applyLanguage(language);
  await i18next
    .use(new ICU({ parseLngForICU: formattingLocale }))
    .use(initReactI18next)
    .init({
      lng: language,
      fallbackLng: false,
      supportedLngs: ['ar', 'fr', 'en'],
      resources: {
        ar: { translation: ar },
        fr: { translation: fr },
        en: { translation: en },
      },
      interpolation: { escapeValue: false },
      returnNull: false,
    });
  return i18next;
};

export const changeLanguage = async (language: Language): Promise<void> => {
  applyLanguage(language);
  await i18next.changeLanguage(language);
};
