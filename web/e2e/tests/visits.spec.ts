import { expect, test } from '@playwright/test';

import { expectAccessible } from './support/accessibility';
import { inventedFamilyName, inventedLabCode } from './support/demo-tenant';
import { choose } from './support/forms';
import { signIn } from './support/staff';
import { addOrderableTest, priceWalkIn } from './support/tests';

/* Each run adds a test with a code of its own at an invented price, and an invented patient. */
test.describe('Visits', () => {
  test('[REQ-ORDR-001] [REQ-ORDR-002] the desk makes a walk-in visit for a priced test', async ({ browser }) => {
    const code = inventedLabCode();
    const name = `Blood count ${code}`;
    await addOrderableTest(browser, code, name);
    await priceWalkIn(browser, code, '450');

    const deskBrowser = await browser.newContext();
    const desk = await deskBrowser.newPage();
    await signIn(desk, 'desk', '/patients/new');
    const fullName = `Kavita ${inventedFamilyName()}`;
    await desk.getByLabel('Full name').fill(fullName);
    await choose(desk, 'Sex', 'Female');
    await choose(desk, 'Date of birth or age', 'Age');
    await desk.getByRole('textbox', { name: 'Age' }).fill('29');
    await desk.getByRole('button', { name: 'Register patient' }).click();
    await expect(desk.getByRole('heading', { level: 1, name: fullName })).toBeVisible();

    const visits = desk.getByRole('region', { name: 'Visits' });
    await expect(visits.getByText('No visits yet.')).toBeVisible();
    await visits.getByRole('link', { name: 'New visit' }).click();
    const finder = desk.getByRole('searchbox', { name: 'Find a test, panel or package' });
    await finder.fill(code);
    await finder.press('Enter');
    const tests = desk.getByRole('region', { name: 'Tests' });
    await expect(tests.getByRole('row', { name: `${code} ${name} ₹450` })).toBeVisible();
    await expect(tests.getByText('Total')).toBeVisible();
    await desk.getByRole('combobox', { name: 'Site' }).selectOption({ label: 'Demo Diagnostics, Sector 14' });
    await choose(desk, 'Pregnant?', 'No');
    await expectAccessible(desk);
    await desk.getByRole('button', { name: 'Make visit' }).click();

    await expect(desk.getByText(/^Visit MAIN-\d{6}-\d{4,} made\. Call it out to the patient\.$/)).toBeVisible();
    await expect(desk.getByRole('row', { name: `${code} ${name} Ordered ₹450` })).toBeVisible();
    await expect(desk.getByText('Female, 29 years')).toBeVisible();
    await expectAccessible(desk);
    const number = (await desk.getByRole('heading', { level: 1 }).textContent())?.replace('Visit ', '') ?? '';

    await desk.getByRole('link', { name: fullName }).click();
    await expect(visits.getByRole('link', { name: number })).toBeVisible();
    await deskBrowser.close();
  });
});
