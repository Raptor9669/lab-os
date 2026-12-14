import { expect, test } from '@playwright/test';

import { expectAccessible } from './support/accessibility';
import { emailTo } from './support/messages';
import { decodeSecret } from './support/one-time-code';
import { OPS_CONSOLE_URL, signInToOpsConsole } from './support/ops';
import { enterOneTimeCode } from './support/staff';

/*
 * Our own team sets a lab up from the ops console (guide §19, 1a.5; ADR-035), so a second lab is
 * working the same day: its lab admin accepts the invitation, sets up an authenticator and signs
 * in to the staff web, in their own browser.
 */
test.describe('Setting up a lab', () => {
  test('[REQ-PLAT-015] [REQ-SAAS-006] an operator sets up a lab, whose admin accepts the invitation and signs in', async ({
    page,
    browser,
    request,
  }) => {
    const suffix = Date.now().toString(36);
    const lab = {
      slug: `e2e-${suffix}`,
      name: `Invented Diagnostics ${suffix}`,
      admin: 'Mira Manager',
      email: `admin-${suffix}@labs.example`,
    };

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
    await page.getByLabel('Full name').fill(lab.admin);
    await page.getByLabel('Email').fill(lab.email);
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

    // The lab admin, in their own browser, follows the link in Keycloak's invitation.
    const invitation = await emailTo(request, lab.email);
    const link = /https?:\/\/\S+\/login-actions\/action-token\?\S+/.exec(invitation)?.[0];
    expect(link, 'the invitation has a link to set a password').toBeDefined();
    const admin = await (await browser.newContext({ locale: 'en-IN', timezoneId: 'Asia/Kolkata' })).newPage();
    await admin.goto(link ?? '');
    const proceed = admin.getByRole('link', { name: /Click here to proceed/ });
    const newPassword = admin.getByLabel('New Password', { exact: true });
    await expect(proceed.or(newPassword)).toBeVisible();
    if (await proceed.isVisible()) await proceed.click();
    const password = `invented-${suffix}`;
    await newPassword.fill(password);
    await admin.getByLabel('Confirm password').fill(password);
    await admin.getByRole('button', { name: 'Submit' }).click();
    await expect(admin.getByText('Your account has been updated.')).toBeVisible();

    // Their first sign-in sets up an authenticator; the next, with a code, lets them in.
    await admin.goto('http://localhost:8080/');
    await admin.getByLabel('Username or email').fill(lab.email);
    await admin.getByRole('button', { name: 'Sign In' }).click();
    await admin.getByLabel('Password', { exact: true }).fill(password);
    await admin.getByRole('button', { name: 'Sign In' }).click();
    await admin.getByRole('link', { name: 'Unable to scan?' }).click();
    const key = decodeSecret(await admin.locator('#kc-totp-secret-key').innerText());
    await enterOneTimeCode(admin, lab.email, key, 'Submit');
    await admin.getByRole('button', { name: 'Sign in again' }).click();
    await admin.getByLabel('Password', { exact: true }).fill(password);
    await admin.getByRole('button', { name: 'Sign In' }).click();
    await enterOneTimeCode(admin, lab.email, key, 'Sign In');
    await expect(admin.getByText(`Signed in as ${lab.admin}`)).toBeVisible();
    await expect(admin.getByText(lab.name)).toBeVisible();

    // The lab is on the privacy kit only: no patients, but the privacy notice.
    const navigation = admin.getByRole('navigation', { name: 'Main' });
    await expect(navigation.getByRole('link', { name: 'Privacy notice' })).toBeVisible();
    await expect(navigation.getByRole('link', { name: 'Patients' })).toHaveCount(0);
    await admin.context().close();
  });
});
