import { expect, test } from '@playwright/test';

import { expectAccessible } from './support/accessibility';
import { inventedLabCode, inventedUpiReference } from './support/demo-tenant';
import { choose } from './support/forms';
import { signIn } from './support/staff';
import { addOrderableTest, priceWalkIn } from './support/tests';
import { makeWalkInVisit } from './support/visits';

/* Each run bills a visit of its own invented patient, for a test with a code of its own. */
test.describe('Bills', () => {
  test('[REQ-BILL-001] [REQ-BILL-003] the desk bills a visit, then takes cash and UPI until it is paid', async ({
    browser,
  }) => {
    const code = inventedLabCode();
    await addOrderableTest(browser, code, `Blood count ${code}`);
    await priceWalkIn(browser, code, '450');

    const deskBrowser = await browser.newContext();
    const desk = await deskBrowser.newPage();
    await signIn(desk, 'desk', '/');
    await makeWalkInVisit(desk, code);
    const visit = desk.url();
    await desk.getByRole('region', { name: 'Bill' }).getByRole('button', { name: 'Make bill' }).click();

    await expect(desk.getByText(/^Bill MAIN\/\d{4}\/\d{6} issued\.$/)).toBeVisible();
    await expect(desk.getByRole('heading', { level: 1, name: 'Bill of Supply' })).toBeVisible();
    await expect(desk.getByRole('row', { name: `1 ${code} Blood count ${code} ₹450` })).toBeVisible();
    await expect(desk.getByRole('row', { name: 'Due ₹450' })).toBeVisible();
    await expectAccessible(desk);

    await desk.getByRole('textbox', { name: 'Amount (₹)' }).fill('200');
    await desk.getByRole('button', { name: 'Record payment' }).click();
    await expect(desk.getByText('₹200 received in cash.')).toBeVisible();
    await expect(desk.getByRole('row', { name: 'Due ₹250' })).toBeVisible();

    await choose(desk, 'Paid by', 'UPI');
    await desk.getByRole('textbox', { name: 'UPI reference' }).fill(inventedUpiReference());
    await desk.getByRole('button', { name: 'Record payment' }).click();
    await expect(desk.getByText('₹250 received by UPI.')).toBeVisible();
    await expect(desk.getByText('Paid in full')).toBeVisible();
    await expect(desk.getByRole('button', { name: 'Record payment' })).toBeHidden();
    await expectAccessible(desk);

    await desk.goto(visit);
    await expect(desk.getByRole('region', { name: 'Bill' }).getByText('Paid in full')).toBeVisible();
    await deskBrowser.close();
  });

  test("[REQ-BILL-005] the admin sees how each site's bills are numbered", async ({ page }) => {
    await signIn(page, 'admin', '/');
    await page.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Bill numbering' }).click();

    await expect(page.getByRole('heading', { level: 1, name: 'Bill numbering' })).toBeVisible();
    await expect(page.getByRole('row', { name: /Sector 14/ })).toContainText(/MAIN\/\d{4}\/\d{6}/);
    await expectAccessible(page);
  });
});
