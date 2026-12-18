import { expect, test } from '@playwright/test';

import { expectAccessible } from './support/accessibility';
import { signIn } from './support/staff';

/* Read only: the board and MIS of the demo lab, whatever earlier journeys left in it. */
test.describe('TAT board and MIS', () => {
  test('[REQ-ANLY-001] the bench watches the tests not yet signed against their targets', async ({ page }) => {
    await signIn(page, 'technologist', '/');
    await page.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'TAT board' }).click();

    await expect(page.getByRole('heading', { level: 1, name: 'TAT board' })).toBeVisible();
    await expect(
      page.getByText(/tests not yet signed, \d+ past due\. Read at|Every test accepted at this site is signed\./),
    ).toBeVisible();
    await expectAccessible(page);
  });

  test("[REQ-ANLY-002] the lab admin reads a site's figures for the last week", async ({ page }) => {
    await signIn(page, 'admin', '/');
    await page.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'MIS' }).click();

    await expect(page.getByRole('heading', { level: 1, name: 'MIS' })).toBeVisible();
    for (const section of ['Reports pending now', 'Visits registered', 'Collections', 'Turnaround by test']) {
      await expect(page.getByRole('region', { name: section })).toBeVisible();
    }
    await expectAccessible(page);
  });
});
