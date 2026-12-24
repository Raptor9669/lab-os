import { type APIRequestContext, type Browser, expect, type Page } from '@playwright/test';

import { emailTo } from './messages';
import { decodeSecret } from './one-time-code';
import { enterOneTimeCode } from './staff';

/** The staff web, where a newcomer signs in, whatever site the test's own page is on. */
export const STAFF_WEB_URL = process.env['LABOS_E2E_BASE_URL'] ?? 'http://localhost:8080';

export interface Newcomer {
  email: string;
  displayName: string;
  password: string;
}

/**
 * A newcomer, in a browser of their own, follows the link in Keycloak's invitation to set a
 * password, then signs in to the staff web: the first sign-in sets up an authenticator, and the
 * next, with a code from it, lets them in. Returns their page, signed in.
 */
export async function acceptInvitation(
  browser: Browser,
  request: APIRequestContext,
  newcomer: Newcomer,
): Promise<Page> {
  const invitation = await emailTo(request, newcomer.email);
  const link = /https?:\/\/\S+\/login-actions\/action-token\?\S+/.exec(invitation)?.[0];
  expect(link, 'the invitation has a link to set a password').toBeDefined();
  const page = await (await browser.newContext({ locale: 'en-IN', timezoneId: 'Asia/Kolkata' })).newPage();
  await page.goto(link ?? '');
  const proceed = page.getByRole('link', { name: /Click here to proceed/ });
  const newPassword = page.getByLabel('New Password', { exact: true });
  await expect(proceed.or(newPassword)).toBeVisible();
  if (await proceed.isVisible()) await proceed.click();
  await newPassword.fill(newcomer.password);
  await page.getByLabel('Confirm password').fill(newcomer.password);
  await page.getByRole('button', { name: 'Submit' }).click();
  await expect(page.getByText('Your account has been updated.')).toBeVisible();

  await page.goto(STAFF_WEB_URL);
  await page.getByLabel('Username or email').fill(newcomer.email);
  await page.getByRole('button', { name: 'Sign In' }).click();
  await page.getByLabel('Password', { exact: true }).fill(newcomer.password);
  await page.getByRole('button', { name: 'Sign In' }).click();
  await page.getByRole('link', { name: 'Unable to scan?' }).click();
  const key = decodeSecret(await page.locator('#kc-totp-secret-key').innerText());
  await enterOneTimeCode(page, newcomer.email, key, 'Submit');
  await page.getByRole('button', { name: 'Sign in again' }).click();
  await page.getByLabel('Password', { exact: true }).fill(newcomer.password);
  await page.getByRole('button', { name: 'Sign In' }).click();
  await enterOneTimeCode(page, newcomer.email, key, 'Sign In');
  await expect(page.getByText(`Signed in as ${newcomer.displayName}`)).toBeVisible();
  return page;
}
