import { expect, test } from '@playwright/test';

import { expectAccessible } from './support/accessibility';
import { acceptInvitation } from './support/invitations';
import { OPS_CONSOLE_URL, signInToOpsConsole } from './support/ops';

/*
 * A second lab, set up and working in a day (guide §19, 1a.5; docs/runbooks/onboarding.md): our
 * own team sets it up from the ops console (ADR-035), its lab admin accepts the invitation and
 * signs in, and adds their staff. Each run sets up a lab of its own.
 */
test.describe('Setting up a lab', () => {
  test('[REQ-PLAT-015] [REQ-SAAS-006] [REQ-PLAT-017] [REQ-PLAT-019] a new lab is set up, and its admin adds and removes staff', async ({
    page,
    browser,
    request,
  }) => {
    const suffix = Date.now().toString(36);
    const lab = { slug: `e2e-${suffix}`, name: `Invented Diagnostics ${suffix}` };
    const admin = {
      displayName: 'Mira Manager',
      email: `admin-${suffix}@labs.example`,
      password: `invented-${suffix}`,
    };
    const desk = { displayName: 'Dev Desk', email: `desk-${suffix}@labs.example`, password: `invented-desk-${suffix}` };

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
      const staffSession = await page.request.get('http://localhost:8080/api/v1/platform/session');
      expect(staffSession.status()).toBe(401);
      expect(new URL(page.url()).origin).toBe(new URL(OPS_CONSOLE_URL).origin);
    });

    const adminPage = await test.step('the lab admin accepts the invitation and signs in', async () => {
      const signedIn = await acceptInvitation(browser, request, admin);
      await expect(signedIn.getByText(lab.name)).toBeVisible();
      // The lab is on the privacy kit only: no patients, but the privacy notice and its staff.
      const navigation = signedIn.getByRole('navigation', { name: 'Main' });
      await expect(navigation.getByRole('link', { name: 'Privacy notice' })).toBeVisible();
      await expect(navigation.getByRole('link', { name: 'Patients' })).toHaveCount(0);
      return signedIn;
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

      // When they leave, the lab admin deactivates them, and their next action is refused.
      await adminPage.getByRole('button', { name: 'Deactivate' }).click();
      await adminPage.getByRole('button', { name: 'Yes, deactivate' }).click();
      await expect(adminPage.getByText(`${desk.displayName} is deactivated.`)).toBeVisible();
      await expectAccessible(adminPage);
      await deskPage.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Privacy notice' }).click();
      await expect(deskPage.getByText("You don't have permission to do this. Ask your lab admin.")).toBeVisible();
      await deskPage.context().close();
    });

    await adminPage.context().close();
  });
});
