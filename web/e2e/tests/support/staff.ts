import { expect, type Page } from '@playwright/test';

/** The demo staff in infra/keycloak/staff-realm.json, one per standard role. */
export const demoStaff = {
  admin: 'Anita Admin',
  desk: 'Deepak Desk',
  phlebotomist: 'Pooja Phlebotomist',
  technologist: 'Tarun Technologist',
  signatory: 'Sunita Signatory',
  quality: 'Qasim Quality',
  accounts: 'Arjun Accounts',
} as const;

export type DemoStaff = keyof typeof demoStaff;

/** Every demo staff member's password, in the local Keycloak only. */
const DEMO_PASSWORD = 'demo';

/**
 * Opens [path] and signs in through Keycloak as [username], as a person would, and waits for the
 * staff web to greet them. Keycloak asks for the username first and the password next, because
 * the realm uses organizations.
 */
export async function signIn(page: Page, username: DemoStaff, path = '/'): Promise<void> {
  await page.goto(path);
  await page.getByLabel('Username or email').fill(username);
  await page.getByRole('button', { name: 'Sign In' }).click();
  await page.getByLabel('Password', { exact: true }).fill(DEMO_PASSWORD);
  await page.getByRole('button', { name: 'Sign In' }).click();
  await expect(page.getByText(`Signed in as ${demoStaff[username]}`)).toBeVisible();
}
