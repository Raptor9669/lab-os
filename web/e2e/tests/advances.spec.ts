import { expect, test } from '@playwright/test';

import { expectAccessible } from './support/accessibility';
import { inventedLabCode } from './support/demo-tenant';
import { choose } from './support/forms';
import { signIn } from './support/staff';
import { addOrderableTest, priceWalkIn } from './support/tests';
import { makeVisit, registerWalkIn } from './support/visits';

/* Each run adds a test with a code of its own, an invented price and an invented patient. */
test.describe('Advances and dues', () => {
  test('[REQ-BILL-010] [REQ-BILL-011] the desk takes an advance with a receipt, pays a bill from it, and sees what is still due', async ({
    browser,
  }) => {
    const code = inventedLabCode();
    await addOrderableTest(browser, code, `Thyroid profile ${code}`);
    await priceWalkIn(browser, code, '800');

    const deskBrowser = await browser.newContext();
    const desk = await deskBrowser.newPage();
    await signIn(desk, 'desk', '/');
    const fullName = await registerWalkIn(desk);
    const record = desk.url();

    const money = desk.getByRole('region', { name: 'Advances and dues' });
    await expect(money.getByText('No advances.')).toBeVisible();
    await money.getByRole('button', { name: 'Take an advance' }).click();
    const form = money.getByRole('form', { name: 'Take an advance' });
    await form.getByRole('combobox', { name: 'Site' }).selectOption({ label: 'Demo Diagnostics, Sector 14' });
    await form.getByRole('textbox', { name: 'Amount (₹)' }).fill('1000');
    await expectAccessible(desk);
    await form.getByRole('button', { name: 'Take advance' }).click();

    await expect(desk.getByRole('heading', { level: 1, name: 'Advance receipt' })).toBeVisible();
    await expect(desk.getByText(/^Advance [A-Z][A-Z0-9]{0,3}\/\d{4}\/A\d{5} of ₹1,000 taken\.$/)).toBeVisible();
    await expect(desk.getByText(fullName)).toBeVisible();
    await expectAccessible(desk);
    await desk.getByRole('link', { name: 'Back to the patient' }).click();
    await expect(money.getByText('₹1,000 left in advances')).toBeVisible();

    await makeVisit(desk, code);
    await desk.getByRole('region', { name: 'Bill' }).getByRole('button', { name: 'Make bill' }).click();
    await expect(desk.getByRole('heading', { level: 1, name: 'Bill of Supply' })).toBeVisible();
    await choose(desk, 'Paid by', 'Advance');
    await expect(desk.getByRole('radio', { name: /A\d{5}: ₹1,000 left$/ })).toBeChecked();
    await desk.getByRole('textbox', { name: 'Amount (₹)' }).fill('800');
    await expectAccessible(desk);
    await desk.getByRole('button', { name: 'Record payment' }).click();
    await expect(desk.getByText('₹800 paid from an advance.')).toBeVisible();
    await expect(desk.getByRole('row', { name: 'Due ₹0' })).toBeVisible();

    await desk.goto(record);
    await makeVisit(desk, code);
    await desk.getByRole('region', { name: 'Bill' }).getByRole('button', { name: 'Make bill' }).click();
    await expect(desk.getByRole('heading', { level: 1, name: 'Bill of Supply' })).toBeVisible();
    await desk.goto(record);
    await expect(money.getByText('₹200 left in advances')).toBeVisible();
    await expect(money.getByRole('heading', { name: '1 bill due, ₹800' })).toBeVisible();

    await desk.getByRole('link', { name: 'Dues' }).click();
    await expect(desk.getByRole('heading', { level: 1, name: 'Dues' })).toBeVisible();
    await expect(desk.getByText(/bills? due, ₹[\d,.]+ in all\./)).toBeVisible();
    await expectAccessible(desk);
    await deskBrowser.close();
  });
});
