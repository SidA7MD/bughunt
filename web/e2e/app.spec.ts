import AxeBuilder from '@axe-core/playwright';
import { expect, test, type Page } from '@playwright/test';

// End to end against the Prism mock, which answers the contract's examples: the signed-in account is French
// (signIn example), updateMe answers Arabic, getAppConfig gives 20 turns and 10 hunts a day.
const signInTexts = {
  ar: { dir: 'rtl', title: 'تسجيل الدخول', email: 'البريد الإلكتروني', submit: 'متابعة' },
  fr: { dir: 'ltr', title: 'Connexion', email: 'Adresse e-mail', submit: 'Continuer' },
  en: { dir: 'ltr', title: 'Sign in', email: 'E-mail address', submit: 'Continue' },
} as const;

const openIn = async (page: Page, language: string, path = '/') => {
  await page.addInitScript((value) => {
    window.localStorage.setItem('bughunt.language', value);
  }, language);
  await page.goto(path);
};

const expectAccessible = async (page: Page) => {
  const result = await new AxeBuilder({ page }).withTags(['wcag2a', 'wcag2aa', 'wcag22aa']).analyze();
  expect(result.violations).toEqual([]);
};

for (const [language, text] of Object.entries(signInTexts)) {
  test(`shows the sign-in screen in ${language}`, async ({ page }) => {
    await openIn(page, language);

    await expect(page).toHaveURL(/\/sign-in/);
    await expect(page.locator('html')).toHaveAttribute('lang', language);
    await expect(page.locator('html')).toHaveAttribute('dir', text.dir);
    await expect(page.getByRole('heading', { level: 1 })).toHaveText(text.title);
    await expect(page.getByLabel(text.email)).toBeVisible();
    await expectAccessible(page);
  });
}

test('signs in and shows getAppConfig in the account language', async ({ page }) => {
  await openIn(page, 'en');
  const signIn = page.waitForRequest((request) => request.url().endsWith('/v1/auth/sign-ins'));

  await page.getByLabel('E-mail address').fill('learner@example.com');
  await page.getByRole('button', { name: 'Continue' }).click();

  const body = (await signIn).postDataJSON() as { email: string; device: { platform: string } };
  expect(body.email).toBe('learner@example.com');
  expect(body.device.platform).toBe('WEB');
  await expect(page).toHaveURL(/\/$/);
  await expect(page.locator('html')).toHaveAttribute('lang', 'fr');
  await expect(page.getByText('20 messages pour enseigner')).toBeVisible();
  await expect(page.getByText('10 parties par jour')).toBeVisible();
  await expectAccessible(page);
});

test('changes the language in settings, then signs out', async ({ page }) => {
  await openIn(page, 'en');
  await page.getByLabel('E-mail address').fill('learner@example.com');
  await page.getByRole('button', { name: 'Continue' }).click();
  await page.getByRole('link', { name: 'Paramètres' }).click();

  await expect(page.getByText('learner@example.com')).toBeVisible();
  const update = page.waitForRequest((request) => request.method() === 'PATCH');
  await page.getByRole('radio', { name: 'العربية' }).click();

  expect((await update).headers()['if-match']).toBe('"4"');
  await expect(page.locator('html')).toHaveAttribute('dir', 'rtl');
  await expect(page.getByRole('heading', { level: 1 })).toHaveText('الإعدادات');
  await expectAccessible(page);

  await page.getByRole('button', { name: 'تسجيل الخروج' }).click();
  await expect(page).toHaveURL(/\/sign-in/);
});

test('sends a signed-out visitor to sign-in and back afterwards', async ({ page }) => {
  await openIn(page, 'en', '/settings');

  await expect(page).toHaveURL(/\/sign-in\?redirect=/);
  await page.getByLabel('E-mail address').fill('learner@example.com');
  await page.getByRole('button', { name: 'Continue' }).click();

  await expect(page).toHaveURL(/\/settings$/);
});

test('starts a hunt and opens the hunt screen with the actions the server allows', async ({ page }) => {
  await openIn(page, 'en');
  await page.getByLabel('E-mail address').fill('learner@example.com');
  await page.getByRole('button', { name: 'Continue' }).click();
  await page.getByRole('link', { name: 'Commencer une partie' }).click();

  await page.getByRole('radio', { name: 'Programmation' }).click();
  await page.getByRole('radio', { name: 'Variables et références' }).click();
  await page.getByRole('radio', { name: /Facile/ }).click();
  await page.getByRole('radio', { name: 'Français' }).click();
  await expectAccessible(page);
  const create = page.waitForRequest((request) => request.method() === 'POST' && request.url().endsWith('/v1/hunts'));
  await page.getByRole('button', { name: "Rencontrer l'élève" }).click();

  const request = await create;
  expect(request.headers()['idempotency-key']).toMatch(/^[0-9a-f-]{36}$/);
  await expect(page).toHaveURL(/\/hunts\/0194b1c2-3d41-7f61-9c04-d4e5f6071801$/);
  await expect(page.getByText('Expliquez, questionnez, et repérez ce qui cloche.')).toBeVisible();
  await expect(page.getByText('Sûr de lui')).toBeVisible();
  await expect(page.getByRole('button', { name: "Nommer l'erreur" })).toBeVisible();
  await expect(page.getByRole('img', { name: 'Erreur cachée' })).toBeVisible();
  await expectAccessible(page);
});

test('reads the gap report, then the debrief of a resolved hunt', async ({ page }) => {
  await openIn(page, 'en');
  await page.getByLabel('E-mail address').fill('learner@example.com');
  await page.getByRole('button', { name: 'Continue' }).click();
  await page.getByRole('link', { name: 'Bilan' }).click();

  await expect(page.getByRole('heading', { level: 1 })).toHaveText('Mon bilan');
  const blindSpots = page.getByRole('region', { name: 'Angle mort' });
  await expect(blindSpots.getByText('Correlation proves causation')).toBeVisible();
  await expect(blindSpots.getByRole('img', { name: 'Erreur trouvée' })).toBeVisible();
  await expectAccessible(page);

  await page.goto('/hunts/0194b1c2-3d41-7f61-9c04-d4e5f6071801/debrief');
  await expect(page.getByRole('heading', { name: /Assignment copies the list/ })).toBeVisible();
  await expect(page.getByText('154', { exact: true })).toBeVisible();
  await expectAccessible(page);
});

test('joins a class with a consent choice, then reads the instructor screens', async ({ page }) => {
  await openIn(page, 'en');
  await page.getByLabel('E-mail address').fill('learner@example.com');
  await page.getByRole('button', { name: 'Continue' }).click();
  await page.getByRole('link', { name: 'Classes' }).click();

  await expect(page.getByText('INF101 Group B')).toBeVisible();
  await expect(page.getByRole('radio', { name: "Partager mes totaux avec l'enseignant" })).toBeVisible();
  await expectAccessible(page);

  // A reload starts again from the language stored on this device (English here).
  await page.goto('/teach');
  await expect(page.getByRole('heading', { level: 1 })).toHaveText('My misconceptions');
  await expectAccessible(page);

  await page.goto('/teach/misconceptions/0194b1c2-7181-7da5-9a08-18293a4b5c01');
  await expect(page.getByRole('complementary', { name: 'Ready for review' })).toBeVisible();
  await expectAccessible(page);

  await page.goto('/teach/classes/0194b1c2-8291-7eb6-8b09-293a4b5c6d01');
  await expect(page.getByText('K7Q2MX')).toBeVisible();
  await expectAccessible(page);
});
