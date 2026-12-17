import { randomUUID } from 'node:crypto';

import { type Browser, expect, type Page, test } from '@playwright/test';

import { expectAccessible } from './support/accessibility';
import { demoAuthenticatorKey } from './support/one-time-code';
import { demoStaff, enterOneTimeCode, enterUsernameAndPassword, signIn, signInThroughKeycloak } from './support/staff';

const PIN = '480317';

/** Retires [name] from the admin's list, so the demo lab keeps only the PCs people enrolled. */
async function retire(browser: Browser, name: string): Promise<void> {
  const context = await browser.newContext();
  const admin = await context.newPage();
  await signIn(admin, 'admin', '/shared-pcs');
  const row = admin.getByRole('row', { name: new RegExp(name) });
  if ((await row.count()) > 0) {
    await row.getByRole('button', { name: /Retire$/ }).click();
    await row.getByRole('button', { name: `Retire ${name}` }).click();
    await expect(row).toHaveCount(0);
  }
  await context.close();
}

/** Signs [page] in through every Keycloak form as the desk, as at the start of a shift. */
async function deskStartsShift(page: Page): Promise<void> {
  await enterUsernameAndPassword(page, 'desk');
  await enterOneTimeCode(page, 'desk', demoAuthenticatorKey(), 'Sign In');
  await expect(page.getByText(`Signed in as ${demoStaff.desk}`)).toBeVisible();
}

test.describe('Shared PCs', () => {
  test('[REQ-SEC-009] on a PC the lab admin enrolled, the desk switches back with a PIN alone, and a wrong one counts', async ({
    browser,
  }) => {
    // One browser is the shared PC. Its sign-ins are its own, so signing out ends no other journey's.
    const pc = await browser.newContext();
    const page = await pc.newPage();
    const name = `Desk PC ${randomUUID().slice(0, 8)}`;
    try {
      await signInThroughKeycloak(page, 'admin', '/shared-pcs');
      await page.getByLabel(/Name of this PC/).fill(name);
      await page.getByLabel(/Site/).selectOption({ index: 1 });
      await expectAccessible(page);
      await page.getByRole('button', { name: 'Enrol this PC' }).click();
      await expect(page.getByText(`This PC is the shared PC ${name}.`)).toBeVisible();

      // Nobody is on shift yet, so signing out leads to Keycloak, where the desk starts their shift.
      await page.getByRole('button', { name: 'Sign out' }).click();
      await deskStartsShift(page);
      await expect(page.getByRole('heading', { name: `${name} is a shared PC` })).toBeVisible();
      await page.getByLabel('New PIN').fill(PIN);
      await page.getByLabel('Type it again').fill(PIN);
      await page.getByRole('button', { name: 'Set PIN' }).click();
      await expect(page.getByText(/^PIN set\./)).toBeVisible();

      // Stepping away signs out, Keycloak included; the PC then asks who is working.
      await page.getByRole('button', { name: 'Switch user' }).click();
      await expect(page.getByRole('heading', { name: 'Who is working?' })).toBeVisible();
      await expect(page.getByRole('button', { name: demoStaff.desk, exact: true })).toBeVisible();
      await expectAccessible(page);
      const pin = page.getByLabel(`PIN for ${demoStaff.desk}`);
      await pin.fill('480318');
      await page.getByRole('button', { name: `Switch to ${demoStaff.desk}` }).click();
      await expect(page.getByText('That PIN is wrong. 4 tries left before it locks.')).toBeVisible();

      await pin.fill(PIN);
      await page.getByRole('button', { name: `Switch to ${demoStaff.desk}` }).click();
      await expect(page.getByText(`Signed in as ${demoStaff.desk}`)).toBeVisible();
      await page.goto('/patients');
      await expect(page.getByRole('heading', { name: 'Find a patient' })).toBeVisible();

      // Signing out ends the shift: nobody is left on it, so the PC goes to Keycloak.
      await page.getByRole('button', { name: 'Sign out' }).click();
      await expect(page.getByLabel('Username or email')).toBeVisible();
    } finally {
      await pc.close();
      await retire(browser, name);
    }
  });
});
