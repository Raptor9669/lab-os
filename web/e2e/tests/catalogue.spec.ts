import { expect, test } from '@playwright/test';

import { expectAccessible } from './support/accessibility';
import { inventedLabCode } from './support/demo-tenant';
import { signIn } from './support/staff';

/*
 * The demo tenant's base catalogue is tools/dev/demo-base-catalogue.csv: demo data, not reviewed.
 * Each run imports tests with codes of its own, so it can map them from the start.
 */
test.describe('Mapping the test catalogue', () => {
  test('[REQ-CATL-002] [REQ-CATL-003] the admin imports the test list and proposes; the pathologist decides', async ({
    browser,
  }) => {
    const code = inventedLabCode();
    const haemoglobin = { code: `${code}-1`, name: 'Haemoglobin' };
    const fastingSugar = { code: `${code}-2`, name: `Fasting sugar ${code}` };

    // Each person in a browser of their own.
    const adminBrowser = await browser.newContext();
    const admin = await adminBrowser.newPage();
    await signIn(admin, 'admin', '/catalogue');
    await admin.getByLabel('Test list (CSV)').setInputFiles({
      name: 'tests.csv',
      mimeType: 'text/csv',
      buffer: Buffer.from(
        `code,name\n${haemoglobin.code},${haemoglobin.name}\n${fastingSugar.code},${fastingSugar.name}\n`,
      ),
    });
    await admin.getByRole('button', { name: 'Import', exact: true }).click();
    await expect(admin.getByText(/^Imported: 2 new, 0 renamed, 0 unchanged\./)).toBeVisible();

    // The exact name match is suggested; the other test waits for someone to choose.
    await admin.getByRole('button', { name: /^To map/ }).click();
    const unmapped = admin.getByRole('row', { name: fastingSugar.code });
    await unmapped.getByRole('button', { name: `Propose a base test for ${fastingSugar.name}` }).click();
    await admin.getByRole('searchbox', { name: `Search the base catalogue for ${fastingSugar.name}` }).fill('fasting');
    await admin.getByRole('button', { name: `Use Glucose fasting for ${fastingSugar.name}` }).click();
    await expect(admin.getByText(`${fastingSugar.name}: proposal sent for approval.`)).toBeFocused();
    await expect(admin.getByRole('button', { name: `Approve the mapping of ${fastingSugar.name}` })).toHaveCount(0);
    await expectAccessible(admin);
    await adminBrowser.close();

    const pathologistBrowser = await browser.newContext();
    const pathologist = await pathologistBrowser.newPage();
    await signIn(pathologist, 'signatory', '/catalogue');
    await expect(pathologist.getByRole('button', { name: /^Awaiting approval/ })).toHaveAttribute(
      'aria-pressed',
      'true',
    );
    const suggested = pathologist.getByRole('row', { name: haemoglobin.code });
    await expect(suggested.getByText('Suggested from the name')).toBeVisible();
    await expect(suggested.getByText(/LOINC 718-7/)).toBeVisible();
    await expectAccessible(pathologist);
    await suggested.getByRole('button', { name: `Approve the mapping of ${haemoglobin.name}` }).click();
    await expect(pathologist.getByText(`${haemoglobin.name}: mapping approved.`)).toBeFocused();

    await pathologist.getByRole('button', { name: `Reject the mapping of ${fastingSugar.name}` }).click();
    await pathologist
      .getByRole('textbox', { name: 'Why reject this mapping?' })
      .fill('Needs the fasting hours recorded');
    await pathologist.getByRole('button', { name: 'Reject mapping' }).click();
    await expect(pathologist.getByText(`${fastingSugar.name}: mapping rejected.`)).toBeFocused();

    await pathologist.getByRole('button', { name: /^Rejected/ }).click();
    await expect(
      pathologist.getByRole('row', { name: fastingSugar.code }).getByText('Rejected: Needs the fasting hours recorded'),
    ).toBeVisible();
    await pathologistBrowser.close();
  });
});
