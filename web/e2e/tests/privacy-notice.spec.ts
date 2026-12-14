import { expect, test } from '@playwright/test';

import { expectAccessible } from './support/accessibility';
import { inventedLabPhone } from './support/demo-tenant';
import { signIn } from './support/staff';

/*
 * The demo tenant's notice text is tools/dev/demo-notices/: demo text that counsel has not approved.
 * Each run publishes the notice's next version, with a phone number of its own.
 */
test.describe('Publishing the privacy notice', () => {
  test('[REQ-CONS-002] the admin previews and publishes the notice; the desk sees it in English and Hindi', async ({
    browser,
  }) => {
    const phone = inventedLabPhone();

    // Each person in a browser of their own.
    const adminBrowser = await browser.newContext();
    const admin = await adminBrowser.newPage();
    await signIn(admin, 'admin', '/privacy-notice');
    await admin.getByRole('button', { name: /^Publish (the privacy notice|a new version)$/ }).click();
    await admin.getByLabel("Lab's legal name").fill('Demo Diagnostics Private Limited');
    await admin.getByLabel('Address', { exact: true }).fill('12 Fixture Road, Pune 411001');
    await admin.getByLabel('Email for privacy requests').fill('privacy@demo-diagnostics.example');
    await admin.getByLabel('Phone for privacy requests').fill(phone);
    await admin.getByRole('button', { name: 'Preview', exact: true }).click();

    const preview = admin.getByRole('region', { name: /^Preview of version \d+$/ });
    await expect(preview.getByText(phone, { exact: false }).first()).toBeVisible();
    await preview.getByRole('button', { name: 'हिन्दी' }).click();
    await expect(preview.getByRole('heading', { name: 'गोपनीयता सूचना' })).toBeVisible();
    await expectAccessible(admin);
    const publish = admin.getByRole('button', { name: /^Publish version \d+$/ });
    const number = (await publish.textContent())?.replace('Publish version ', '');
    await publish.click();
    await expect(admin.getByText(`Version ${number ?? ''} of the privacy notice is published.`)).toBeFocused();
    await adminBrowser.close();

    const deskBrowser = await browser.newContext();
    const desk = await deskBrowser.newPage();
    await signIn(desk, 'desk', '/privacy-notice');
    await expect(desk.getByText(`Version ${number ?? ''}`, { exact: true })).toBeVisible();
    await expect(desk.getByText(phone, { exact: false }).first()).toBeVisible();
    await expect(desk.getByRole('button', { name: /^Publish/ })).toHaveCount(0);
    await desk.getByRole('button', { name: 'हिन्दी' }).click();
    await expect(desk.getByRole('heading', { name: 'गोपनीयता सूचना', level: 2 })).toBeVisible();
    await expectAccessible(desk);
    await deskBrowser.close();
  });
});
