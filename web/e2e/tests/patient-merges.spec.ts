import { expect, type Page, test } from '@playwright/test';

import { expectAccessible } from './support/accessibility';
import { signIn } from './support/staff';
import { registerWalkIn } from './support/visits';

/** The patient ID on the record [page] shows. */
async function patientNumber(page: Page): Promise<string> {
  return (
    (await page
      .getByText(/^P\d{8}$/)
      .first()
      .textContent()) ?? ''
  );
}

test.describe('Patient merges', () => {
  test('[REQ-IDEN-012] the lab admin merges a duplicate into the record kept, the duplicate points there, and the merge is undone', async ({
    browser,
  }) => {
    const adminBrowser = await browser.newContext();
    const admin = await adminBrowser.newPage();
    await signIn(admin, 'admin', '/');
    await registerWalkIn(admin);
    const kept = admin.url();
    const keptNumber = await patientNumber(admin);
    await registerWalkIn(admin);
    const duplicate = admin.url();
    const duplicateNumber = await patientNumber(admin);

    await admin.goto(kept);
    await admin.getByRole('link', { name: 'Merge a duplicate into this record' }).click();
    await admin.getByLabel('Name, mobile number or patient ID').fill(duplicateNumber);
    await admin.getByRole('button', { name: 'Search' }).click();
    await admin.getByRole('button', { name: new RegExp(duplicateNumber) }).click();
    await expect(
      admin.getByRole('row', { name: new RegExp(`Patient ID ${keptNumber} ${duplicateNumber}`) }),
    ).toBeVisible();
    await admin.getByLabel('Why they are one person').fill('Same mobile number and age, confirmed with the patient');
    await expectAccessible(admin);
    await admin.getByRole('button', { name: `Merge ${duplicateNumber} into ${keptNumber}` }).click();
    await expect(admin.getByText(`${duplicateNumber} is merged into this record.`, { exact: false })).toBeVisible();
    const merges = admin.getByRole('region', { name: 'Records merged into this one' });
    await expect(merges.getByRole('link', { name: duplicateNumber })).toBeVisible();

    await admin.goto(duplicate);
    await expect(admin.getByText('This record was merged into another one', { exact: false })).toBeVisible();
    await expect(admin.getByRole('region', { name: 'Visits' }).getByRole('link', { name: 'New visit' })).toHaveCount(0);
    await expectAccessible(admin);
    await admin.getByRole('link', { name: new RegExp(`^Open ${keptNumber}`) }).click();

    await merges.getByRole('button', { name: 'Undo merge' }).click();
    await merges.getByLabel('Why the merge is undone').fill('Two different people with one phone');
    await merges.getByRole('form').getByRole('button', { name: 'Undo merge' }).click();
    await expect(merges.getByText('Two different people with one phone', { exact: false })).toBeVisible();
    await admin.goto(duplicate);
    await expect(admin.getByRole('region', { name: 'Visits' }).getByRole('link', { name: 'New visit' })).toBeVisible();
    await expect(admin.getByText('This record was merged into another one', { exact: false })).toHaveCount(0);
    await adminBrowser.close();
  });
});
