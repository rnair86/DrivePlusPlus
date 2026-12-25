import { defineConfig, devices } from '@playwright/test'

// Runs against the local stack: the office container behind Traefik.
export default defineConfig({
  testDir: './e2e',
  use: {
    baseURL: process.env.BASE_URL ?? 'http://office.localhost:11000',
    trace: 'retain-on-failure',
  },
  // The installed Chrome, so there is no browser to download.
  projects: [{ name: 'chrome', use: { ...devices['Desktop Chrome'], channel: 'chrome' } }],
})
