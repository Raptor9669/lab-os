import { expect, type Page, test } from '@playwright/test';

import { expectAccessible } from './support/accessibility';
import { inventedLabCode } from './support/demo-tenant';
import { signIn } from './support/staff';
import { addOrderableTest, priceWalkIn } from './support/tests';
import { makeWalkInVisit } from './support/visits';

/** The first bytes of a PDF, then invented ones: no one's report. */
const REPORT = Buffer.from('%PDF-1.7\n% invented reference report\n');

/*
 * Each run adds a reference lab of its own and retires it at the end, and sends out a test with a
 * code of its own, for a visit of its own invented patient.
 */
test.describe('Send-outs', () => {
  test("[REQ-ORDR-008] [REQ-ORDR-009] [REQ-ORDR-010] [REQ-ORDR-024] the bench sends a test to a reference lab, takes it back undone, sends it again and records the lab's report, and the visit names the lab", async ({
    browser,
  }) => {
    const code = inventedLabCode();
    const labName = `E2E reference ${code}`;
    await addOrderableTest(browser, code, `Special assay ${code}`);
    await priceWalkIn(browser, code, '900');

    const adminBrowser = await browser.newContext();
    const admin = await adminBrowser.newPage();
    const deskBrowser = await browser.newContext();
    const desk = await deskBrowser.newPage();
    const benchBrowser = await browser.newContext();
    const bench = await benchBrowser.newPage();
    try {
      await signIn(admin, 'admin', '/reference-labs');
      const add = admin.getByRole('region', { name: 'Add a reference lab' });
      await add.getByRole('textbox', { name: /^Name/ }).fill(labName);
      await add.getByRole('textbox', { name: /City/ }).fill('Pune');
      await add.getByRole('button', { name: 'Add reference lab' }).click();
      await expect(add.getByText(`${labName} added.`)).toBeVisible();
      await expect(admin.getByRole('row', { name: new RegExp(`^${labName} Pune`) })).toBeVisible();
      await expectAccessible(admin);

      await signIn(desk, 'desk', '/');
      await makeWalkInVisit(desk, code);
      const visit = desk.url();
      const samples = desk.getByRole('region', { name: 'Samples' });
      await samples.getByRole('button', { name: 'Make labels' }).click();
      await expect(samples.getByText('Labels made: 1 tube.')).toBeVisible();
      const sampleId =
        (
          await samples
            .getByRole('cell')
            .filter({ hasText: /^\d{10}$/ })
            .textContent()
        )?.trim() ?? '';
      await samples.getByRole('button', { name: `Record that sample ${sampleId} is collected` }).click();
      await expect(samples.getByText(`Sample ${sampleId} collected.`)).toBeVisible();

      await signIn(bench, 'technologist', '/samples');
      await scan(bench, sampleId);
      await expect(bench.getByText(`Sample ${sampleId} received.`)).toBeVisible();
      await bench.getByRole('button', { name: `Accept sample ${sampleId}` }).click();
      await expect(bench.getByText(`Sample ${sampleId} accepted.`)).toBeVisible();

      // The test moves to In process once orders hears of the acceptance, a moment later.
      await bench.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Send-outs' }).click();
      const test = bench.getByRole('checkbox', { name: `Special assay ${code}` });
      await expect(async () => {
        await bench.reload();
        await scan(bench, sampleId);
        await expect(test).toBeEnabled({ timeout: 1_000 });
      }).toPass({ timeout: 30_000 });
      await sendOut(bench, code, labName);
      const outstanding = bench.getByRole('region', { name: 'Out at reference labs' });
      await outstanding
        .getByRole('button', { name: new RegExp(`^Not done there: Special assay ${code}, visit `) })
        .click();
      await outstanding.getByRole('textbox', { name: /Why it wasn't done/ }).fill('Sample lost by the courier');
      await expectAccessible(bench);
      await outstanding.getByRole('button', { name: 'Take it back' }).click();
      await expect(
        outstanding.getByText(new RegExp(`^Special assay ${code}, .* is back at your bench\\.$`)),
      ).toBeVisible();

      await scan(bench, sampleId);
      await sendOut(bench, code, labName);
      const record = outstanding.getByRole('button', {
        name: new RegExp(`^Record the report for Special assay ${code},`),
      });
      await expect(record).toBeVisible();
      await desk.goto(visit);
      await expect(desk.getByText(`Sent to ${labName}, Pune`)).toBeVisible();

      await record.click();
      const file = outstanding.getByLabel(/The reference lab's report/);
      await file.setInputFiles({ name: 'report.pdf', mimeType: 'application/pdf', buffer: REPORT });
      await outstanding.getByRole('textbox', { name: /Their report number/ }).fill('RL-0001');
      await outstanding.getByRole('button', { name: 'Record report' }).click();
      await expect(outstanding.getByText(new RegExp(`^Report recorded for Special assay ${code},`))).toBeVisible();
      const open = bench
        .getByRole('region', { name: 'Reports received' })
        .getByRole('link', { name: new RegExp(`^Open the report for Special assay ${code},`) });
      await expect(open).toBeVisible();
      const report = await bench.request.get((await open.getAttribute('href')) ?? '');
      expect(report.status()).toBe(200);
      expect(report.headers()['content-type']).toBe('application/pdf');
      expect(Buffer.from(await report.body()).equals(REPORT)).toBe(true);

      await desk.reload();
      await expect(
        desk.getByRole('row', { name: new RegExp(`${code} Special assay ${code} Result received`) }),
      ).toBeVisible();
    } finally {
      await retire(admin, labName);
      await adminBrowser.close();
      await deskBrowser.close();
      await benchBrowser.close();
    }
  });
});

/** Sends the scanned tube's test [code] to the reference lab [labName]. */
async function sendOut(page: Page, code: string, labName: string): Promise<void> {
  await page.getByRole('checkbox', { name: `Special assay ${code}` }).check();
  await page.getByRole('combobox', { name: 'Reference lab' }).selectOption({ label: `${labName}, Pune` });
  await page.getByRole('textbox', { name: /Note/ }).fill('Courier docket 0000');
  await expectAccessible(page);
  await page.getByRole('button', { name: 'Send out', exact: true }).click();
  await expect(page.getByText(`1 test sent to ${labName}.`)).toBeVisible();
}

/** Scans [sampleId] into the screen's sample ID field. */
async function scan(page: Page, sampleId: string): Promise<void> {
  const field = page.getByRole('textbox', { name: /Sample ID/ });
  await field.fill(sampleId);
  await field.press('Enter');
}

/** Retires the run's reference lab, if it was added. */
async function retire(admin: Page, labName: string): Promise<void> {
  await admin.goto('/reference-labs');
  const retireButton = admin.getByRole('button', { name: `Retire ${labName}` });
  await expect(admin.getByRole('heading', { name: 'Reference labs' })).toBeVisible();
  if ((await retireButton.count()) === 0) return;
  await retireButton.click();
  await expect(admin.getByText(`${labName} retired.`)).toBeVisible();
}
