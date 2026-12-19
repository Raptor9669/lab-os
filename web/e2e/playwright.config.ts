import { defineConfig, devices } from '@playwright/test';

/**
 * End-to-end tests of the staff web as staff use it: through the real server, the real database
 * and the real Keycloak, from `./dev up`. They sign in as the demo staff and use the demo tenant.
 * The sign-in project signs in the staff the journeys need once, with a one-time code
 * (tests/staff.setup.ts), and the agent project builds the Lab Connect agent they run
 * (tests/agent.setup.ts).
 *
 * With LABOS_E2E_BASE_URL unset, Playwright starts the server itself, or uses one already
 * running on port 8080. The server serves the built staff web, so build it first.
 */
const external = process.env['LABOS_E2E_BASE_URL'];
const baseURL = external ?? 'http://localhost:8080';
const ci = Boolean(process.env['CI']);

export default defineConfig({
  testDir: 'tests',
  fullyParallel: true,
  forbidOnly: ci,
  // A flaky end-to-end test is a bug to fix, not to retry until it passes.
  retries: 0,
  // The requirement reporter writes the journeys' [REQ-…] results for the validation pack (ADR-095).
  reporter: [
    ...(ci ? ([['github'], ['html', { open: 'never' }]] as const) : ([['list']] as const)),
    ['./tests/support/requirement-reporter.ts'],
  ],
  use: {
    baseURL,
    locale: 'en-IN',
    timezoneId: 'Asia/Kolkata',
    trace: 'retain-on-failure',
    screenshot: 'only-on-failure',
  },
  projects: [
    { name: 'sign-in', testMatch: /staff\.setup\.ts$/, use: { ...devices['Desktop Chrome'] } },
    { name: 'agent', testMatch: /agent\.setup\.ts$/ },
    {
      name: 'chromium',
      testMatch: /\.spec\.ts$/,
      use: { ...devices['Desktop Chrome'] },
      dependencies: ['sign-in', 'agent'],
    },
  ],
  ...(external === undefined
    ? {
        webServer: {
          command: './gradlew :server:bootRun',
          cwd: '../..',
          url: `${baseURL}/actuator/health`,
          reuseExistingServer: !ci,
          timeout: 180_000,
          stdout: 'ignore',
          stderr: 'pipe',
        },
      }
    : {}),
});
