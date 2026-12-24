import { expect, test } from '@playwright/test';

import { expectAccessible } from './support/accessibility';
import { inventedLabCode } from './support/demo-tenant';
import { SyntheticHl7Analyzer } from './support/hl7-analyzer';
import { Agent, enrolPc } from './support/lab-connect';
import { signIn } from './support/staff';
import { addOrderableTest } from './support/tests';

/*
 * Each run sets up a synthetic HL7 analyzer of its own on the loopback, reached by a PC of its own.
 * The analyzer is retired and the PC revoked at the end. Lots, targets and values are made up.
 */
test.describe('QC from an analyzer', () => {
  test('[REQ-INST-015] [REQ-QUAL-013] [REQ-QUAL-014] a control value sent over HL7 waits until the lab says which material its sample ID is, and is then recorded and checked', async ({
    browser,
    baseURL,
  }) => {
    // Three people and an agent that starts its own JVM twice: three times a journey's usual time.
    test.slow();
    const code = inventedLabCode();
    const pc = `QC PC ${code}`;
    const name = `Haematology HL7 ${code}`;
    const analyzer = await SyntheticHl7Analyzer.start();
    const agent = new Agent();
    try {
      await addOrderableTest(browser, code, `Blood count ${code}`);
      const adminBrowser = await browser.newContext();
      const admin = await adminBrowser.newPage();
      await signIn(admin, 'admin', '/');
      const device = await enrolPc(admin, agent, baseURL ?? '', pc);
      await admin.goto('/analyzers');
      await admin.getByRole('button', { name: 'Add an analyzer' }).click();
      const settings = admin.getByRole('form', { name: 'Add an analyzer' });
      await settings.getByRole('textbox', { name: 'Name at the lab' }).fill(name);
      await settings.getByRole('textbox', { name: 'Make' }).fill('Synthetic');
      await settings.getByRole('textbox', { name: 'Model' }).fill('HL7');
      await settings
        .getByRole('combobox', { name: 'Lab Connect PC' })
        .selectOption({ label: `${pc}, Demo Diagnostics, Sector 14` });
      await settings.getByRole('radio', { name: "The analyzer is on the PC's serial port" }).check();
      await expect(settings.getByRole('combobox', { name: 'Baud rate' })).toHaveValue('9600');
      await expectAccessible(admin);
      await settings.getByRole('radio', { name: 'The PC connects to the analyzer' }).check();
      await settings.getByRole('textbox', { name: "The analyzer's address" }).fill('127.0.0.1');
      await settings.getByRole('textbox', { name: 'Port' }).fill(String(analyzer.port));
      await settings
        .getByRole('combobox', { name: 'It speaks' })
        .selectOption({ label: 'HL7 v2.5 or later, sample ID in SPM-2' });
      await settings.getByRole('button', { name: 'Add the analyzer' }).click();
      await expect(admin.getByRole('heading', { level: 1, name })).toBeVisible();
      const codes = admin.getByRole('region', { name: 'Test codes' });
      await codes.getByRole('button', { name: 'Add a test code' }).click();
      const mapping = codes.getByRole('form', { name: `Add a test code to ${name}` });
      await mapping.getByRole('textbox', { name: "Analyzer's code" }).fill('HGB');
      await mapping.getByRole('combobox', { name: 'Test' }).selectOption({ label: `Blood count ${code} (${code})` });
      await mapping.getByRole('combobox', { name: 'Parameter' }).selectOption({ label: 'Haemoglobin (HB)' });
      await mapping.getByRole('button', { name: 'Draft the code' }).click();
      await expect(codes.getByText('Code HGB drafted. A signatory approves it.')).toBeVisible();
      const analyzerPage = admin.url();

      const signatoryBrowser = await browser.newContext();
      const signatory = await signatoryBrowser.newPage();
      await signIn(signatory, 'signatory', new URL(analyzerPage).pathname);
      await signatory.getByRole('button', { name: 'Approve code HGB' }).click();
      await expect(signatory.getByText('Code HGB approved.')).toBeVisible();
      const approval = signatory.getByRole('form', { name: 'Approve the interface validation' });
      await approval.getByRole('textbox', { name: 'Evidence' }).fill('Synthetic run for an end-to-end test.');
      await approval.getByRole('button', { name: 'Approve and go live' }).click();
      await expect(signatory.getByText(`${name} is live. Its results now reach patients.`)).toBeVisible();

      await signatory.goto('/qc-setup');
      const material = signatory.getByRole('form', { name: 'Add material' });
      await material.getByRole('textbox', { name: /^Name/ }).fill(`HL7 control ${code}`);
      await material.getByRole('textbox', { name: /^Lot/ }).fill(code);
      await material.getByRole('textbox', { name: /^Expires on/ }).fill('31-12-2099');
      await material.getByRole('button', { name: 'Add material' }).click();
      const control = `HL7 control ${code}, lot ${code}, level 1`;
      await expect(signatory.getByText(`${control} added.`)).toBeVisible();
      const target = signatory.getByRole('form', { name: 'Set target' });
      await target.getByRole('combobox', { name: /^Analyzer/ }).selectOption({ label: name });
      await target.getByRole('combobox', { name: /^Parameter/ }).selectOption({ label: `${code}: HB` });
      await target.getByRole('combobox', { name: /^Material/ }).selectOption({ label: control });
      await target.getByRole('textbox', { name: /^Mean/ }).fill('13.0');
      await target.getByRole('textbox', { name: /^SD/ }).fill('0.2');
      await target.getByRole('textbox', { name: /^How it was worked out/ }).fill('Synthetic target');
      await target.getByRole('button', { name: 'Set target' }).click();
      await expect(signatory.getByText('Target set.')).toBeVisible();

      // The analyzer sends a control 5 SD high, by a sample ID nobody has set up.
      await expect.poll(() => analyzer.connected, { timeout: 30_000 }).toBe(true);
      const sampleId = `QC-${code}`;
      expect(await analyzer.send({ sampleId, code: 'HGB', value: '14.0', units: 'g/dL' })).toBe('AA');
      const waiting = signatory.getByRole('region', { name, exact: true });
      await expect(async () => {
        await signatory.goto('/qc');
        await expect(waiting.getByRole('row', { name: new RegExp(`${sampleId} HGB 14\\.0`) })).toBeVisible({
          timeout: 2_000,
        });
      }).toPass({ timeout: 30_000 });
      await expect(waiting.getByText('Say which material this sample ID is, in QC set-up.')).toBeVisible();
      await expectAccessible(signatory);

      await signatory.goto('/qc-setup');
      const controls = signatory.getByRole('form', { name: 'Set sample ID' });
      await controls.getByRole('combobox', { name: /^Analyzer/ }).selectOption({ label: name });
      await controls.getByRole('textbox', { name: /^Sample ID/ }).fill(sampleId);
      await controls.getByRole('combobox', { name: /^Material/ }).selectOption({ label: control });
      await controls.getByRole('button', { name: 'Set sample ID' }).click();
      await expect(signatory.getByText(`${sampleId} saved.`)).toBeVisible();
      await expectAccessible(signatory);

      // Recorded now, it fails 1-3s, so the test's results from the analyzer are held.
      await signatory.goto('/qc');
      await waiting.getByRole('button', { name: `Record now: waiting values of ${name}` }).click();
      await expect(signatory.getByText(`${name}: values recorded 1, still waiting 0.`)).toBeVisible();
      await expect(signatory.getByRole('region', { name: `Blood count ${code} on ${name}` })).toBeVisible();
      await signatoryBrowser.close();

      await admin.goto(analyzerPage);
      await admin.getByRole('button', { name: 'Retire', exact: true }).click();
      await admin.getByRole('button', { name: 'Retire the analyzer' }).click();
      await expect(admin.getByText(`${name} is retired.`)).toBeVisible();
      await admin.goto('/lab-connect');
      await device.getByRole('button', { name: `Revoke ${pc}` }).click();
      await device.getByRole('button', { name: 'Revoke the PC' }).click();
      await expect(device.getByText(`${pc} is revoked.`)).toBeVisible();
      await adminBrowser.close();
    } finally {
      await agent.stop();
      await analyzer.close();
    }
  });
});
