import { expect, test } from '@playwright/test';

import { expectAccessible } from './support/accessibility';
import { inventedLabCode } from './support/demo-tenant';
import { signIn } from './support/staff';
import { addOrderableTest, priceWalkIn } from './support/tests';
import { makeWalkInVisit } from './support/visits';

/* Each run adds a test with a code of its own, an invented price and an invented patient. */
test.describe('Refunds', () => {
  test('[REQ-BILL-012] [REQ-BILL-014] the desk takes a payment with a receipt, asks to cancel the bill; the admin approves it; the bill is cancelled with a numbered refund', async ({
    browser,
  }) => {
    const code = inventedLabCode();
    await addOrderableTest(browser, code, `Vitamin D ${code}`);
    await priceWalkIn(browser, code, '900');

    const deskBrowser = await browser.newContext();
    const desk = await deskBrowser.newPage();
    await signIn(desk, 'desk', '/');
    await makeWalkInVisit(desk, code);
    await desk.getByRole('region', { name: 'Bill' }).getByRole('button', { name: 'Make bill' }).click();
    await expect(desk.getByRole('heading', { level: 1, name: 'Bill of Supply' })).toBeVisible();
    const billNumber =
      (await desk
        .getByText(/^[A-Z][A-Z0-9]{0,3}\/\d{4}\/\d{6}$/)
        .first()
        .textContent()) ?? '';
    await desk.getByRole('textbox', { name: 'Amount (₹)' }).fill('500');
    await desk.getByRole('button', { name: 'Record payment' }).click();
    await expect(desk.getByText('₹500 received in cash.')).toBeVisible();
    await desk.getByRole('link', { name: /^Receipt for ₹500 received/ }).click();
    await expect(desk.getByRole('heading', { level: 1, name: 'Payment receipt' })).toBeVisible();
    await expect(desk.getByText('₹500 of ₹900')).toBeVisible();
    await expect(desk.getByText('(₹400 still due)')).toBeVisible();
    await expectAccessible(desk);
    await desk.getByRole('link', { name: 'Back to the bill' }).click();

    const refunds = desk.getByRole('region', { name: 'Refunds' });
    await refunds.getByRole('button', { name: 'Cancel bill and tests' }).click();
    const form = refunds.getByRole('form', { name: `Cancel bill ${billNumber} and its tests` });
    await expect(form.getByText(/^This also cancels the test, and any sample of it: /)).toBeVisible();
    await expect(form.getByText('Everything paid on it, ₹500, is given back.')).toBeVisible();
    await form.getByRole('textbox', { name: 'Reason' }).fill('Visit called off');
    await expectAccessible(desk);
    await form.getByRole('button', { name: 'Ask to cancel' }).click();
    await expect(refunds.getByText('Sent for approval. Someone who approves refunds issues it.')).toBeVisible();
    await expect(refunds.getByText('Waiting for approval')).toBeVisible();
    await expect(desk.getByRole('region', { name: 'Take payment' })).toBeHidden();

    const adminBrowser = await browser.newContext();
    const admin = await adminBrowser.newPage();
    await signIn(admin, 'admin', '/refunds');
    const row = admin.getByRole('row', { name: new RegExp(billNumber.replaceAll('/', '\\/')) });
    await expect(row.getByText('Visit called off')).toBeVisible();
    await expectAccessible(admin);
    await row.getByRole('button', { name: `Approve refund for ${billNumber}` }).click();
    await expect(admin.getByText(`Refund for ${billNumber} issued.`)).toBeVisible();
    await adminBrowser.close();

    await desk.reload();
    await expect(desk.getByRole('row', { name: 'Due ₹0' })).toBeVisible();
    await expect(desk.getByRole('row', { name: 'Refunded ₹500' })).toBeVisible();
    await expect(refunds.getByText('Issued')).toBeVisible();
    await refunds.getByRole('link', { name: /\/R\d{5}$/ }).click();
    await expect(desk.getByRole('heading', { level: 1, name: 'Refund receipt' })).toBeVisible();
    await expect(desk.getByText('(cancelled)')).toBeVisible();
    await expectAccessible(desk);
    await deskBrowser.close();
  });
});
