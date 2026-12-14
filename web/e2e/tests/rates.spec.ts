import { expect, test } from '@playwright/test';

import { expectAccessible } from './support/accessibility';
import { inventedLabCode } from './support/demo-tenant';
import { signIn } from './support/staff';
import { addOrderableTest } from './support/tests';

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
