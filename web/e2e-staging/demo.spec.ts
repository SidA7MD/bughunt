import { expect, test, type Page } from '@playwright/test';

// The jury demo (method/demo-script.md) on the production build, network throttled to 3G (method/phases.md, phase 7).
// The stub AI provider judges MATCH only with [stub-match] and accepts a correction only with [stub-fixed]. Any
// console error or Content-Security-Policy violation fails the run: the strict headers must not break the app.

/** Chrome's "Slow 3G" profile: 400 ms round trip, 400 kbit/s each way. */
const throttleTo3G = async (page: Page) => {
  const cdp = await page.context().newCDPSession(page);
  await cdp.send('Network.enable');
  await cdp.send('Network.emulateNetworkConditions', {
    offline: false,
    latency: 400,
    downloadThroughput: (400 * 1024) / 8,
    uploadThroughput: (400 * 1024) / 8,
  });
};

const watchForErrors = async (page: Page): Promise<string[]> => {
  const errors: string[] = [];
  page.on('console', (message) => {
    if (message.type() === 'error') errors.push(`console: ${message.text()}`);
  });
  page.on('pageerror', (error) => errors.push(`page: ${error.message}`));
  await page.exposeFunction('reportViolation', (text: string) => errors.push(`csp: ${text}`));
  await page.addInitScript(() => {
    document.addEventListener('securitypolicyviolation', (event) => {
      void (window as unknown as { reportViolation: (text: string) => Promise<void> }).reportViolation(
        `${event.violatedDirective} ${event.blockedURI}`,
      );
    });
  });
  return errors;
};

const send = async (page: Page, text: string) => {
  await page.getByLabel('Your message').fill(text);
  await page.getByRole('button', { name: 'Send' }).click();
};

test('plays the demo hunt from sign-in to the report on 3G', async ({ page }) => {
  const errors = await watchForErrors(page);
  await throttleTo3G(page);
  await page.addInitScript(() => {
    window.localStorage.setItem('bughunt.language', 'en');
  });

  const started = Date.now();
  await page.goto('/');
  await expect(page.getByRole('heading', { level: 1 })).toHaveText('Sign in');
  const firstScreen = Date.now() - started;
  await page.getByLabel('E-mail address').fill(`demo-${Date.now()}@example.test`);
  await page.getByRole('button', { name: 'Continue' }).click();

  await page.getByRole('link', { name: 'Start a hunt' }).click();
  await page.getByRole('radio', { name: 'Programming' }).click();
  await page.getByRole('radio', { name: 'Variables and references' }).click();
  await page.getByRole('radio', { name: /Easy/ }).click();
  await page.getByRole('radio', { name: 'English' }).click();
  await page.getByRole('button', { name: 'Meet the student' }).click();
  await expect(page.getByRole('img', { name: 'Hidden bug' })).toBeVisible();

  await send(page, 'If I write b = a and then b.append(4), what is in a?');
  await expect(page.getByText('Hmm, I am not sure I follow. Can you show me an example?')).toBeVisible();

  await page.getByRole('button', { name: 'Name the bug' }).click();
  await page
    .getByRole('dialog', { name: 'Name the bug' })
    .getByRole('textbox')
    .fill('You think b = a makes a separate copy of the list [stub-match]');
  await page.getByRole('button', { name: 'Check my diagnosis' }).click();
  await expect(page.getByText('You found it. Now fix it: explain why it is wrong.')).toBeVisible();

  await send(page, 'Both names point to the same list, so append changes it for a too [stub-fixed]');
  await expect(page.getByText('It understood.')).toBeVisible();
  await expect(page.getByText('Oh! Now I see where I went wrong. Thank you!')).toBeVisible();

  await page.getByRole('link', { name: 'See the debrief' }).click();
  await expect(page.getByText('What the student believed')).toBeVisible();
  await page.getByRole('link', { name: 'Report' }).click();
  await expect(page.getByRole('heading', { level: 1 })).toHaveText('My report');

  test.info().annotations.push({ type: 'first screen on 3G', description: `${firstScreen} ms` });
  expect(errors).toEqual([]);
});

test('publishes no source map: the repository is private', async ({ request }) => {
  const page = await request.get('/');
  const entry = /src="(\/assets\/app-[^"]+\.js)"/.exec(await page.text())?.[1];
  expect(entry).toBeDefined();

  const bundle = await request.get(entry ?? '');
  expect(await bundle.text()).not.toContain('sourceMappingURL');
  expect((await request.get(`${entry ?? ''}.map`)).status()).toBe(404);
});
