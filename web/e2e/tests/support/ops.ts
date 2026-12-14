import { expect, type Page } from '@playwright/test';

import { demoAuthenticatorKey } from './one-time-code';
import { enterOneTimeCode } from './staff';

/**
 * The ops console, on its own local host (ADR-035): another site than the staff web's localhost,
 * served by the same server.
 */
export const OPS_CONSOLE_URL = process.env['LABOS_E2E_OPS_URL'] ?? 'http://127.0.0.1:8080';

/** The demo operator in infra/keycloak/ops-realm.json, with the demo authenticator. */
const OPERATOR = { username: 'operator', password: 'demo', name: 'Omkar Operator' } as const;

/** Opens the ops console and signs in through the ops realm as the demo operator, with a code. */
export async function signInToOpsConsole(page: Page, path = '/'): Promise<void> {
  await page.goto(new URL(path, OPS_CONSOLE_URL).toString());
  await page.getByLabel('Username or email').fill(OPERATOR.username);
  await page.getByLabel('Password', { exact: true }).fill(OPERATOR.password);
  await page.getByRole('button', { name: 'Sign In' }).click();
  await enterOneTimeCode(page, `ops:${OPERATOR.username}`, demoAuthenticatorKey(), 'Sign In');
  await expect(page.getByText(`Signed in as ${OPERATOR.name}`)).toBeVisible();
}
