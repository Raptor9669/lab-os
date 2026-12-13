import { expect, test } from '@playwright/test';

import { expectAccessible } from './support/accessibility';
import { signIn } from './support/staff';

test.describe('Signing in and out', () => {
  test('[REQ-PLAT-013] opens the bookmarked screen after signing in', async ({ page }) => {
    await signIn(page, 'desk', '/patients/new');
    await expect(page).toHaveURL('/patients/new');
    await expect(page.getByRole('heading', { level: 1, name: 'Register a patient' })).toBeVisible();
  });

  test('[REQ-SEC-006] signing out ends the Keycloak session too', async ({ page }) => {
    await signIn(page, 'desk');
    await page.getByRole('button', { name: 'Sign out' }).click();

    // Keycloak asks who is signing in again, instead of signing the same person straight back in.
    await expect(page.getByLabel('Username or email')).toBeVisible();
    const session = await page.request.get('/api/v1/platform/session');
    expect(session.status()).toBe(401);
  });
});

test.describe('The staff web', () => {
  test('lets a technologist find patients but not register them', async ({ page }) => {
    await signIn(page, 'technologist');
    const navigation = page.getByRole('navigation', { name: 'Main' });
    await expect(navigation.getByRole('link', { name: 'Patients' })).toBeVisible();
    await expect(navigation.getByRole('link', { name: 'New patient' })).toHaveCount(0);

    await page.goto('/patients/new');
    await expect(page.getByText("You don't have permission to do this. Ask your lab admin.")).toBeVisible();
  });

  test('speaks Hindi when asked, and remembers it', async ({ page }) => {
    await signIn(page, 'desk');
    await page.getByLabel('Language').selectOption('hi');
    await expect(page.locator('html')).toHaveAttribute('lang', 'hi');
    await expect(page.getByRole('heading', { level: 1, name: 'मरीज़ खोजें' })).toBeVisible();
    await expectAccessible(page);

    await page.reload();
    await expect(page.getByRole('heading', { level: 1, name: 'मरीज़ खोजें' })).toBeVisible();
  });
});
