import { IntlMessageFormat } from 'intl-messageformat';
import { describe, expect, it } from 'vitest';
import ar from './ar.json';
import en from './en.json';
import fr from './fr.json';
import { formattingLocale } from './language';

type Tree = { [key: string]: string | Tree };

const flatten = (tree: Tree, prefix = ''): Record<string, string> =>
  Object.entries(tree).reduce<Record<string, string>>((all, [key, value]) => {
    const path = prefix === '' ? key : `${prefix}.${key}`;
    return typeof value === 'string' ? { ...all, [path]: value } : { ...all, ...flatten(value, path) };
  }, {});

const files = { ar: flatten(ar), fr: flatten(fr), en: flatten(en) };

describe('translations', () => {
  it('have exactly the same keys in Arabic, French and English', () => {
    const english = Object.keys(files.en).sort();
    expect(Object.keys(files.fr).sort()).toEqual(english);
    expect(Object.keys(files.ar).sort()).toEqual(english);
  });

  it('are all valid ICU messages with no empty text', () => {
    for (const [language, messages] of Object.entries(files)) {
      for (const [key, message] of Object.entries(messages)) {
        expect(message.trim(), `${language} ${key}`).not.toBe('');
        expect(() => new IntlMessageFormat(message, formattingLocale(language)), `${language} ${key}`).not.toThrow();
      }
    }
  });

  it('define the six Arabic plural forms in every Arabic count message', () => {
    const plurals = Object.entries(files.ar).filter(([, message]) => message.includes(', plural,'));
    expect(plurals.length).toBeGreaterThan(0);
    for (const [key, message] of plurals) {
      for (const form of ['zero', 'one', 'two', 'few', 'many', 'other']) {
        expect(message, `ar ${key}`).toMatch(new RegExp(`\\b${form} \\{`));
      }
    }
  });

  it('write numbers with Western digits in all three languages', () => {
    for (const [language, messages] of Object.entries(files)) {
      const text = new IntlMessageFormat(messages['start.turns'] ?? '', formattingLocale(language)).format({
        count: 2000,
      });
      // Only the separator differs by language (comma, narrow space); the digits are always 0 to 9.
      expect(String(text).replace(/[^0-9]/g, ''), language).toBe('2000');
      expect(String(text), language).not.toMatch(/[٠-٩۰-۹]/);
    }
  });
});
