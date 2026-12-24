import { type APIRequestContext, type Browser, expect, type Page, test } from '@playwright/test';

import { expectAccessible } from './support/accessibility';
import { acceptInvitation, type Newcomer } from './support/invitations';
import { openStaffMember, signIn } from './support/staff';
import { registerWalkIn } from './support/visits';

/*
 * The day-end close (ADR-056). A closed day takes no more of that person's money at the site, so
 * each run closes the day of a newcomer of its own, and never the demo desk's.
 */
test.describe('Day-end close', () => {
  test('[REQ-BILL-013] [REQ-PLAT-034] a newcomer at the desk takes money, closes the day with a reason for a shortfall, and the admin sees it and corrects their name', async ({
    browser,
    request,
  }) => {
    // An invitation by email and a first sign-in with an authenticator come before the close.
    test.slow();
    const suffix = Date.now().toString(36);
    const newcomer = {
      displayName: `Cash Desk ${suffix}`,
      email: `cash-${suffix}@labs.example`,
      password: `invented-cash-${suffix}`,
    };

    const adminBrowser = await browser.newContext();
    const admin = await adminBrowser.newPage();
    await signIn(admin, 'admin', '/');
    await admin.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Staff' }).click();
    await admin.getByRole('link', { name: 'Add a staff member' }).click();
    await admin.getByLabel('Full name').fill(newcomer.displayName);
    await admin.getByLabel('Work email').fill(newcomer.email);
    await admin.getByRole('checkbox', { name: 'Front desk at Demo Diagnostics, Sector 14' }).check();
    await admin.getByRole('button', { name: 'Add' }).click();
    await expect(admin.getByText(`${newcomer.displayName} is added.`, { exact: false })).toBeVisible();
    let knownAs = newcomer.displayName;
    try {
      await closeTheDay(browser, request, admin, newcomer);

      await openStaffMember(admin, knownAs);
      const corrected = `Cash Counter ${suffix}`;
      const name = admin.getByRole('form', { name: 'Name' });
      await name.getByRole('textbox', { name: 'Name' }).fill(corrected);
      await name.getByRole('button', { name: 'Save name' }).click();
      await expect(admin.getByRole('heading', { level: 1, name: corrected })).toBeVisible();
      knownAs = corrected;
      await expect(admin.getByText('The name is saved.')).toBeVisible();
      await expectAccessible(admin);
    } finally {
      // The demo lab's plan has room for so many staff: the newcomer leaves, however the run went.
      await openStaffMember(admin, knownAs);
      await admin.getByRole('button', { name: 'Deactivate' }).click();
      await admin.getByRole('button', { name: 'Yes, deactivate' }).click();
      await expect(admin.getByText(`${knownAs} is deactivated.`)).toBeVisible();
      await adminBrowser.close();
    }
  });
});

/**
 * The newcomer takes an advance, closes the day short with a reason, and can take no more there;
 * the admin sees the close.
 */
async function closeTheDay(
  browser: Browser,
  request: APIRequestContext,
  admin: Page,
  newcomer: Newcomer,
): Promise<void> {
  const desk = await acceptInvitation(browser, request, newcomer);
  await registerWalkIn(desk);
  const money = desk.getByRole('region', { name: 'Advances and dues' });
  await money.getByRole('button', { name: 'Take an advance' }).click();
  const advance = money.getByRole('form', { name: 'Take an advance' });
  await advance.getByRole('combobox', { name: 'Site' }).selectOption({ label: 'Demo Diagnostics, Sector 14' });
  await advance.getByRole('textbox', { name: 'Amount (₹)' }).fill('500');
  await advance.getByRole('button', { name: 'Take advance' }).click();
  await expect(desk.getByRole('heading', { level: 1, name: 'Advance receipt' })).toBeVisible();
  const record = desk.getByRole('link', { name: 'Back to the patient' });
  const patientUrl = (await record.getAttribute('href')) ?? '';

  await desk.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Close my day' }).click();
  await expect(desk.getByRole('heading', { level: 1, name: 'Close my day' })).toBeVisible();
  const site = desk.getByRole('combobox', { name: 'Site' });
  await expect(desk.getByText('Cash expected')).toBeVisible();
  if (await site.isVisible()) await site.selectOption({ label: 'Demo Diagnostics, Sector 14' });
  await expect(desk.getByText('(₹500 in, ₹0 given back)')).toBeVisible();
  const form = desk.getByRole('form', { name: 'What you counted' });
  await form.getByRole('textbox', { name: 'Cash counted (₹)' }).fill('490');
  await form.getByRole('textbox', { name: 'UPI received (₹)' }).fill('0');
  await form.getByRole('textbox', { name: 'Card machine total (₹)' }).fill('0');
  await expect(form.getByText('₹10 short')).toBeVisible();
  await form.getByRole('textbox', { name: 'Why it differs' }).fill('Change given short');
  await expectAccessible(desk);
  await form.getByRole('button', { name: 'Close the day' }).click();
  await expect(desk.getByText(/^Day closed at .+\. It takes no more money from you at this site\.$/)).toBeVisible();
  await expectAccessible(desk);

  await desk.goto(patientUrl);
  await money.getByRole('button', { name: 'Take an advance' }).click();
  await advance.getByRole('combobox', { name: 'Site' }).selectOption({ label: 'Demo Diagnostics, Sector 14' });
  await advance.getByRole('textbox', { name: 'Amount (₹)' }).fill('100');
  await advance.getByRole('button', { name: 'Take advance' }).click();
  await expect(advance.getByRole('alert')).toContainText('This day is closed at this site');
  await desk.context().close();

  await admin.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Day-end closes' }).click();
  const row = admin
    .getByRole('region', { name: 'Closed' })
    .getByRole('row', { name: new RegExp(newcomer.displayName) });
  await expect(row).toContainText('₹490 counted, ₹500 expected');
  await expect(row).toContainText('₹10 short');
  await expect(row).toContainText('Change given short');
  await expectAccessible(admin);
}
