import { expect, test } from '@playwright/test';

import { expectAccessible } from './support/accessibility';
import { signInToOpsConsole } from './support/ops';
import { signIn } from './support/staff';

/*
 * Support sessions (ADR-089): our team asks the demo lab's admin to see the lab, the admin lets
 * them in, and our operator opens the lab's staff web, read-only, until the admin ends the session.
 * Each run's request carries a reason of its own, so runs never act on each other's sessions.
 */
test.describe('Support sessions', () => {
  test('[REQ-SAAS-007] [REQ-SAAS-008] [REQ-SAAS-009] [REQ-CONN-011] [REQ-INTG-005] our team asks, the lab admin lets them in, and they see the lab read-only until it ends', async ({
    page,
    browser,
  }) => {
    // The ops console, the staff web and Keycloak's forms, in two people's browsers.
    test.slow();
    const reason = `Printing fails at the front desk, run ${Date.now().toString(36)}`;
    const adminBrowser = await browser.newContext();
    const admin = await adminBrowser.newPage();
    try {
      const card = await test.step('an operator asks the demo lab for a read-only session', async () => {
        await signInToOpsConsole(page);
        await page.getByRole('link', { name: 'Demo Diagnostics' }).click();
        // How the lab's services are doing shows without a session: none of it is patient data.
        await expect(page.getByRole('region', { name: 'Lab Connect devices' })).toBeVisible();
        await expect(page.getByRole('region', { name: 'Failed messages' })).toBeVisible();
        const support = page.getByRole('region', { name: 'Support sessions' });
        const form = support.getByRole('form', { name: 'Ask for a session' });
        await form.getByLabel('Reason').fill(reason);
        await form.getByLabel('For').selectOption({ label: '15 minutes' });
        await form.getByRole('button', { name: 'Ask for a session' }).click();
        await expect(support.getByText('Request sent. The lab admin sees it under Support access.')).toBeVisible();
        await expect(support.getByRole('listitem').filter({ hasText: reason })).toContainText('Waiting for the lab');
        await expectAccessible(page);
        return support;
      });

      await test.step('the lab admin approves it under Support access', async () => {
        await signIn(admin, 'admin', '/');
        await admin.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Support access' }).click();
        const row = admin.getByRole('row').filter({ hasText: reason });
        await expect(row).toContainText('Waiting for you');
        await expectAccessible(admin);
        await row.getByRole('button', { name: 'Approve the request from Omkar Operator' }).click();
        await expect(admin.getByText('Omkar Operator can now see your lab, read-only.')).toBeVisible();
        await expect(row).toContainText('Active');
      });

      const lab = await test.step('the operator opens the lab, read-only, in a tab of its own', async () => {
        await page.reload();
        const session = card.getByRole('listitem').filter({ hasText: reason });
        await expect(session).toContainText('Active');
        const [opened] = await Promise.all([
          page.waitForEvent('popup'),
          session.getByRole('button', { name: 'Open the lab' }).click(),
        ]);
        await expect(
          opened.getByText(/^Support session: you are seeing Demo Diagnostics read-only until/),
        ).toBeVisible();
        await expect(opened.getByText('Signed in as Omkar Operator')).toBeVisible();
        const navigation = opened.getByRole('navigation', { name: 'Main' });
        await expect(navigation.getByRole('link', { name: 'Patients' })).toBeVisible();
        // Seeing, never changing: nothing that registers, records or approves.
        await expect(navigation.getByRole('link', { name: 'New patient' })).toHaveCount(0);
        await expect(navigation.getByRole('link', { name: 'Support access' })).toHaveCount(0);
        await expectAccessible(opened);
        return opened;
      });

      await test.step('the lab admin ends the session, and the next request signs the operator out', async () => {
        await admin
          .getByRole('row')
          .filter({ hasText: reason })
          .getByRole('button', { name: 'End the session of Omkar Operator' })
          .click();
        await expect(admin.getByText('The session of Omkar Operator has ended.')).toBeVisible();

        await lab.reload();
        await expect(lab.getByRole('heading', { name: 'The support session has ended' })).toBeVisible();
        await page.reload();
        await expect(card.getByRole('listitem').filter({ hasText: reason })).toContainText('Ended');
      });
    } finally {
      await adminBrowser.close();
    }
  });
});
