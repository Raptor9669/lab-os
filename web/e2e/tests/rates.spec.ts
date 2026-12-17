import { expect, test } from '@playwright/test';

import { expectAccessible } from './support/accessibility';
import { inventedLabCode } from './support/demo-tenant';
import { choose } from './support/forms';
import { signIn } from './support/staff';
import { addOrderableTest, priceWalkIn } from './support/tests';
import { registerWalkIn } from './support/visits';

/* Each run adds a test with a code of its own, and an invented price. */
test.describe('The walk-in rates', () => {
  test("[REQ-PRIC-001] [REQ-PRIC-003] the admin prices a test; the desk prints the site's rate list", async ({
    browser,
  }) => {
    const code = inventedLabCode();
    const name = `Blood count ${code}`;
    await addOrderableTest(browser, code, name);

    const adminBrowser = await browser.newContext();
    const admin = await adminBrowser.newPage();
    await signIn(admin, 'admin', '/rates');
    const row = admin.getByRole('row', { name: code });
    await expect(row.getByText('Not priced')).toBeVisible();
    await row.getByRole('button', { name: `Change price of ${code}` }).click();
    const form = admin.getByRole('form', { name: `New price of ${code}` });
    await form.getByRole('textbox', { name: 'Price (₹)' }).fill('450');
    await expectAccessible(admin);
    await form.getByRole('button', { name: 'Set price' }).click();

    await expect(admin.getByText(`${code} now costs ₹450.`)).toBeVisible();
    await expect(row.getByText('₹450')).toBeVisible();
    await adminBrowser.close();

    const deskBrowser = await browser.newContext();
    const desk = await deskBrowser.newPage();
    await signIn(desk, 'desk', '/rates');
    await desk.getByRole('link', { name: "Print a site's rate list" }).click();
    const sheet = desk.getByRole('article', { name: 'Rate list / दर सूची' });
    await expect(sheet.getByText('Demo Diagnostics, Sector 14')).toBeVisible();
    await expect(sheet.getByRole('row', { name: `${code} ${name} ₹450` })).toBeVisible();
    await expect(sheet.getByText('Prices include all charges. No other fee is added.')).toBeVisible();
    await expectAccessible(desk);
    await deskBrowser.close();
  });
});

/* Each run makes a company's card of its own, for a test with a code of its own, at invented prices. */
test.describe('Rate cards', () => {
  test('[REQ-PRIC-004] [REQ-PRIC-005] [REQ-ORDR-004] [REQ-BILL-006] the admin makes a company card; the desk bills a visit on it', async ({
    browser,
  }) => {
    const code = inventedLabCode();
    const card = `Company ${inventedLabCode()}`;
    await addOrderableTest(browser, code, `Blood count ${code}`);
    await priceWalkIn(browser, code, '450');

    const adminBrowser = await browser.newContext();
    const admin = await adminBrowser.newPage();
    await signIn(admin, 'admin', '/rates');
    await admin.getByRole('link', { name: 'New rate card' }).click();
    const form = admin.getByRole('form', { name: 'New rate card' });
    await choose(admin, 'Kind', 'Company');
    await form.getByRole('textbox', { name: 'Name' }).fill(card);
    await form.getByRole('textbox', { name: 'What the desk notes for a visit' }).fill('Employee ID');
    await expectAccessible(admin);
    await form.getByRole('button', { name: 'Make card' }).click();

    await expect(admin.getByRole('heading', { level: 1, name: card })).toBeVisible();
    const row = admin.getByRole('row', { name: code });
    await expect(row.getByText('Not on this card')).toBeVisible();
    await row.getByRole('button', { name: `Change price of ${code}` }).click();
    await admin
      .getByRole('form', { name: `New price of ${code}` })
      .getByRole('textbox', { name: 'Price (₹)' })
      .fill('380');
    await admin.getByRole('button', { name: 'Set price' }).click();
    await expect(admin.getByText(`${code} now costs ₹380.`)).toBeVisible();
    await expectAccessible(admin);
    await adminBrowser.close();

    const deskBrowser = await browser.newContext();
    const desk = await deskBrowser.newPage();
    await signIn(desk, 'desk', '/');
    await registerWalkIn(desk);
    await desk.getByRole('region', { name: 'Visits' }).getByRole('link', { name: 'New visit' }).click();
    await desk.getByRole('combobox', { name: 'Rate card' }).selectOption({ label: card });
    const finder = desk.getByRole('searchbox', { name: 'Find a test' });
    await finder.fill(code);
    await finder.press('Enter');
    await expect(
      desk.getByRole('region', { name: 'Tests' }).getByRole('row', { name: new RegExp(`${code} .* ₹380`) }),
    ).toBeVisible();
    await desk.getByRole('combobox', { name: 'Site' }).selectOption({ label: 'Demo Diagnostics, Sector 14' });
    await desk.getByRole('textbox', { name: 'Employee ID' }).fill('EMP-0042');
    await expectAccessible(desk);
    await desk.getByRole('button', { name: 'Make visit' }).click();

    await expect(desk.getByText(/^Visit MAIN-\d{6}-\d{4,} made\. Call it out to the patient\.$/)).toBeVisible();
    await expect(desk.getByText(`${card} (Company)`)).toBeVisible();
    await expect(desk.getByText('EMP-0042')).toBeVisible();
    await desk.getByRole('region', { name: 'Bill' }).getByRole('button', { name: 'Make bill' }).click();
    await expect(desk.getByRole('heading', { level: 1, name: 'Bill of Supply' })).toBeVisible();
    await expect(desk.getByRole('row', { name: `1 ${code} Blood count ${code} ₹380` })).toBeVisible();
    await expect(desk.getByText(`${card} (Company)`)).toBeVisible();
    await expect(desk.getByText('EMP-0042')).toBeVisible();
    await expectAccessible(desk);
    await deskBrowser.close();
  });
});
