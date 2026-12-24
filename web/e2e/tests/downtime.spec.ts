import { expect, type Page, test } from '@playwright/test';

import { expectAccessible } from './support/accessibility';
import { inventedLabCode } from './support/demo-tenant';
import { signIn } from './support/staff';
import { addOrderableTest, priceWalkIn } from './support/tests';
import { registerWalkIn } from './support/visits';

const MAIN_SITE = 'Demo Diagnostics, Sector 14';

/*
 * The downtime kit and back-entry (ADR-092): the lab admin reserves pre-printed labels, the desk
 * enters a visit done on paper during an outage with its real time and the label on its tube, the
 * bench accepts the sample, and the lab admin reviews the visit. Each run reserves a block of its
 * own and back-enters its own invented patient's visit.
 */
test.describe('Downtime', () => {
  test('[REQ-SPEC-014] [REQ-SPEC-015] [REQ-ORDR-012] [REQ-ORDR-013] work done on paper during an outage is back-entered, accepted and reviewed', async ({
    browser,
  }) => {
    const code = inventedLabCode();
    await addOrderableTest(browser, code, `Blood count ${code}`);
    await priceWalkIn(browser, code, '450');

    const adminBrowser = await browser.newContext();
    const admin = await adminBrowser.newPage();
    await signIn(admin, 'admin', '/');
    const label = await test.step('the lab admin reserves a downtime block for the main site', async () => {
      await admin.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Downtime kit' }).click();
      await expect(admin.getByRole('heading', { level: 1, name: 'Downtime kit' })).toBeVisible();
      await admin.getByRole('combobox', { name: 'Site' }).selectOption({ label: MAIN_SITE });
      await admin.getByRole('textbox', { name: /Number of labels/ }).fill('50');
      await admin.getByRole('button', { name: 'Reserve' }).click();
      const reserved = admin.getByText(/^Reserved sample IDs \d{10} to \d{10}\.$/);
      await expect(reserved).toBeVisible();
      await expectAccessible(admin);
      return /(\d{10})/.exec((await reserved.textContent()) ?? '')?.[1] ?? '';
    });

    const deskBrowser = await browser.newContext();
    const desk = await deskBrowser.newPage();
    await signIn(desk, 'desk', '/');
    const visitNumber = await test.step('the desk back-enters the paper visit, an hour after it happened', async () => {
      await registerWalkIn(desk);
      await desk.getByRole('region', { name: 'Visits' }).getByRole('link', { name: 'New visit' }).click();
      const finder = desk.getByRole('searchbox', { name: 'Find a test, panel or package' });
      await finder.fill(code);
      await finder.press('Enter');
      await desk.getByRole('combobox', { name: 'Site' }).selectOption({ label: MAIN_SITE });
      await desk.getByRole('checkbox', { name: /done on paper/ }).check();
      await desk.getByRole('textbox', { name: /When the visit happened/ }).fill(inIst(new Date(Date.now() - HOUR)));
      await desk.getByRole('textbox', { name: /Paper bill number/ }).fill(`DT-${code}`);
      await expectAccessible(desk);
      await desk.getByRole('button', { name: 'Make visit' }).click();
      const made = desk.getByText(/^Visit MAIN-\d{6}-\d{4,} made\. Call it out to the patient\.$/);
      await expect(made).toBeVisible();
      await expect(desk.getByText('Awaiting review')).toBeVisible();
      return /(MAIN-\d{6}-\d{4,})/.exec((await made.textContent()) ?? '')?.[1] ?? '';
    });

    await test.step("the desk enters the tube's downtime label, with its times from the paper form", async () => {
      const samples = desk.getByRole('region', { name: 'Samples' });
      await expect(samples.getByRole('button', { name: 'Make labels' })).toBeHidden();
      await samples.getByRole('textbox', { name: /Downtime label for the EDTA/ }).fill(label);
      await samples.getByRole('combobox', { name: /Who collected the EDTA/ }).selectOption({ index: 1 });
      await samples.getByRole('button', { name: 'Enter samples' }).click();
      await expect(samples.getByText('Entered 1 sample. The bench accepts it as usual.')).toBeVisible();
      await expect(samples.getByRole('row', { name: new RegExp(`${label} ${code} Received`) })).toBeVisible();
      await expectAccessible(desk);
    });
    await deskBrowser.close();

    await test.step('the bench accepts the back-entered sample as any other', async () => {
      const benchBrowser = await browser.newContext();
      const bench = await benchBrowser.newPage();
      await signIn(bench, 'technologist', '/samples');
      await scan(bench, label);
      await expect(bench.getByText(`Sample ${label} was already received.`)).toBeVisible();
      await bench.getByRole('button', { name: `Accept sample ${label}` }).click();
      await expect(bench.getByText(`Sample ${label} accepted.`)).toBeVisible();
      await benchBrowser.close();
    });

    await test.step('the lab admin reviews the back-entered visit against its paper form', async () => {
      await admin.goto('/downtime');
      await expect(admin.getByRole('row', { name: new RegExp(`${label} to \\d{10} 1 of 50`) })).toBeVisible();
      await admin.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Back-entry review' }).click();
      const row = admin.getByRole('row', { name: new RegExp(visitNumber) });
      await expect(row).toContainText(`DT-${code}`);
      await row.getByRole('textbox', { name: `Review note for ${visitNumber}` }).fill('Matches the paper form');
      await row.getByRole('button', { name: `Mark reviewed: ${visitNumber}` }).click();
      await expect(admin.getByText(`${visitNumber} is marked reviewed.`)).toBeVisible();
      await expect(admin.getByRole('row', { name: new RegExp(visitNumber) })).toBeHidden();
      await expectAccessible(admin);
    });
    await adminBrowser.close();
  });
});

const HOUR = 60 * 60 * 1000;

/** [instant] as the desk types a time in India: DD-MM-YYYY HH:MM. */
function inIst(instant: Date): string {
  const parts = new Intl.DateTimeFormat('en-GB', {
    timeZone: 'Asia/Kolkata',
    day: '2-digit',
    month: '2-digit',
    year: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
    hourCycle: 'h23',
  }).formatToParts(instant);
  const part = (type: Intl.DateTimeFormatPartTypes) => parts.find((each) => each.type === type)?.value ?? '';
  return `${part('day')}-${part('month')}-${part('year')} ${part('hour')}:${part('minute')}`;
}

async function scan(bench: Page, sampleId: string): Promise<void> {
  const field = bench.getByRole('textbox', { name: 'Sample ID' });
  await field.fill(sampleId);
  await field.press('Enter');
}
