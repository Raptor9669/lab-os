import { expect, test } from '@playwright/test';

import { expectAccessible } from './support/accessibility';
import { signIn } from './support/staff';

/*
 * The parallel-run comparison (ADR-094): the demo lab's admin uploads the old LIS's results, which
 * name a sample Lab OS doesn't have, and explains the difference found. Each run invents its own
 * sample ID, of a day no sample is labelled on (the year 2099).
 */
test.describe('Parallel run', () => {
  test("[REQ-QUAL-011] [REQ-QUAL-012] the lab admin compares the old LIS's results with Lab OS's and explains a difference", async ({
    page,
  }) => {
    const sampleId = `99${String(Date.now()).slice(-8)}`;
    await signIn(page, 'admin', '/');
    await page.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Parallel run' }).click();
    await expect(page.getByRole('heading', { level: 1, name: 'Parallel run' })).toBeVisible();

    await test.step('the export names a sample Lab OS has no results of', async () => {
      const csv = `sample_id,test_code,parameter_code,value,unit\n${sampleId},CBC,HB,11.2,g/dL\n`;
      await page
        .getByLabel("The old LIS's results (CSV)")
        .setInputFiles({ name: 'old-lis.csv', mimeType: 'text/csv', buffer: Buffer.from(csv) });
      await expectAccessible(page);
      await page.getByRole('button', { name: 'Compare' }).click();
      await expect(page.getByText('Rows: 1 · Samples: 1 · Matched: 0 · Differences: 1')).toBeVisible();
      const row = page.getByRole('row', { name: new RegExp(sampleId) });
      await expect(row.getByText('Not in Lab OS')).toBeVisible();
      await expect(row.getByText('11.2')).toBeVisible();
      await expectAccessible(page);
    });

    await test.step('the difference is explained once, and leaves nothing to explain', async () => {
      const name = `${sampleId} CBC HB`;
      await page
        .getByLabel(`Explanation of ${name}`)
        .fill('A sample of the old LIS only: not sent to Lab OS during the run');
      await page.getByRole('button', { name: `Explain ${name}` }).click();
      await expect(page.getByText('The difference is explained.')).toBeVisible();
      await expect(page.getByText('All explained')).toBeVisible();
      await expect(page.getByText('No differences to show.')).toBeVisible();
    });
  });
});
