import AxeBuilder from '@axe-core/playwright';
import { expect, test, type Page } from '@playwright/test';

// The administration entry, served on a host starting with `admin.` (vite.config.ts), against the Prism mock.
// The getMe example is a learner: the tests that need an administrator add the ADMIN role to its answer.
const ADMIN = 'http://admin.localhost:4173';

test.use({ launchOptions: { args: ['--host-resolver-rules=MAP admin.localhost 127.0.0.1'] } });

const texts = {
  ar: {
    dir: 'rtl',
    email: 'البريد الإلكتروني',
    continue: 'متابعة',
    queue: 'قائمة المراجعة',
    approve: 'الموافقة والنشر',
    submit: 'تأكيد القرار',
  },
  fr: {
    dir: 'ltr',
    email: 'Adresse e-mail',
    continue: 'Continuer',
    queue: 'File de relecture',
    approve: 'Approuver et publier',
    submit: 'Confirmer la décision',
  },
  en: {
    dir: 'ltr',
    email: 'E-mail address',
    continue: 'Continue',
    queue: 'Review queue',
    approve: 'Approve and publish',
    submit: 'Confirm the decision',
  },
} as const;

type Language = keyof typeof texts;

const expectAccessible = async (page: Page) => {
  const result = await new AxeBuilder({ page }).withTags(['wcag2a', 'wcag2aa', 'wcag22aa']).analyze();
  expect(result.violations).toEqual([]);
};

const asAdministrator = async (page: Page) => {
  await page.route('**/v1/me', async (route) => {
    if (route.request().method() !== 'GET') {
      await route.fallback();
      return;
    }
    // The browser maps admin.localhost to 127.0.0.1; this request leaves from Node, which does not.
    const response = await route.fetch({ url: route.request().url().replace('admin.localhost', '127.0.0.1') });
    const account = (await response.json()) as Record<string, unknown>;
    await route.fulfill({ response, json: { ...account, roles: ['LEARNER', 'ADMIN'] } });
  });
};

/** Stands in for the Cloudflare Access edge, which adds its token to every request of the admin host. */
const behindAccess = async (page: Page) => {
  await page.route('**/v1/admin/**', async (route) => {
    await route.continue({
      headers: { ...route.request().headers(), 'cf-access-jwt-assertion': 'e2e-access-placeholder' },
    });
  });
};

/** Signs in on the admin host, then reloads so the screens follow the language stored on this device. */
const signIn = async (page: Page, language: Language) => {
  await behindAccess(page);
  await page.addInitScript((value) => {
    window.localStorage.setItem('bughunt.language', value);
  }, language);
  await page.goto(`${ADMIN}/`);
  await expect(page).toHaveURL(/\/sign-in/);
  await page.getByLabel(texts[language].email).fill('admin@example.com');
  await page.getByRole('button', { name: texts[language].continue }).click();
  await expect(page).toHaveURL(/\/reviews$/);
  await page.reload();
};

for (const language of Object.keys(texts) as Language[]) {
  test(`approves a misconception from the review queue in ${language}`, async ({ page }) => {
    const text = texts[language];
    await asAdministrator(page);
    await signIn(page, language);

    await expect(page.locator('html')).toHaveAttribute('lang', language);
    await expect(page.locator('html')).toHaveAttribute('dir', text.dir);
    await expect(page.getByRole('heading', { level: 1 })).toHaveText(text.queue);
    await expectAccessible(page);

    await page.getByRole('link', { name: 'Assignment copies the list' }).click();
    await expect(page.getByRole('heading', { level: 1 })).toHaveText('Assignment copies the list');
    await expect(page.getByRole('radio', { name: text.approve })).toBeChecked();
    await expectAccessible(page);

    const decision = page.waitForRequest((request) => request.url().endsWith('/review-decisions'));
    await page.getByRole('button', { name: text.submit }).click();

    const request = await decision;
    expect(request.headers()['idempotency-key']).toMatch(/^[0-9a-f-]{36}$/);
    expect(request.postDataJSON()).toEqual({ decision: 'APPROVE', rejectionReason: null, comment: null });
    await expect(page).toHaveURL(/\/reviews$/);
  });
}

test('reads every administration screen', async ({ page }) => {
  await asAdministrator(page);
  await signIn(page, 'en');

  await page.getByRole('link', { name: 'Reported replies' }).click();
  await expect(page.getByRole('heading', { level: 1 })).toHaveText('Reported replies');
  await expect(page.getByText('Turn 5')).toBeVisible();
  await expectAccessible(page);

  await page.getByRole('link', { name: 'Accounts', exact: true }).click();
  await expect(page.getByRole('heading', { level: 1 })).toHaveText('Accounts');
  await expectAccessible(page);
  await page.getByRole('link', { name: 'a.mint.ahmed@univ-example.mr' }).click();
  await expect(page).toHaveURL(/\/accounts\/0194b1c2-0a12-7c3e-8f01-a1b2c3d4e502$/);
  await expect(page.getByRole('checkbox', { name: 'Instructor' })).toBeChecked();
  await expectAccessible(page);

  await page.getByRole('link', { name: 'Settings' }).click();
  await expect(page.getByRole('heading', { level: 1 })).toHaveText('Settings');
  await expect(page.getByLabel('S-01 Turns per hunt')).toHaveValue('20');
  await expectAccessible(page);

  await page.getByRole('link', { name: 'Audit log' }).click();
  await expect(page.getByRole('heading', { level: 1 })).toHaveText('Audit log');
  await expect(page.getByText('Shorter hunts for the jury demo.')).toBeVisible();
  await expectAccessible(page);
});

test('tells an account without the ADMIN role that it is not an administrator', async ({ page }) => {
  await signIn(page, 'en');

  await expect(page.getByRole('alert')).toHaveText(
    'This account is not an administrator. Another administrator can grant the role.',
  );
  await expectAccessible(page);
});
