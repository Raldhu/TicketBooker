import { defineConfig, devices } from '@playwright/test'

export default defineConfig({
  testDir: 'tests',
  fullyParallel: true,
  workers: process.env.CI ? 2 : 3, // drawing 3D without a graphics card takes a lot of processor
  retries: process.env.CI ? 1 : 0,
  forbidOnly: Boolean(process.env.CI),
  reporter: process.env.CI ? [['github'], ['list'], ['html', { open: 'never' }]] : 'list',
  timeout: 60_000,
  expect: { timeout: 10_000 },
  use: {
    ...devices['Desktop Chrome'],
    baseURL: 'http://localhost:18080',
    viewport: { width: 1200, height: 800 },
    actionTimeout: 15_000,
    channel: process.env.PLAYWRIGHT_CHANNEL, // "chrome" uses the Chrome you have, instead of Playwright's own
    trace: 'retain-on-failure',
    screenshot: 'only-on-failure',
  },
  projects: [
    { name: '3d', testMatch: 'stadium.spec.ts', use: { launchOptions: { args: ['--enable-unsafe-swiftshader', '--use-angle=swiftshader', '--ignore-gpu-blocklist'] } } },
    // Everything else can be done from the panel. Without the 3D view that's several times faster.
    { name: 'site', testIgnore: 'stadium.spec.ts', use: { launchOptions: { args: ['--disable-3d-apis'] } } },
  ],
  webServer: [
    { command: './gradlew :server:e2eServer --console=plain', cwd: '..', url: 'http://127.0.0.1:18081/health', timeout: 180_000, gracefulShutdown: { signal: 'SIGTERM', timeout: 5000 } },
    { command: 'npx firebase emulators:start --only auth --project demo-ticketbooker', url: 'http://127.0.0.1:19099', timeout: 60_000, gracefulShutdown: { signal: 'SIGTERM', timeout: 5000 } },
  ],
})
