import { expect, test } from '@playwright/test';

import { expectAccessible } from './support/accessibility';
import { inventedLabCode } from './support/demo-tenant';
import { signIn } from './support/staff';
import { addOrderableTest } from './support/tests';

/*
 * Migrating a lab's earlier results (ADR-093): the demo lab's admin imports a patient from its old
 * LIS, then the patient's earlier result of a test, and again without doubling it. Each run imports
 * its own invented patient, test and accession number.
 */
test.describe('Earlier results', () => {
  test("[REQ-RSLT-017] the lab admin imports a patient's earlier results from the old LIS, and again without doubling them", async ({
    browser,
  }) => {
    const code = inventedLabCode();
    await addOrderableTest(browser, code, `Haemoglobin ${code}`);
    const reference = `OLD-${code}`;

    const adminBrowser = await browser.newContext();
    const admin = await adminBrowser.newPage();
    await signIn(admin, 'admin', '/patients/import');
    await test.step('the lab admin imports the patient with their ID in the old LIS', async () => {
      const patients = `lab_reference,full_name,sex,age_years\n${reference},Meena Imported,F,52\n`;
      await admin
        .getByLabel('Patient list (CSV)')
        .setInputFiles({ name: 'patients.csv', mimeType: 'text/csv', buffer: Buffer.from(patients) });
      await admin.getByRole('button', { name: 'Import' }).click();
      await expect(admin.getByText('1 patient added.')).toBeVisible();
    });

    await test.step("then the patient's earlier result, and again, which adds nothing", async () => {
      await admin.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Earlier results' }).click();
      await expect(admin.getByRole('heading', { level: 1, name: 'Import earlier results' })).toBeVisible();
      const results = [
        'lab_reference,source_reference,collected_at,test_code,parameter_code,value,unit,flag',
        `${reference},ACC-${code},2026-06-02 09:15,${code},HB,11.2,g/dL,L`,
      ].join('\n');
      const file = { name: 'earlier-results.csv', mimeType: 'text/csv', buffer: Buffer.from(results) };
      const input = admin.getByLabel('Earlier results (CSV)');
      await input.setInputFiles(file);
      await expectAccessible(admin);
      await admin.getByRole('button', { name: 'Import' }).click();
      await expect(admin.getByText('1 value added.')).toBeVisible();

      await input.setInputFiles(file);
      await admin.getByRole('button', { name: 'Import' }).click();
      await expect(admin.getByText('0 values added.')).toBeVisible();
      await expect(admin.getByText('1 value was imported already, and is left as it is.')).toBeVisible();
      // The latest import first: one row, none added, one imported already.
      await expect(admin.getByRole('row').nth(1)).toHaveAccessibleName(/ 1 0 1$/);
      await expectAccessible(admin);
    });
    await adminBrowser.close();
  });
});
