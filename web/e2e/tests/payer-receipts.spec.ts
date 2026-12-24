import { expect, test } from '@playwright/test';

import { expectAccessible } from './support/accessibility';
import { inventedLabCode, inventedRrn } from './support/demo-tenant';
import { choose } from './support/forms';
import { signIn } from './support/staff';
import { addOrderableTest, findRate, priceWalkIn } from './support/tests';
import { registerWalkIn } from './support/visits';

/* Each run makes a company's card of its own, for a test with a code of its own, at invented prices. */
test.describe("A payer's money", () => {
  test('[REQ-BILL-020] [REQ-BILL-021] [REQ-BILL-031] [REQ-PRIC-008] [REQ-PRIC-010] a company on credit goes over its limit, pays two bills with one cheque, less tax, and its statement and the register show both paid', async ({
    browser,
  }) => {
    // A test, a card, two patients with a visit and a bill each, then the cheque: more than the default 30 seconds.
    test.slow();
    const code = inventedLabCode();
    const card = `Company ${inventedLabCode()}`;
    await addOrderableTest(browser, code, `Blood count ${code}`);
    await priceWalkIn(browser, code, '450');

    const adminBrowser = await browser.newContext();
    const admin = await adminBrowser.newPage();
    await signIn(admin, 'admin', '/rates');
    await admin.getByRole('link', { name: 'New rate card' }).click();
    const newCard = admin.getByRole('form', { name: 'New rate card' });
    await choose(admin, 'Kind', 'Company');
    await newCard.getByRole('textbox', { name: 'Name', exact: true }).fill(card);
    await newCard.getByRole('checkbox', { name: 'This payer settles its bills later' }).check();
    await newCard.getByRole('textbox', { name: 'Credit limit (₹)' }).fill('500');
    await newCard.getByRole('button', { name: 'Make card' }).click();
    await expect(admin.getByRole('heading', { level: 1, name: card })).toBeVisible();
    await expect(admin.getByText(/bills settled later/)).toBeVisible();
    await findRate(admin, code);
    await admin.getByRole('button', { name: `Change price of ${code}` }).click();
    await admin
      .getByRole('form', { name: `New price of ${code}` })
      .getByRole('textbox', { name: 'Price (₹)' })
      .fill('400');
    await admin.getByRole('button', { name: 'Set price' }).click();
    await expect(admin.getByText(`${code} now costs ₹400.`)).toBeVisible();

    const deskBrowser = await browser.newContext();
    const desk = await deskBrowser.newPage();
    await signIn(desk, 'desk', '/');
    const bills: string[] = [];
    for (let made = 0; made < 2; made++) {
      await registerWalkIn(desk);
      await desk.getByRole('region', { name: 'Visits' }).getByRole('link', { name: 'New visit' }).click();
      await desk.getByRole('combobox', { name: 'Rate card' }).selectOption({ label: card });
      const finder = desk.getByRole('searchbox', { name: 'Find a test, panel or package' });
      await finder.fill(code);
      await finder.press('Enter');
      await desk.getByRole('combobox', { name: 'Site' }).selectOption({ label: 'Demo Diagnostics, Sector 14' });
      await desk.getByRole('button', { name: 'Make visit' }).click();
      await desk.getByRole('region', { name: 'Bill' }).getByRole('button', { name: 'Make bill' }).click();
      const issued = await desk.getByText(/^Bill MAIN\/\d{4}\/\d{6} issued\.$/).textContent();
      bills.push(/MAIN\/\d{4}\/\d{6}/.exec(issued ?? '')?.[0] ?? '');
    }
    const [first = '', second = ''] = bills;
    await deskBrowser.close();

    // The company owes both bills, which is over its limit.
    await admin.goto('/client-accounts');
    await expect(admin.getByRole('row', { name: new RegExp(`${card} 2 .*₹800 .*Over the limit`) })).toBeVisible();
    await expectAccessible(admin);

    // One cheque for both, with 10% of the first deducted as tax.
    await admin.goto('/payer-receipts');
    await expectAccessible(admin);
    await admin.getByRole('link', { name: `Record money from ${card}` }).click();
    await admin.getByRole('button', { name: 'Choose all' }).click();
    await admin.getByRole('textbox', { name: `Money for ${first} (₹)` }).fill('360');
    await admin.getByRole('textbox', { name: `Tax deducted from ${first} (₹)` }).fill('40');
    await expect(admin.getByText('2 bills: ₹760 received, ₹40 tax deducted.')).toBeVisible();
    await choose(admin, 'Paid by', 'Cheque');
    await admin.getByRole('textbox', { name: 'Cheque number' }).fill(inventedRrn().slice(-6));
    await admin.getByRole('textbox', { name: 'Bank', exact: true }).fill(`Fixture Bank ${code}`);
    await expectAccessible(admin);
    await admin.getByRole('button', { name: 'Record', exact: true }).click();
    await expect(admin.getByText('Cheque recorded. Its bills stay due until the bank clears it.')).toBeVisible();
    const receipt = admin.url();
    await expectAccessible(admin);

    // Until it clears the bill is due, and takes nothing else.
    await admin.getByRole('link', { name: first }).click();
    await expect(admin.getByText(/^A cheque for this bill is at the bank\./)).toBeVisible();
    await expect(admin.getByRole('row', { name: 'Due ₹400' })).toBeVisible();
    await expect(admin.getByRole('button', { name: 'Record payment' })).toHaveCount(0);

    await admin.goto(receipt);
    await admin.getByRole('button', { name: 'Cheque cleared' }).click();
    await expect(admin.getByText('Cheque cleared. Each bill has its payment.')).toBeVisible();
    await expect(admin.getByText('Certificate to come')).toBeVisible();
    await admin.getByRole('textbox', { name: 'Certificate number' }).fill('TDS/0001');
    await admin.getByRole('button', { name: 'Save certificate number' }).click();
    await expect(admin.getByText('Certificate number saved.')).toBeVisible();

    await admin.getByRole('link', { name: first }).click();
    await expect(admin.getByText('Paid in full')).toBeVisible();
    await expect(admin.getByRole('cell', { name: 'Tax deducted by the payer' })).toBeVisible();

    // Its statement ends at nothing due, and can be saved for Excel.
    await admin.goto('/client-accounts');
    await admin.getByRole('link', { name: card }).click();
    await expect(admin.getByRole('heading', { level: 1, name: 'Statement of account' })).toBeVisible();
    await expect(admin.getByRole('row', { name: new RegExp(`${first} .*Tax deducted`) })).toBeVisible();
    await expect(admin.getByRole('row', { name: /Balance due ₹0$/ })).toBeVisible();
    await expectAccessible(admin);
    const workbook = admin.waitForEvent('download');
    await admin.getByRole('button', { name: 'Download for Excel' }).click();
    expect((await workbook).suggestedFilename()).toMatch(/^statement_.*\.xlsx$/);

    await admin.goto('/registers');
    const row = admin.getByRole('row', { name: new RegExp(`${second} .*${card} .*₹400`) });
    await expect(row).toBeVisible();
    await expectAccessible(admin);
    const saved = admin.waitForEvent('download');
    await admin.getByRole('button', { name: 'Download CSV' }).click();
    expect((await saved).suggestedFilename()).toMatch(/^bills_MAIN_.*\.csv$/);
    await adminBrowser.close();
  });
});
