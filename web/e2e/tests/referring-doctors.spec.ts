import { expect, test } from '@playwright/test';

import { expectAccessible } from './support/accessibility';
import { inventedFamilyName, inventedLabCode } from './support/demo-tenant';
import { signIn } from './support/staff';
import { addOrderableTest, priceWalkIn } from './support/tests';
import { registerWalkIn } from './support/visits';

/* Each run adds an invented doctor with a registration of its own (ADR-057). */
test.describe('Referring doctors', () => {
  test('[REQ-IDEN-011] [REQ-ORDR-006] [REQ-ORDR-011] the desk adds the doctor from the slip by their registration, names them on the visit, corrects the visit when the patient came on their own, and finds the doctor again by number', async ({
    browser,
  }) => {
    const code = inventedLabCode();
    await addOrderableTest(browser, code, `Lipid profile ${code}`);
    await priceWalkIn(browser, code, '600');
    const doctor = `Meera ${inventedFamilyName()}`;
    const registration = `E2E-${Date.now().toString(36).toUpperCase()}`;

    const deskBrowser = await browser.newContext();
    const desk = await deskBrowser.newPage();
    await signIn(desk, 'desk', '/');
    await registerWalkIn(desk);
    const record = desk.url();

    await desk.getByRole('region', { name: 'Visits' }).getByRole('link', { name: 'New visit' }).click();
    const finder = desk.getByRole('searchbox', { name: 'Find a test, panel or package' });
    await finder.fill(code);
    await finder.press('Enter');
    await desk.getByRole('combobox', { name: 'Site' }).selectOption({ label: 'Demo Diagnostics, Sector 14' });
    await desk.getByRole('button', { name: 'Add a doctor' }).click();
    const adding = desk.getByRole('group', { name: 'Add a doctor' });
    await adding.getByRole('textbox', { name: 'Name' }).fill(`Dr. ${doctor}`);
    await adding.getByRole('textbox', { name: 'Qualification' }).fill('MBBS');
    await adding.getByRole('combobox', { name: 'State of registration' }).selectOption({ label: 'Haryana' });
    await adding.getByRole('textbox', { name: 'Registration number' }).fill(registration.toLowerCase());
    await expectAccessible(desk);
    await adding.getByRole('button', { name: 'Add doctor' }).click();
    await expect(desk.getByText(`Dr ${doctor}, MBBS`)).toBeVisible();
    await expect(desk.getByText(`Medical council, Haryana · ${registration}`)).toBeVisible();
    await desk.getByRole('button', { name: 'Make visit' }).click();
    await expect(desk.getByText(/^Visit MAIN-\d{6}-\d{4,} made\. Call it out to the patient\.$/)).toBeVisible();
    await expect(desk.getByText('Referred by')).toBeVisible();
    await expect(desk.getByText(`Dr ${doctor}, MBBS`)).toBeVisible();

    // The patient came on their own after all: the desk corrects the visit, with a reason.
    await desk.getByRole('button', { name: 'Correct the referring doctor' }).click();
    const correction = desk.getByRole('form', { name: 'Correct the referring doctor' });
    await correction.getByRole('textbox', { name: /Why it is corrected/ }).fill('The patient came on their own');
    await expectAccessible(desk);
    await correction.getByRole('button', { name: 'Save the correction' }).click();
    await expect(desk.getByText(`Corrected from Dr ${doctor}, MBBS to Nobody`)).toBeVisible();
    await expect(desk.getByText('Referred by')).toBeHidden();

    await desk.goto(record);
    await desk.getByRole('region', { name: 'Visits' }).getByRole('link', { name: 'New visit' }).click();
    await desk.getByRole('searchbox', { name: 'Referring doctor' }).fill(registration.slice(0, -2));
    await expect(desk.getByRole('button', { name: new RegExp(`^Choose Dr ${doctor}, MBBS `) })).toBeVisible();
    await expectAccessible(desk);
    await deskBrowser.close();
  });
});
