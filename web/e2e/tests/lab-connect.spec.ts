import { expect, test } from '@playwright/test';

import { expectAccessible } from './support/accessibility';
import { inventedLabCode } from './support/demo-tenant';
import { Agent, startFakePrinter } from './support/lab-connect';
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
      await admin.getByRole('button', { name: 'Add a PC' }).click();
      const enrol = admin.getByRole('region', { name: 'Add a PC' });
      await enrol.getByRole('combobox', { name: 'Site' }).selectOption({ label: 'Demo Diagnostics, Sector 14' });
      await enrol.getByRole('textbox', { name: "The PC's name" }).fill(pc);
      await enrol.getByRole('button', { name: 'Make a code' }).click();
      const made = admin.getByRole('region', { name: `Enrol ${pc}` });
      await expect(made.getByText('One-time code')).toBeVisible();
      const command = (await made.locator('code').textContent()) ?? '';
      const [, lab = '', oneTimeCode = ''] = /--lab (\S+) --code (\S+)$/.exec(command) ?? [];
      await expectAccessible(admin);

      agent.enrol(baseURL ?? '', lab, oneTimeCode);
      agent.run();
      await made.getByRole('button', { name: 'Done' }).click();
      const device = admin.getByRole('region', { name: pc, exact: true });
      await expect(async () => {
        await admin.reload();
        await expect(device.getByText('Online', { exact: true })).toBeVisible({ timeout: 1_000 });
      }).toPass({ timeout: 30_000 });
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
});
