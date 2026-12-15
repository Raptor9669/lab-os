import { expect, test } from '@playwright/test';

import { expectAccessible } from './support/accessibility';
import { inventedLabCode } from './support/demo-tenant';
import { signIn } from './support/staff';
import { addOrderableTest, priceWalkIn } from './support/tests';
import { makeWalkInVisit } from './support/visits';

/* Each run labels a visit of its own invented patient, for a test with a code of its own. */
test.describe('Samples', () => {
  test("[REQ-SPEC-002] [REQ-SPEC-003] [REQ-SPEC-004] the desk labels a visit's tube and records its collection, and the bench receives and accepts it", async ({
    browser,
  }) => {
    const code = inventedLabCode();
    await addOrderableTest(browser, code, `Blood count ${code}`);
    await priceWalkIn(browser, code, '450');

    const deskBrowser = await browser.newContext();
    const desk = await deskBrowser.newPage();
    await signIn(desk, 'desk', '/');
    await makeWalkInVisit(desk, code);
    const visit = desk.url();
    const samples = desk.getByRole('region', { name: 'Samples' });
    await samples.getByRole('button', { name: 'Make labels' }).click();

    await expect(samples.getByText('Labels made: 1 tube.')).toBeVisible();
    const sampleCell = samples.getByRole('cell').filter({ hasText: /^\d{10}$/ });
    const sampleId = (await sampleCell.textContent())?.trim() ?? '';
    await expect(samples.getByRole('row', { name: `EDTA (lavender top) ${sampleId} ${code} Labelled` })).toBeVisible();
    await samples.getByRole('button', { name: `Record that sample ${sampleId} is collected` }).click();
    await expect(samples.getByText(`Sample ${sampleId} collected.`)).toBeVisible();
    await expectAccessible(desk);

    const benchBrowser = await browser.newContext();
    const bench = await benchBrowser.newPage();
    await signIn(bench, 'technologist', '/');
    await bench.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Sample receipt' }).click();
    const field = bench.getByRole('textbox', { name: 'Sample ID' });
    await expect(field).toBeFocused();
    await field.fill(sampleId);
    await field.press('Enter');
    await expect(bench.getByText(`Sample ${sampleId} received.`)).toBeVisible();
    await bench.getByRole('button', { name: `Accept sample ${sampleId}` }).click();
    await expect(bench.getByText(`Sample ${sampleId} accepted.`)).toBeVisible();
    await expectAccessible(bench);
    await benchBrowser.close();

    await desk.goto(visit);
    await expect(desk.getByRole('row', { name: new RegExp(`^${code} Blood count ${code} In process`) })).toBeVisible();
    await deskBrowser.close();
  });
});
