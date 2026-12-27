import { defineConfig, devices } from '@playwright/test'

/**
 * Browser journey against a running stack (the local Compose stack by default, which is the
 * real two-instance system). It signs up a fan, so do not point it at the live link.
 *   E2E_BASE_URL=http://localhost npm run e2e
 */
export default defineConfig({
  testDir: 'e2e',
  testMatch: '**/*.e2e.ts',
  timeout: 60_000,
  expect: { timeout: 10_000 },
  reporter: [['list']],
  outputDir: 'test-results',
  use: {
    baseURL: process.env.E2E_BASE_URL ?? 'http://localhost',
    trace: 'retain-on-failure',
  },
  projects: [
    {
      name: 'mobile-360',
      // Full Chromium (new headless), not the headless shell: it has notifications for the push test.
      use: { ...devices['Desktop Chrome'], channel: 'chromium', viewport: { width: 360, height: 780 }, hasTouch: true },
    },
  ],
})
