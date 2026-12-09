import { useTranslation } from 'react-i18next';
import { changeLanguage } from '../i18n';
import { LANGUAGES, isLanguage } from '../i18n/language';

/**
 * The interface language. The selected item is marked by weight and a filled background, never by a coloured line
 * (frontend guide section 2.2). Each name is written in its own language and script.
 */
export const LanguageSwitcher = () => {
  const { t, i18n } = useTranslation();
  return (
    <div role="radiogroup" aria-label={t('language.label')} className="flex gap-1 rounded-[8px] border border-rule p-1">
      {LANGUAGES.map((language) => {
        const selected = i18n.language === language;
        return (
          <button
            key={language}
            type="button"
            role="radio"
            aria-checked={selected}
            lang={language}
            dir="auto"
            onClick={() => {
              if (isLanguage(language)) {
                void changeLanguage(language);
              }
            }}
            className={`min-h-11 min-w-11 rounded-[6px] px-3 text-[13px] ${
              selected ? 'bg-wash font-semibold text-ink' : 'font-medium text-mute hover:text-ink'
            }`}
          >
            {t(`language.${language}`)}
          </button>
        );
      })}
    </div>
  );
};
