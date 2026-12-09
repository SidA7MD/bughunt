import { defineConfig, devices } from '@playwright/test';

// End to end against the Prism mock generated from the contract (frontend guide section 14).
// The built application is served by `vite preview`, which proxies /v1 to the mock: same origin, no CORS.
export default defineConfig({
  testDir: 'e2e',
  fullyParallel: true,
  forbidOnly: !!process.env.CI,
  retries: 0,
  reporter: process.env.CI ? [['list'], ['html', { open: 'never' }]] : 'list',
  use: { baseURL: 'http://127.0.0.1:4173', trace: 'retain-on-failure' },
  projects: [{ name: 'chromium', use: { ...devices['Desktop Chrome'] } }],
  webServer: [
    {
      command: 'npm run mock',
      url: 'http://127.0.0.1:4010/v1/subjects',
      reuseExistingServer: !process.env.CI,
      timeout: 60_000,
      // Prism answers 422 here (headers missing): any answer means it is up.
      ignoreHTTPSErrors: true,
    },
    {
      command: 'npx vite preview',
      url: 'http://127.0.0.1:4173',
      reuseExistingServer: !process.env.CI,
      timeout: 60_000,
    },
  ],
});
