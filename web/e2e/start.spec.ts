import AxeBuilder from '@axe-core/playwright';
import { expect, test, type Page } from '@playwright/test';

// Phase 1 exit criterion: the web application calls getAppConfig on the mock and shows it in Arabic (RTL), French
// and English. The mock answers the contract's example: 20 turns, 3 attempts, 3 hints, 10 hunts a day, 3 active.
const expectations = {
  ar: { dir: 'rtl', title: 'علّم زميلًا مخطئًا', turns: '20 رسالة للشرح', daily: '10 جولات يوميًا' },
  fr: {
    dir: 'ltr',
    title: 'Enseignez à un camarade qui se trompe',
    turns: '20 messages pour enseigner',
    daily: '10 parties par jour',
  },
  en: { dir: 'ltr', title: 'Teach a classmate who is wrong', turns: '20 messages to teach', daily: '10 hunts a day' },
} as const;

const openIn = async (page: Page, language: string) => {
  await page.addInitScript((value) => {
    window.localStorage.setItem('bughunt.language', value);
  }, language);
  const config = page.waitForResponse((response) => response.url().endsWith('/v1/app/config'));
  await page.goto('/');
  return await config;
};

for (const [language, expected] of Object.entries(expectations)) {
  test(`shows getAppConfig from the mock in ${language}`, async ({ page }) => {
    const config = await openIn(page, language);

    expect(config.status()).toBe(200);
    const request = config.request();
    expect(request.headers()['x-app-platform']).toBe('WEB');
    expect(request.headers()['x-app-version']).toMatch(/^\d+\.\d+\.\d+$/);

    await expect(page.locator('html')).toHaveAttribute('lang', language);
    await expect(page.locator('html')).toHaveAttribute('dir', expected.dir);
    await expect(page.getByRole('heading', { level: 1 })).toHaveText(expected.title);
    await expect(page.getByText(expected.turns)).toBeVisible();
    await expect(page.getByText(expected.daily)).toBeVisible();
    await expect(page.locator('body')).not.toContainText(/[٠-٩۰-۹]/);

    const accessibility = await new AxeBuilder({ page }).withTags(['wcag2a', 'wcag2aa', 'wcag22aa']).analyze();
    expect(accessibility.violations).toEqual([]);
  });
}

test('switches language and direction without reloading', async ({ page }) => {
  await openIn(page, 'en');
  await expect(page.getByText(expectations.en.turns)).toBeVisible();

  await page.getByRole('radio', { name: 'العربية' }).click();

  await expect(page.locator('html')).toHaveAttribute('dir', 'rtl');
  await expect(page.getByText(expectations.ar.turns)).toBeVisible();
  await expect(page.getByRole('radio', { name: 'العربية' })).toHaveAttribute('aria-checked', 'true');
});
