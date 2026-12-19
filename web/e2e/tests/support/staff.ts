import { expect, test, type BrowserContext, type Page } from '@playwright/test';
import { createHash } from 'node:crypto';
import { closeSync, mkdirSync, openSync, readdirSync, readFileSync, rmSync } from 'node:fs';
import { join } from 'node:path';

import { demoAuthenticatorKey, oneTimeCode, PERIOD_MS, timeStep } from './one-time-code';

/** The demo staff in infra/keycloak/staff-realm.json, one per standard role, and a newcomer. */
export const demoStaff = {
  admin: 'Anita Admin',
  desk: 'Deepak Desk',
  phlebotomist: 'Pooja Phlebotomist',
  technologist: 'Tarun Technologist',
  signatory: 'Sunita Signatory',
  quality: 'Qasim Quality',
  accounts: 'Arjun Accounts',
  newcomer: 'Naina Newcomer',
} as const;

export type DemoStaff = keyof typeof demoStaff;

/** The staff the setup project signs in once, so journeys start as people returning within a shift. */
export const REMEMBERED_STAFF = ['admin', 'desk', 'signatory', 'technologist'] as const satisfies readonly DemoStaff[];
export type RememberedStaff = (typeof REMEMBERED_STAFF)[number];

/** Every demo staff member's password, in the local Keycloak only. */
const DEMO_PASSWORD = 'demo';

const E2E_ROOT = join(import.meta.dirname, '../..');

/** Where the setup project keeps each remembered sign-in: the browser's cookies, local only. */
export function rememberedSignIn(username: RememberedStaff): string {
  return join(E2E_ROOT, '.auth', `${username}.json`);
}

/**
 * Opens [path] signed in as [username], as someone who signed in earlier in their shift: the
 * setup project's Keycloak session signs them in without the forms, and the server starts a
 * session of this test's own.
 */
export async function signIn(page: Page, username: RememberedStaff, path = '/'): Promise<void> {
  const { cookies } = JSON.parse(readFileSync(rememberedSignIn(username), 'utf8')) as StorageState;
  // Only Keycloak's own cookies: the server session stays this test's own.
  await page.context().addCookies(cookies.filter((cookie) => cookie.path.startsWith('/realms/')));
  await page.goto(path);
  await expect(page.getByText(`Signed in as ${demoStaff[username]}`)).toBeVisible();
}

/**
 * Opens [path] and signs in through every Keycloak form as [username], as a person would:
 * the username first (the realm uses organizations), then the password, then the code from the
 * demo authenticator.
 */
export async function signInThroughKeycloak(
  page: Page,
  username: Exclude<DemoStaff, 'newcomer'>,
  path = '/',
): Promise<void> {
  await page.goto(path);
  await enterUsernameAndPassword(page, username);
  await enterOneTimeCode(page, username, demoAuthenticatorKey(), 'Sign In');
  await expect(page.getByText(`Signed in as ${demoStaff[username]}`)).toBeVisible();
}

/** Fills in Keycloak's username form, then its password form. */
export async function enterUsernameAndPassword(page: Page, username: DemoStaff): Promise<void> {
  await page.getByLabel('Username or email').fill(username);
  await page.getByRole('button', { name: 'Sign In' }).click();
  await page.getByLabel('Password', { exact: true }).fill(DEMO_PASSWORD);
  await page.getByRole('button', { name: 'Sign In' }).click();
}

/**
 * Types the code [username]'s authenticator, holding [key], shows into Keycloak's form, presses
 * [submit] and waits for Keycloak to take it. Someone may have just used that code outside the
 * journeys, such as with `./dev otp`, so a rejected code is followed by one fresh one. Keycloak's
 * authenticator set-up page doesn't tie its label to the field, so there it is found by name.
 */
export async function enterOneTimeCode(page: Page, username: string, key: Uint8Array, submit: string): Promise<void> {
  const field = page.getByLabel('One-time code').or(page.locator('input[name="totp"]'));
  for (let attempt = 1; ; attempt += 1) {
    await field.fill(await claimOneTimeCode(username, key));
    await page.getByRole('button', { name: submit }).click();
    if (!(await codeRejected(page))) return;
    if (attempt === 2) throw new Error(`Keycloak rejected two fresh one-time codes for ${username}`);
    // Keycloak locks out an account that fails twice within a second (its quick login check).
    await new Promise((resolve) => setTimeout(resolve, QUICK_FAILURE_MS));
  }
}

const QUICK_FAILURE_MS = 1_500;

/** Waits until Keycloak either takes the code and leaves its own pages, or says the code is wrong. */
async function codeRejected(page: Page): Promise<boolean> {
  const error = page.getByText('Invalid authenticator code.');
  let rejected = false;
  await expect
    .poll(async () => {
      rejected = await error.isVisible();
      return rejected || !new URL(page.url()).pathname.startsWith('/realms/');
    })
    .toBe(true);
  return rejected;
}

/**
 * Keycloak takes each code only once from each person's authenticator, and journeys in other
 * workers, or a run just before, may have entered the current one. Each code is claimed by
 * creating a file only one process can create; when the current and next codes are taken, this
 * waits for a fresh one.
 */
const CLAIMED_CODES = join(E2E_ROOT, '.cache', 'one-time-codes');

async function claimOneTimeCode(username: string, key: Uint8Array): Promise<string> {
  mkdirSync(CLAIMED_CODES, { recursive: true });
  const authenticator = createHash('sha256').update(username).update(key).digest('hex').slice(0, 16);
  const now = timeStep();
  forgetClaimsBefore(now - 1);
  for (let step = now; ; step += 1) {
    if (!claim(join(CLAIMED_CODES, `${authenticator}-${step}`))) continue;
    // Keycloak accepts the code for the next step too, but none further ahead.
    const wait = (step - 1) * PERIOD_MS - Date.now();
    if (wait > 0) {
      test.info().setTimeout(test.info().timeout + wait);
      await new Promise((resolve) => setTimeout(resolve, wait));
    }
    return oneTimeCode(key, step);
  }
}

function claim(path: string): boolean {
  try {
    closeSync(openSync(path, 'wx'));
    return true;
  } catch (error) {
    if ((error as NodeJS.ErrnoException).code === 'EEXIST') return false;
    throw error;
  }
}

function forgetClaimsBefore(step: number): void {
  for (const name of readdirSync(CLAIMED_CODES)) {
    if (Number(name.split('-').at(-1)) < step) rmSync(join(CLAIMED_CODES, name), { force: true });
  }
}

type StorageState = Awaited<ReturnType<BrowserContext['storageState']>>;

/**
 * Opens [name]'s page from the lab's staff list on [admin], showing more of the list until they are
 * on it: staff who left stay listed, and every run of the journeys adds some.
 */
export async function openStaffMember(admin: Page, name: string): Promise<void> {
  await admin.goto('/staff');
  const member = admin.getByRole('link', { name, exact: true });
  const more = admin.getByRole('button', { name: 'Show more' });
  // Each try shows one more page if they aren't on the list yet, until they are.
  await expect(async () => {
    if (!(await member.isVisible()) && (await more.isVisible())) await more.click({ timeout: 2_000 });
    await expect(member).toBeVisible({ timeout: 2_000 });
  }).toPass();
  await member.click();
}
