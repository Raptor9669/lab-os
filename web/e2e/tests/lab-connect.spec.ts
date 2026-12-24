import { expect, test } from '@playwright/test';

import { expectAccessible } from './support/accessibility';
import { inventedLabCode } from './support/demo-tenant';
import { Agent, enrolPc, startFakePrinter } from './support/lab-connect';
import { signIn } from './support/staff';
import { addOrderableTest, priceWalkIn } from './support/tests';
import { makeWalkInVisit } from './support/visits';

/*
 * Each run enrols a PC of its own, running the agent the agent project built, with a printer of
 * its own on the loopback, and revokes the PC at the end.
 */
test.describe('Lab Connect', () => {
  test("[REQ-CONN-001] [REQ-CONN-003] [REQ-CONN-006] [REQ-SPEC-005] the lab admin adds a PC and its label printer, the desk prints a visit's labels on it, and the admin revokes it", async ({
    browser,
    baseURL,
  }) => {
    // Two people, an agent that starts its own JVM twice, and a printer: three times a journey's usual time.
    test.slow();
    const code = inventedLabCode();
    const pc = `Desk PC ${code}`;
    const printerName = `Label printer ${code}`;
    const printer = await startFakePrinter();
    const agent = new Agent();
    try {
      await addOrderableTest(browser, code, `Blood count ${code}`);
      await priceWalkIn(browser, code, '450');

      const adminBrowser = await browser.newContext();
      const admin = await adminBrowser.newPage();
      await signIn(admin, 'admin', '/');
      await admin.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Lab Connect' }).click();
      const device = await enrolPc(admin, agent, baseURL ?? '', pc);
      await expect(device.getByText('0.1.0')).toBeVisible();

      await device.getByRole('button', { name: `Add a printer to ${pc}` }).click();
      await device.getByRole('textbox', { name: "The printer's name" }).fill(printerName);
      await device.getByRole('textbox', { name: "Address on the lab's network" }).fill('127.0.0.1');
      await device.getByRole('textbox', { name: 'Port' }).fill(String(printer.port));
      await device.getByRole('button', { name: 'Add the printer' }).click();
      await expect(device.getByText(`${printerName} added.`)).toBeVisible();
      await expectAccessible(admin);

      const deskBrowser = await browser.newContext();
      const desk = await deskBrowser.newPage();
      await signIn(desk, 'desk', '/');
      await makeWalkInVisit(desk, code);
      const samples = desk.getByRole('region', { name: 'Samples' });
      await samples.getByRole('button', { name: 'Make labels' }).click();
      await expect(samples.getByText('Labels made: 1 tube.')).toBeVisible();
      const sampleId = (
        (await samples
          .getByRole('cell')
          .filter({ hasText: /^\d{10}$/ })
          .textContent()) ?? ''
      ).trim();
      await samples.getByRole('combobox', { name: 'Label printer' }).selectOption({ label: printerName });
      await samples.getByRole('button', { name: 'Print all labels' }).click();

      await expect(samples.getByText(`1 label printed on ${printerName}.`)).toBeVisible({ timeout: 15_000 });
      expect(printer.jobs).toHaveLength(1);
      const label = printer.jobs[0] ?? '';
      expect(label).toMatch(/^\^XA/);
      expect(label).toContain(`^BCN,60,N,N,N,A^FD${sampleId}^FS`);
      expect(label).toContain(`^FD${code}^FS`);
      await expectAccessible(desk);
      await deskBrowser.close();

      await device.getByRole('button', { name: `Revoke ${pc}` }).click();
      await device.getByRole('button', { name: 'Revoke the PC' }).click();
      await expect(device.getByText(`${pc} is revoked.`)).toBeVisible();
      await adminBrowser.close();
    } finally {
      await agent.stop();
      await printer.close();
    }
  });

  test('[REQ-CONN-012] the lab admin says who hears when a PC of the other site goes offline, then tells no one', async ({
    page,
  }) => {
    await signIn(page, 'admin', '/lab-connect');
    const alerts = page.getByRole('region', { name: 'Offline alerts' });
    // The second site has no PC in any journey, so nobody is emailed while this runs.
    const change = alerts.getByRole('button', { name: /^Change who hears for / }).last();
    const site = ((await change.getAttribute('aria-label')) ?? '').replace('Change who hears for ', '');
    await change.click();
    const form = page.getByRole('form', { name: `Offline alerts for ${site}` });
    await form.getByRole('textbox', { name: 'Email address' }).fill('offline@lab.example');
    await expectAccessible(page);
    await form.getByRole('button', { name: 'Save' }).click();
    await expect(page.getByText(`Alerts for ${site} are saved.`)).toBeVisible();
    await expect(alerts.getByText(/^offline@lab\.example, on /)).toBeVisible();
    await change.click();
    await form.getByRole('textbox', { name: 'Email address' }).clear();
    await form.getByRole('button', { name: 'Save' }).click();
    await expect(alerts.getByText(/^offline@lab\.example, on /)).toHaveCount(0);
  });
});
