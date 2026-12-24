import { expect, test } from '@playwright/test';

import { expectAccessible } from './support/accessibility';
import { inventedLabCode } from './support/demo-tenant';
import { demoStaff, openStaffMember, signIn, signInThroughKeycloak } from './support/staff';
import { addOrderableTest, priceWalkIn } from './support/tests';
import { acceptAndOpenResult, labelAndCollect, makeWalkInVisit } from './support/visits';

/* Each run places a hold, makes a sensitive test and records training of its own, told apart by its code. */
test.describe('Record keeping and access', () => {
  test('[REQ-PLAT-026] [REQ-PLAT-027] the lab admin places a legal hold on a kind of record, then releases it with a reason', async ({
    page,
  }) => {
    const reference = `CASE-${inventedLabCode()}`;
    await signIn(page, 'admin', '/legal-holds');
    await expect(page.getByText(/Nothing is deleted yet/)).toBeVisible();
    await page.getByRole('combobox', { name: /Records/ }).selectOption({ label: 'Signed reports and result data' });
    await page.getByLabel(/^Reason/).fill('Invented notice for an end-to-end test');
    await page.getByLabel(/Case or notice number/).fill(reference);
    await page.getByRole('button', { name: 'Place the hold' }).click();
    const hold = page.getByRole('listitem').filter({ hasText: `Reference: ${reference}` });
    await expect(hold.getByText('In force')).toBeVisible();
    await expectAccessible(page);

    await hold.getByRole('button', { name: 'Release', exact: true }).click();
    await hold.getByLabel(/Why is it released/).fill('The invented case ended');
    await hold.getByRole('button', { name: 'Release the hold' }).click();
    await expect(hold.getByText('Released', { exact: true })).toBeVisible();
    await expectAccessible(page);
  });

  test("[REQ-PLAT-028] the lab admin opens a sensitive test's result in an emergency, and the quality manager reviews it", async ({
    browser,
  }) => {
    test.slow();
    const code = inventedLabCode();
    const name = `Sensitive test ${code}`;
    await addOrderableTest(browser, code, name, async (admin) => {
      await admin.getByRole('checkbox', { name: 'Sensitive test' }).check();
    });
    await priceWalkIn(browser, code, '450');
    const deskBrowser = await browser.newContext();
    const desk = await deskBrowser.newPage();
    await signIn(desk, 'desk', '/');
    await makeWalkInVisit(desk, code);
    const made = (await desk.getByText(/^Visit MAIN-\d{6}-\d{4,} made\./).textContent()) ?? '';
    const visit = /MAIN-\d{6}-\d{4,}/.exec(made)?.[0] ?? '';
    const sampleId = await labelAndCollect(desk);
    await deskBrowser.close();

    const benchBrowser = await browser.newContext();
    const bench = await benchBrowser.newPage();
    await signIn(bench, 'technologist', '/');
    await acceptAndOpenResult(bench, sampleId, name);
    const result = bench.getByRole('region', { name: `${name} ${code}` });
    await result.getByRole('button', { name: 'Enter Haemoglobin' }).click();
    await result.getByRole('textbox', { name: 'Value in g/dL' }).fill('13.4');
    await result.getByRole('button', { name: 'Save the value' }).click();
    await expect(result.getByText('Haemoglobin recorded.')).toBeVisible();
    const resultPage = new URL(bench.url()).pathname;
    await benchBrowser.close();

    // The lab admin may not see it, until they say why they must.
    const adminBrowser = await browser.newContext();
    const admin = await adminBrowser.newPage();
    await signIn(admin, 'admin', resultPage);
    await admin.getByRole('button', { name: 'Open in an emergency' }).click();
    await expect(admin.getByText('13.4')).toHaveCount(0);
    await admin.getByLabel(/Why must you see this now/).fill(`Invented emergency ${code}`);
    await expectAccessible(admin);
    await admin.getByRole('button', { name: 'Open for one hour' }).click();
    await expect(admin.getByRole('row', { name: /^Haemoglobin HB 13\.4/ })).toBeVisible();
    await admin.goto('/emergency-access');
    const own = admin.getByRole('listitem').filter({ hasText: visit });
    await expect(own.getByText('You opened this one, so someone else reviews it.')).toBeVisible();
    await adminBrowser.close();

    const qualityBrowser = await browser.newContext();
    const quality = await qualityBrowser.newPage();
    await signInThroughKeycloak(quality, 'quality', '/emergency-access');
    const access = quality.getByRole('listitem').filter({ hasText: visit });
    await expect(access.getByText(`Invented emergency ${code}`)).toBeVisible();
    await access.getByLabel(/What did you find/).fill('Invented review for an end-to-end test');
    await expectAccessible(quality);
    await access.getByRole('button', { name: 'It was justified' }).click();
    await expect(access.getByText('Justified', { exact: true })).toBeVisible();
    await qualityBrowser.close();
  });

  test("[REQ-PLAT-029] [REQ-PLAT-030] the lab admin records a technologist's registration and training, and strikes out a wrong entry", async ({
    page,
  }) => {
    const title = `Quality control basics ${inventedLabCode()}`;
    await signIn(page, 'admin', '/');
    await openStaffMember(page, demoStaff.technologist);
    const registration = page.getByRole('form', { name: 'Technologist registration' });
    await registration.getByRole('textbox', { name: /Registration number/ }).fill('INV/2027/14');
    await registration.getByLabel(/Valid until/).fill('2031-12-31');
    await registration.getByRole('button', { name: 'Save the registration' }).click();
    await expect(page.getByText('The registration is saved.')).toBeVisible();

    const training = page.getByRole('form', { name: 'Record training' });
    await training.getByLabel(/^Training/).fill(title);
    await training.getByLabel(/^Given by/).fill('Invented institute');
    await training.getByLabel(/^Completed on/).fill(new Date().toISOString().slice(0, 10));
    await training.getByLabel(/^Hours/).fill('1.5');
    await training.getByRole('button', { name: 'Record the training' }).click();
    const entry = page.getByRole('listitem').filter({ hasText: title });
    await expect(entry).toBeVisible();
    await expectAccessible(page);
    await entry.getByRole('button', { name: `Strike out ${title}` }).click();
    await entry.getByLabel(/Why is it wrong/).fill('Entered for an end-to-end test');
    await entry.getByRole('button', { name: 'Strike it out' }).click();
    await expect(entry.getByText('Struck out', { exact: true })).toBeVisible();

    await page.goto('/staff/registrations');
    await expect(page.getByRole('row', { name: new RegExp(demoStaff.technologist) })).toContainText('31-12-2031');
    await expectAccessible(page);
  });
});
