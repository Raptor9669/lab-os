import { expect, test } from '@playwright/test';

import { expectAccessible } from './support/accessibility';
import { signIn } from './support/staff';

/*
 * Each run closes bags of its own at the demo lab's main site, strikes one out and hands the other
 * over, so it leaves none of its bags waiting.
 */
test.describe('Biomedical waste', () => {
  test('[REQ-STAT-001] [REQ-STAT-002] [REQ-STAT-003] the lab admin records two bags, strikes one out, hands the other over, and finds both on the register', async ({
    page,
  }) => {
    const run = Date.now().toString(36).toUpperCase();
    const leaving = `E2E-${run}-1`;
    const wrong = `E2E-${run}-2`;

    await signIn(page, 'admin', '/');
    const nav = page.getByRole('navigation', { name: 'Main' });
    await nav.getByRole('link', { name: 'Waste bags' }).click();
    await page.getByRole('combobox', { name: 'Site' }).selectOption({ label: 'Demo Diagnostics, Sector 14' });
    await expectAccessible(page);

    const record = page.getByRole('form', { name: 'Record a bag' });
    for (const barcode of [leaving, wrong]) {
      await record.getByRole('textbox', { name: /bar code/ }).fill(barcode);
      await record.getByRole('combobox', { name: /Category/ }).selectOption({ label: 'Yellow' });
      await record.getByRole('textbox', { name: /Weight in kg/ }).fill('2.35');
      await record.getByRole('combobox', { name: /Treated here/ }).selectOption({ label: 'Autoclaved' });
      await record.getByRole('button', { name: 'Record bag' }).click();
      await expect(page.getByText(`Bag ${barcode} recorded.`)).toBeVisible();
    }

    await page.getByRole('button', { name: `Strike out bag ${wrong}` }).click();
    const strikeOut = page.getByRole('form', { name: `Strike out bag ${wrong}` });
    await strikeOut.getByRole('textbox', { name: /What is wrong/ }).fill('Recorded twice by the e2e journey');
    await expectAccessible(page);
    await strikeOut.getByRole('button', { name: 'Strike out' }).click();
    await expect(page.getByText(`Bag ${wrong} struck out.`)).toBeVisible();

    await page.getByRole('checkbox', { name: `Choose bag ${leaving}` }).check();
    const handover = page.getByRole('form', { name: 'Hand over to the facility' });
    await expect(handover.getByText('1 bag chosen, 2.350 kg')).toBeVisible();
    await handover.getByRole('textbox', { name: /Treatment facility/ }).fill('E2E Treatment Facility');
    await handover.getByRole('textbox', { name: /Vehicle number/ }).fill('HR55AB1234');
    await handover.getByRole('textbox', { name: /Collected by/ }).fill('E2E Driver');
    await handover.getByRole('button', { name: 'Record handover' }).click();
    await expect(page.getByText('1 bag handed over to E2E Treatment Facility.')).toBeVisible();

    await nav.getByRole('link', { name: 'Waste register' }).click();
    const bags = page.getByRole('region', { name: 'Bags', exact: true });
    await expect(bags.getByRole('row', { name: new RegExp(leaving) })).toContainText('Handed over');
    await expect(bags.getByRole('row', { name: new RegExp(wrong) })).toContainText(
      'Struck out: Recorded twice by the e2e journey',
    );
    await expectAccessible(page);
  });
});
