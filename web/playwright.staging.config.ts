import { defineConfig, devices } from '@playwright/test';

// The demo path against the local staging stack (deploy/README.md): the production build behind Caddy, its security
// headers, the real backend and the stub AI provider. Start the stack first; nothing is started from here.
export default defineConfig({
  testDir: 'e2e-staging',
  fullyParallel: false,
  forbidOnly: !!process.env.CI,
  retries: 0,
  timeout: 180_000,
  expect: { timeout: 30_000 },
  reporter: 'list',
  use: { baseURL: process.env.BUGHUNT_STAGING_URL ?? 'http://localhost:8088', trace: 'retain-on-failure' },
  projects: [{ name: 'chromium', use: { ...devices['Desktop Chrome'] } }],
});
