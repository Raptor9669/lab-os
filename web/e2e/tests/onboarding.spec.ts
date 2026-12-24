import { expect, test } from '@playwright/test';

import { expectAccessible } from './support/accessibility';
import { inventedFamilyName } from './support/demo-tenant';
import { choose } from './support/forms';
import { acceptInvitation, STAFF_WEB_URL } from './support/invitations';
import { OPS_CONSOLE_URL, signInToOpsConsole } from './support/ops';

/*
 * A second lab, set up and working in a day (guide §19, 1a.5; docs/runbooks/onboarding.md): our
 * own team sets it up from the ops console (ADR-035), its lab admin accepts the invitation, signs
 * in, imports the lab's patients from its own LIS (ADR-036) and adds their staff, and the desk
 * finds patients by the ID the LIS gave them. Each run sets up a lab of its own.
 */
test.describe('Setting up a lab', () => {
  test('[REQ-PLAT-015] [REQ-SAAS-006] [REQ-IDEN-009] [REQ-IDEN-010] [REQ-PLAT-017] [REQ-PLAT-019] [REQ-CONS-011] a new lab is set up, imports its patients, its admin adds and removes staff, and sees its consent coverage', async ({
    page,
    browser,
    request,
  }) => {
    // Five steps across the ops console, Keycloak's forms and three people's browsers, with an email
    // between them: under a full parallel run it needs most of a journey's usual 30 seconds.
    test.slow();
    const suffix = Date.now().toString(36);
    const lab = { slug: `e2e-${suffix}`, name: `Invented Diagnostics ${suffix}` };
    const admin = {
      displayName: 'Mira Manager',
      email: `admin-${suffix}@labs.example`,
      password: `invented-${suffix}`,
    };
    const desk = { displayName: 'Dev Desk', email: `desk-${suffix}@labs.example`, password: `invented-desk-${suffix}` };
    // Invented people, as the lab's LIS would export them.
    const patients = [`Meera ${inventedFamilyName()}`, `Ravi ${inventedFamilyName()}`];
    const registered = `Asha ${inventedFamilyName()}`;
    const patientList = `lab_reference,full_name,sex,age_years\nlis-1,${patients[0]},F,34\nLIS-2,${patients[1]},M,41\n`;

    await test.step('an operator sets the lab up in the ops console', async () => {
      await signInToOpsConsole(page);
      await expect(page.getByRole('heading', { level: 1, name: 'Labs' })).toBeVisible();
      await expectAccessible(page);

      await page.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Set up a lab' }).click();
      await page.getByLabel('Address').fill(lab.slug);
      await page.getByLabel('Registered name').fill(`${lab.name} Private Limited`);
      await page.getByLabel('Name staff and patients see').fill(lab.name);
      await page.getByLabel('Site name').fill(`${lab.name}, Main Road`);
      await page.getByLabel('State or union territory').fill('IN-MH');
      await page.getByLabel('PIN code').fill('411001');
      await page.getByLabel('Full name').fill(admin.displayName);
      await page.getByLabel('Email').fill(admin.email);
      // The lowest tier comes first: the privacy kit on its own.
      await expect(page.getByLabel('Plan')).toHaveAccessibleDescription('Includes the privacy kit only.');
      await expectAccessible(page);
      await page.getByRole('button', { name: 'Set up the lab' }).click();

      await expect(page.getByRole('heading', { level: 1, name: lab.name })).toBeVisible();
      await expect(page.getByText(`${lab.name} is set up.`, { exact: false })).toBeVisible();
      await expect(page.getByText(/^On \S+, version \d+, since/)).toBeVisible();
      await expectAccessible(page);

      // The ops console's session never reaches the staff web: they are different sites.
      const staffSession = await page.request.get(new URL('/api/v1/platform/session', STAFF_WEB_URL).toString());
      expect(staffSession.status()).toBe(401);
      expect(new URL(page.url()).origin).toBe(new URL(OPS_CONSOLE_URL).origin);
    });

    const adminPage = await test.step('the lab admin accepts the invitation and signs in', async () => {
      const signedIn = await acceptInvitation(browser, request, admin);
      await expect(signedIn.getByText(lab.name)).toBeVisible();
      // The lab is on the privacy kit only: its patients and privacy notice, but no test catalogue.
      const navigation = signedIn.getByRole('navigation', { name: 'Main' });
      await expect(navigation.getByRole('link', { name: 'Privacy notice' })).toBeVisible();
      await expect(navigation.getByRole('link', { name: 'Patients' })).toBeVisible();
      await expect(navigation.getByRole('link', { name: 'Test catalogue' })).toHaveCount(0);
      return signedIn;
    });

    await test.step("the lab admin imports the lab's patients from its LIS, and again without doubling them", async () => {
      await adminPage.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Patients' }).click();
      await adminPage.getByRole('link', { name: 'Import patients' }).click();
      const file = { name: 'patients.csv', mimeType: 'text/csv', buffer: Buffer.from(patientList) };
      await adminPage.getByLabel('Patient list (CSV)').setInputFiles(file);
      await expectAccessible(adminPage);
      await adminPage.getByRole('button', { name: 'Import' }).click();
      await expect(adminPage.getByText('2 patients added.')).toBeVisible();

      await adminPage.getByLabel('Patient list (CSV)').setInputFiles(file);
      await adminPage.getByRole('button', { name: 'Import' }).click();
      await expect(adminPage.getByText('0 patients added.')).toBeVisible();
      await expect(adminPage.getByText('2 patients were in Lab OS already, and are left as they are.')).toBeVisible();
    });

    await test.step('the lab admin adds someone at the front desk, who signs in', async () => {
      await adminPage.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Staff' }).click();
      await expect(adminPage.getByRole('link', { name: admin.displayName })).toBeVisible();
      await expectAccessible(adminPage);
      await adminPage.getByRole('link', { name: 'Add a staff member' }).click();
      await adminPage.getByLabel('Full name').fill(desk.displayName);
      await adminPage.getByLabel('Work email').fill(desk.email);
      await adminPage.getByRole('checkbox', { name: 'Front desk' }).check();
      await expectAccessible(adminPage);
      await adminPage.getByRole('button', { name: 'Add' }).click();
      await expect(adminPage.getByText(`${desk.displayName} is added.`, { exact: false })).toBeVisible();

      const deskPage = await acceptInvitation(browser, request, desk);
      const navigation = deskPage.getByRole('navigation', { name: 'Main' });
      await expect(navigation.getByRole('link', { name: 'Privacy notice' })).toBeVisible();
      await expect(navigation.getByRole('link', { name: 'Staff' })).toHaveCount(0);

      // The desk finds an imported patient by the ID the LIS gave them, in any letter case.
      await navigation.getByRole('link', { name: 'Patients' }).click();
      const lookup = deskPage.getByRole('textbox', { name: /Patient's ID in your LIS/ });
      await lookup.fill('Lis-1');
      await deskPage.getByRole('button', { name: 'Find' }).click();
      await expect(deskPage.getByRole('row', { name: new RegExp(patients[0] ?? '') })).toBeVisible();
      await expectAccessible(deskPage);

      // Someone the LIS has just registered is new to Lab OS: the desk adds them with that ID.
      await lookup.fill('LIS-3');
      await deskPage.getByRole('button', { name: 'Find' }).click();
      await deskPage.getByRole('link', { name: 'Add this patient' }).click();
      await expect(deskPage.getByRole('textbox', { name: /Patient's ID in your LIS/ })).toHaveValue('LIS-3');
      await deskPage.getByRole('textbox', { name: 'Full name' }).fill(registered);
      await choose(deskPage, 'Sex', 'Female');
      await deskPage.getByRole('textbox', { name: 'Date of birth' }).fill('04-02-1990');
      await expectAccessible(deskPage);
      await deskPage.getByRole('button', { name: 'Register patient' }).click();
      await expect(deskPage.getByText('Patient P00000003 registered.')).toBeVisible();
      await expect(deskPage.getByText('LIS-3', { exact: true })).toBeVisible();

      // When they leave, the lab admin deactivates them, and their next action is refused.
      await adminPage.getByRole('button', { name: 'Deactivate' }).click();
      await adminPage.getByRole('button', { name: 'Yes, deactivate' }).click();
      await expect(adminPage.getByText(`${desk.displayName} is deactivated.`)).toBeVisible();
      await expectAccessible(adminPage);
      // A lookup they haven't made yet is a request of its own, never a screen already loaded.
      await deskPage.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Patients' }).click();
      await deskPage.getByRole('textbox', { name: /Patient's ID in your LIS/ }).fill('LIS-2');
      await deskPage.getByRole('button', { name: 'Find' }).click();
      await expect(deskPage.getByText("You don't have permission to do this. Ask your lab admin.")).toBeVisible();
      await deskPage.context().close();
    });

    await test.step('the lab admin sees how many registrations have consent, and who has none', async () => {
      await adminPage.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Privacy notice' }).click();
      await adminPage.getByRole('link', { name: 'Consent coverage' }).click();
      await expect(adminPage.getByRole('heading', { level: 1, name: 'Consent coverage' })).toBeVisible();
      // The patients imported from the LIS are not registrations; the one the desk added is, without consent yet.
      await expect(adminPage.locator('dt:text-is("Registered") + dd')).toHaveText('1');
      await expect(adminPage.locator('dt:text-is("With consent") + dd')).toHaveText('0');
      await expect(adminPage.locator('dt:text-is("Covered") + dd')).toHaveText('0%');
      const missing = adminPage.getByRole('table', { name: 'Registered without consent' });
      await expect(missing.getByRole('row', { name: /P00000003/ })).toContainText(registered);
      await expect(missing.getByRole('row', { name: /P00000003/ })).toContainText('LIS-3');
      await expectAccessible(adminPage);
    });

    await adminPage.context().close();
  });
});
