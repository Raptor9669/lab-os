import { expect, test } from '@playwright/test';

import { expectAccessible } from './support/accessibility';
import { canaryMother, canarySon, inventedFamilyName, inventedLabCode } from './support/demo-tenant';
import { choose } from './support/forms';
import { signIn } from './support/staff';
import { addOrderableTest, priceWalkIn } from './support/tests';
import { makeVisit, registerWalkIn } from './support/visits';

test.describe('The front desk', () => {
  test.beforeEach(async ({ page }) => {
    await signIn(page, 'desk');
    await expect(page).toHaveURL('/patients');
  });

  test('[REQ-IDEN-002] finds a patient by name in either script, and opens their record', async ({ page }) => {
    const search = page.getByLabel('Patient ID, mobile number, ABHA or name');
    await search.fill(canaryMother.familyName);
    await search.press('Enter');
    await expect(page.getByRole('row', { name: canaryMother.fullName })).toBeVisible();
    await expect(page.getByRole('row', { name: canarySon.fullName })).toBeVisible();
    await expectAccessible(page);

    // The same family name, typed in Devanagari, finds the patients registered in English letters.
    await search.fill('कनार्यवंशी');
    await search.press('Enter');
    await expect(page.getByRole('row', { name: canaryMother.fullName })).toBeVisible();

    await page.getByRole('link', { name: canaryMother.patientNumber }).click();
    await expect(page.getByRole('heading', { level: 1, name: canaryMother.fullName })).toBeFocused();
    await expectAccessible(page);
  });

  test('[REQ-IDEN-005] sees a likely duplicate before registering, and opens it instead', async ({ page }) => {
    await page.keyboard.press('F2');
    await expect(page.getByRole('heading', { level: 1, name: 'Register a patient' })).toBeVisible();

    await page.getByLabel('Full name').fill(canaryMother.fullName);
    await choose(page, 'Sex', 'Female');
    await page.getByRole('textbox', { name: 'Date of birth' }).fill(canaryMother.dateOfBirth);
    await page.getByLabel('Mobile number 1').fill(canaryMother.mobile);

    const matches = page.getByRole('complementary', { name: 'This patient may already be registered' });
    await expect(matches.getByText('Likely the same person')).toBeVisible();
    await expectAccessible(page);

    await matches.getByRole('link', { name: `Open ${canaryMother.patientNumber}` }).click();
    await expect(page.getByRole('heading', { level: 1, name: canaryMother.fullName })).toBeVisible();
  });

  test('[REQ-IDEN-001] registers a new patient, who is then found by their new patient ID', async ({ page }) => {
    const fullName = `Nirmala ${inventedFamilyName()}`;
    await page.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'New patient' }).click();

    // An empty form marks what is missing, and stays accessible while it does.
    await page.getByRole('button', { name: 'Register patient' }).click();
    await expect(page.getByText("Enter the patient's name, in letters.")).toBeVisible();
    await expectAccessible(page);

    await page.getByLabel('Full name').fill(fullName);
    await choose(page, 'Sex', 'Female');
    await choose(page, 'Date of birth or age', 'Age');
    await page.getByRole('textbox', { name: 'Age' }).fill('34');
    await page.getByRole('button', { name: 'Register patient' }).click();

    const registered = page.getByText(/^Patient P\d{8} registered\.$/);
    await expect(registered).toBeVisible();
    await expect(page.getByRole('heading', { level: 1, name: fullName })).toBeVisible();
    await expect(page.getByText(/^Born about \d{4}, from age$/)).toBeVisible();
    const message = await registered.textContent();
    const patientNumber = /P\d{8}/.exec(message ?? '')?.[0];
    if (patientNumber === undefined) throw new Error(`No patient ID in “${message ?? ''}”`);

    await page.getByRole('link', { name: 'Find a patient' }).click();
    const search = page.getByLabel('Patient ID, mobile number, ABHA or name');
    await search.fill(patientNumber);
    await search.press('Enter');
    await expect(page.getByRole('row', { name: fullName })).toBeVisible();
  });

  test("[REQ-ORDR-023] opens a visit made today from the day's visits", async ({ browser, page }) => {
    const code = inventedLabCode();
    await addOrderableTest(browser, code, `Blood count ${code}`);
    await priceWalkIn(browser, code, '450');
    await signIn(page, 'desk', '/');
    const fullName = await registerWalkIn(page);
    await makeVisit(page, code);
    const visit = page.url();

    await page.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: "Day's visits" }).click();
    await expect(page.getByRole('heading', { level: 1, name: "Day's visits" })).toBeVisible();
    await expectAccessible(page);
    await page
      .getByRole('row', { name: new RegExp(fullName) })
      .getByRole('link')
      .first()
      .click();
    await expect(page).toHaveURL(visit.split('?')[0] ?? visit);
  });

  test("[REQ-IDEN-016] adds a patient's ABHA number and address to their record", async ({ page }) => {
    await signIn(page, 'desk', '/');
    await registerWalkIn(page);
    await page.getByRole('button', { name: 'Add ABHA' }).click();
    const form = page.getByRole('form', { name: 'ABHA number and address' });
    // Invented, and new for each run: a lab keeps one patient to an ABHA.
    const digits = `9${String(Date.now()).padStart(13, '0')}`;
    await form.getByRole('textbox', { name: /ABHA number/ }).fill(digits);
    await form.getByRole('textbox', { name: /ABHA address/ }).fill(`invented.${digits}@abdm`);
    await expectAccessible(page);
    await form.getByRole('button', { name: 'Save the ABHA' }).click();
    await expect(page.getByText('The ABHA is saved.')).toBeVisible();
    await expect(page.getByText(digits.replace(/^(..)(....)(....)(....)$/, '$1-$2-$3-$4'))).toBeVisible();
  });
});
