import { expect, test, type Page } from '@playwright/test';

import { expectAccessible } from './support/accessibility';
import { SyntheticAnalyzer } from './support/analyzer';
import { inventedLabCode } from './support/demo-tenant';
import { Agent, enrolPc } from './support/lab-connect';
import { signIn } from './support/staff';
import { addOrderableTest, priceWalkIn } from './support/tests';
import { makeWalkInVisit } from './support/visits';

/*
 * Each run sets up an analyzer of its own: a synthetic one on the loopback, reached by a PC of its
 * own running the agent the agent project built. The analyzer is retired and the PC revoked at the
 * end. Values and ranges are made up: the range is the placeholder support/tests.ts gives.
 */
test.describe('Results', () => {
  test("[REQ-INST-005] [REQ-INST-006] [REQ-INST-009] [REQ-INST-011] [REQ-RSLT-001] [REQ-RSLT-002] [REQ-RSLT-003] [REQ-RSLT-005] [REQ-RSLT-007] an analyzer's result for a mistyped sample is assigned to its sample, flagged against the range, and validated at the bench", async ({
    browser,
    baseURL,
  }) => {
    // Four people, an agent that starts its own JVM twice, and an analyzer: three times a journey's usual time.
    test.slow();
    const code = inventedLabCode();
    const pc = `Bench PC ${code}`;
    const analyzerName = `Haematology ${code}`;
    const analyzer = await SyntheticAnalyzer.start();
    const agent = new Agent();
    try {
      await addOrderableTest(browser, code, `Blood count ${code}`);
      await priceWalkIn(browser, code, '450');

      // The lab admin connects a PC, sets up the analyzer it reaches, and maps its haemoglobin code.
      const adminBrowser = await browser.newContext();
      const admin = await adminBrowser.newPage();
      await signIn(admin, 'admin', '/');
      const device = await enrolPc(admin, agent, baseURL ?? '', pc);
      await admin.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Analyzers' }).click();
      await admin.getByRole('button', { name: 'Add an analyzer' }).click();
      const settings = admin.getByRole('form', { name: 'Add an analyzer' });
      await settings.getByRole('textbox', { name: 'Name at the lab' }).fill(analyzerName);
      await settings.getByRole('textbox', { name: 'Make' }).fill('Synthetic');
      await settings.getByRole('textbox', { name: 'Model' }).fill('H-100');
      await settings
        .getByRole('combobox', { name: 'Lab Connect PC' })
        .selectOption({ label: `${pc}, Demo Diagnostics, Sector 14` });
      await settings.getByRole('textbox', { name: "The analyzer's address" }).fill('127.0.0.1');
      await settings.getByRole('textbox', { name: 'Port' }).fill(String(analyzer.port));
      await settings.getByRole('button', { name: 'Add the analyzer' }).click();
      await expect(admin.getByRole('heading', { level: 1, name: analyzerName })).toBeVisible();
      const codes = admin.getByRole('region', { name: 'Test codes' });
      await codes.getByRole('button', { name: 'Add a test code' }).click();
      const mapping = codes.getByRole('form', { name: `Add a test code to ${analyzerName}` });
      await mapping.getByRole('textbox', { name: "Analyzer's code" }).fill('HGB');
      await mapping.getByRole('combobox', { name: 'Test' }).selectOption({ label: `Blood count ${code} (${code})` });
      await mapping.getByRole('combobox', { name: 'Parameter' }).selectOption({ label: 'Haemoglobin (HB)' });
      await mapping.getByRole('button', { name: 'Draft the code' }).click();
      await expect(codes.getByText('Code HGB drafted. A signatory approves it.')).toBeVisible();
      await expectAccessible(admin);
      const analyzerPage = admin.url();

      // The signatory approves the code and the interface validation: the analyzer goes live.
      const signatoryBrowser = await browser.newContext();
      const signatory = await signatoryBrowser.newPage();
      await signIn(signatory, 'signatory', new URL(analyzerPage).pathname);
      await signatory.getByRole('button', { name: 'Approve code HGB' }).click();
      await expect(signatory.getByText('Code HGB approved.')).toBeVisible();
      const approval = signatory.getByRole('form', { name: 'Approve the interface validation' });
      await approval
        .getByRole('textbox', { name: 'Evidence' })
        .fill('Synthetic run for an end-to-end test: no patient samples.');
      await approval.getByRole('button', { name: 'Approve and go live' }).click();
      await expect(signatory.getByText(`${analyzerName} is live. Its results now reach patients.`)).toBeVisible();
      await expectAccessible(signatory);
      await signatoryBrowser.close();

      // The desk labels and collects a walk-in's tube, and the bench accepts it.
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
      await samples.getByRole('button', { name: `Record that sample ${sampleId} is collected` }).click();
      await expect(samples.getByText(`Sample ${sampleId} collected.`)).toBeVisible();
      await deskBrowser.close();

      const benchBrowser = await browser.newContext();
      const bench = await benchBrowser.newPage();
      await signIn(bench, 'technologist', '/samples');
      const field = bench.getByRole('textbox', { name: 'Sample ID' });
      await field.fill(sampleId);
      await field.press('Enter');
      await bench.getByRole('button', { name: `Accept sample ${sampleId}` }).click();
      await expect(bench.getByText(`Sample ${sampleId} accepted.`)).toBeVisible();

      // The analyzer reports a low haemoglobin under a mistyped sample ID: nothing matches it.
      await expect.poll(() => analyzer.connected, { timeout: 30_000 }).toBe(true);
      const typo = `X${sampleId}`;
      await analyzer.send([{ sampleId: typo, code: 'HGB', value: '9.8', units: 'g/dL', flags: 'L' }], completedNow());

      // The bench finds it in the unmatched queue and assigns it to the sample it is from.
      await bench.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Analyzers' }).click();
      await bench.getByRole('link', { name: 'Unmatched results' }).click();
      const unmatched = bench.getByRole('region', { name: `HGB for sample ID ${typo}` });
      await expect(async () => {
        await bench.reload();
        await expect(unmatched).toBeVisible({ timeout: 1_000 });
      }).toPass({ timeout: 30_000 });
      await unmatched.getByRole('button', { name: `Assign HGB for ${typo} to a sample` }).click();
      await unmatched.getByRole('textbox', { name: "The sample's ID" }).fill(sampleId);
      await unmatched.getByRole('button', { name: 'Assign', exact: true }).click();
      await expect(bench.getByText(`HGB assigned to sample ${sampleId}.`)).toBeVisible();
      await expectAccessible(bench);

      // On the worklist its value is low against the range, so the test is validated on its own.
      await bench.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Results' }).click();
      const row = bench.getByRole('row', { name: new RegExp(`^${sampleId} `) });
      await expect(async () => {
        await bench.reload();
        await expect(row).toContainText('1 of 1', { timeout: 1_000 });
      }).toPass({ timeout: 30_000 });
      await expect(row).toContainText('1 flagged');
      await expect(row).toContainText('To validate');
      await expect(row.getByRole('checkbox')).toHaveCount(0);
      await expectAccessible(bench);
      await row.getByRole('link', { name: `Blood count ${code}` }).click();
      const test = bench.getByRole('region', { name: `Blood count ${code} ${code}` });
      await expect(
        test.getByRole('row', { name: /^Haemoglobin HB 9\.8 g\/dL 12\.0–15\.5 Low Analyzer: L Analyzer/ }),
      ).toBeVisible();
      await expect(test.getByText('Some values are flagged. Look at each before validating this test.')).toBeVisible();
      await expectAccessible(bench);
      await test.getByRole('button', { name: 'Validate', exact: true }).click();
      await expect(test.getByText('Test validated.')).toBeVisible();
      await expect(test.getByRole('button', { name: /^(Change|Validate)/ })).toHaveCount(0);
      await benchBrowser.close();

      await retire(admin, analyzerPage, analyzerName);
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

/** The lab admin retires the analyzer, so earlier runs' analyzers don't fill the plan's limit. */
async function retire(admin: Page, analyzerPage: string, name: string): Promise<void> {
  await admin.goto(analyzerPage);
  await admin.getByRole('button', { name: 'Retire', exact: true }).click();
  await admin.getByRole('button', { name: 'Retire the analyzer' }).click();
  await expect(admin.getByText(`${name} is retired.`)).toBeVisible();
}

/** Now, as an analyzer writes the time a result was completed: yyyyMMddHHmmss on its own clock, in IST. */
function completedNow(): string {
  const parts = new Intl.DateTimeFormat('en-GB', {
    timeZone: 'Asia/Kolkata',
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
    hourCycle: 'h23',
  }).formatToParts(new Date());
  const part = (type: Intl.DateTimeFormatPartTypes) => parts.find((each) => each.type === type)?.value ?? '';
  return `${part('year')}${part('month')}${part('day')}${part('hour')}${part('minute')}${part('second')}`;
}
