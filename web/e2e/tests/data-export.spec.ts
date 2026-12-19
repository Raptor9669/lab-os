import { readFile } from 'node:fs/promises';

import { expect, test } from '@playwright/test';

import { expectAccessible } from './support/accessibility';
import { signIn } from './support/staff';

/*
 * The tenant export (ADR-091): the demo lab's admin asks for the lab's whole record, waits while it
 * is prepared in the background, and downloads the zip. Each run leaves a ready export behind,
 * which the server deletes after 7 days.
 */
test.describe('Data export', () => {
  test("[REQ-SAAS-010] the lab admin exports the lab's whole record and downloads it", async ({ page }) => {
    // Preparing reads every table of the demo lab, which e2e runs keep adding to.
    test.slow();
    await signIn(page, 'admin', '/');
    await page.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Data export' }).click();
    await expect(page.getByRole('heading', { name: 'Data export' })).toBeVisible();
    const ask = page.getByRole('button', { name: "Export the lab's data" });

    await test.step("the admin asks for an export, once any other run's is prepared", async () => {
      await expect(ask).toBeEnabled({ timeout: 120_000 });
      await ask.click();
      await expect(page.getByText(/The export is being prepared/)).toBeVisible();
      await expect(page.getByRole('row').nth(1)).toContainText('Being prepared');
      await expect(ask).toBeDisabled();
      await expectAccessible(page);
    });

    await test.step('it becomes ready, and downloads as a zip', async () => {
      const newest = page.getByRole('row').nth(1);
      await expect(newest).toContainText('Ready', { timeout: 120_000 });
      await expect(newest).toContainText(/SHA-256 [0-9a-f]{64}/);
      const [download] = await Promise.all([
        page.waitForEvent('download'),
        newest.getByRole('link', { name: /^Download the export asked/ }).click(),
      ]);
      expect(download.suggestedFilename()).toMatch(/^lab-export-\d{4}-\d{2}-\d{2}\.zip$/);
      const zip = await readFile(await download.path());
      expect(zip.subarray(0, 2).toString('latin1')).toBe('PK');
      await expectAccessible(page);
    });
  });
});
