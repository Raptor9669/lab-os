import { expect, test } from '@playwright/test';

import { expectAccessible } from './support/accessibility';
import { inventedLabCode } from './support/demo-tenant';
import { signIn } from './support/staff';
import { addOrderableTest, priceWalkIn } from './support/tests';
import { makeWalkInVisit } from './support/visits';

/* Each run adds a test with a code of its own, and an invented price. */
test.describe('Discounts', () => {
  test('[REQ-PRIC-007] [REQ-BILL-008] [REQ-BILL-009] the admin sets the desk a limit; a discount above it waits for the admin; the bill shows it', async ({
    browser,
  }) => {
    const code = inventedLabCode();
    await addOrderableTest(browser, code, `Lipid profile ${code}`);
    await priceWalkIn(browser, code, '800');

    const adminBrowser = await browser.newContext();
    const admin = await adminBrowser.newPage();
    await signIn(admin, 'admin', '/discount-limits');
    await admin.getByRole('button', { name: 'Change limit of Front desk' }).click();
    await admin.getByRole('textbox', { name: 'Limit (%)' }).fill('5');
    await admin.getByRole('button', { name: 'Save limit' }).click();
    await expect(admin.getByText('Front desk may now discount up to 5% without approval.')).toBeVisible();
    await expectAccessible(admin);

    const deskBrowser = await browser.newContext();
    const desk = await deskBrowser.newPage();
    await signIn(desk, 'desk', '/');
    await makeWalkInVisit(desk, code);
    const made = await desk.getByText(/^Visit MAIN-\d{6}-\d{4,} made\./).textContent();
    const visitNumber = /MAIN-\d{6}-\d{4,}/.exec(made ?? '')?.[0] ?? '';
    const bill = desk.getByRole('region', { name: 'Bill' });
    await bill.getByRole('button', { name: 'Give a discount' }).click();
    await bill.getByRole('textbox', { name: 'Percent' }).fill('10');
    await bill.getByRole('textbox', { name: 'Reason' }).fill('Senior citizen');
    await expectAccessible(desk);
    await bill.getByRole('button', { name: 'Ask for discount' }).click();
    await expect(bill.getByText('Discount sent for approval. It is above your limit.')).toBeVisible();
    await expect(bill.getByText('Waiting for approval')).toBeVisible();
    await expect(bill.getByRole('button', { name: 'Make bill' })).toBeDisabled();

    await admin.getByRole('link', { name: 'Discounts to approve' }).click();
    const row = admin.getByRole('row', { name: new RegExp(visitNumber) });
    await expect(row.getByText('₹80 (10%)')).toBeVisible();
    await expectAccessible(admin);
    await row.getByRole('button', { name: `Approve discount on visit ${visitNumber}` }).click();
    await expect(admin.getByText(`Discount on visit ${visitNumber} approved.`)).toBeVisible();
    await adminBrowser.close();

    await desk.reload();
    await expect(bill.getByText('Approved', { exact: true })).toBeVisible();
    await bill.getByRole('button', { name: 'Make bill' }).click();
    await expect(desk.getByRole('heading', { level: 1, name: 'Bill of Supply' })).toBeVisible();
    await expect(desk.getByRole('row', { name: 'Subtotal ₹800' })).toBeVisible();
    await expect(desk.getByRole('row', { name: 'Discount: Senior citizen − ₹80' })).toBeVisible();
    await expect(desk.getByRole('row', { name: 'Total ₹720' })).toBeVisible();
    await expectAccessible(desk);
    await deskBrowser.close();
  });
});
