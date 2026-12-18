import { expect, test } from '@playwright/test';

import { expectAccessible } from './support/accessibility';
import { signIn } from './support/staff';

/*
 * Each run makes a verification of its own of the demo lab's main site, whatever the results from
 * analyzers it finds, and reviews it with a note, which any outcome takes.
 */
test.describe('LIS verification', () => {
  test('[REQ-QUAL-009] [REQ-QUAL-010] the lab admin runs the six-monthly verification, sees each value side by side, and reviews it', async ({
    page,
  }) => {
    await signIn(page, 'admin', '/');
    await page.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'LIS verification' }).click();
    await expect(page.getByRole('heading', { level: 1, name: 'LIS verification' })).toBeVisible();
    await expectAccessible(page);

    const run = page.getByRole('form', { name: 'Run a verification' });
    await run.getByRole('button', { name: 'Run the verification' }).click();

    await expect(
      page.getByRole('heading', { level: 1, name: /, \d{2}-\d{2}-\d{4} to \d{2}-\d{2}-\d{4}$/ }),
    ).toBeVisible();
    await expect(
      page.getByText(/^Run .*: \d+ test types, \d+ values compared, \d+ mismatched, \d+ not printed\.$/),
    ).toBeVisible();
    await expectAccessible(page);

    const review = page.getByRole('form', { name: 'Review' });
    await review.getByLabel(/^Note/).fill('Checked by the e2e journey.');
    await review.getByRole('button', { name: 'Record the review' }).click();
    await expect(page.getByText(/^Reviewed .*: Checked by the e2e journey\.$/)).toBeVisible();

    await page.getByRole('link', { name: 'All verifications' }).click();
    await expect(page.getByRole('heading', { level: 2, name: 'Verifications' })).toBeVisible();
  });
});
