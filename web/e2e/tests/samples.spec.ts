import { expect, type Locator, type Page, test } from '@playwright/test';

import { expectAccessible } from './support/accessibility';
import { inventedLabCode } from './support/demo-tenant';
import { choose } from './support/forms';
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

  test('[REQ-SPEC-006] [REQ-SPEC-007] [REQ-SPEC-008] the bench rejects a clotted sample, and the desk recollects it under a new sample ID, which the bench accepts', async ({
    browser,
  }) => {
    const code = inventedLabCode();
    await addOrderableTest(browser, code, `Blood count ${code}`);
    await priceWalkIn(browser, code, '450');

    const deskBrowser = await browser.newContext();
    const desk = await deskBrowser.newPage();
    const benchBrowser = await browser.newContext();
    const bench = await benchBrowser.newPage();
    await signIn(desk, 'desk', '/');
    await signIn(bench, 'technologist', '/samples');
    await makeWalkInVisit(desk, code);
    const visit = desk.url();
    const samples = desk.getByRole('region', { name: 'Samples' });
    await samples.getByRole('button', { name: 'Make labels' }).click();
    const rejected = await labelledSampleId(samples);
    await samples.getByRole('button', { name: `Record that sample ${rejected} is collected` }).click();
    await expect(samples.getByText(`Sample ${rejected} collected.`)).toBeVisible();

    await receive(bench, rejected);
    await bench.getByRole('button', { name: `Reject sample ${rejected}` }).click();
    await choose(bench, 'Why is it rejected?', 'Clotted');
    await bench.getByRole('textbox', { name: /Note/ }).fill('Clot seen on inversion');
    await bench.getByRole('button', { name: 'Reject sample', exact: true }).click();
    await expect(bench.getByText(`Sample ${rejected} rejected. The desk will recollect it.`)).toBeVisible();
    await expect(bench.getByRole('button', { name: `Accept sample ${rejected}` })).toBeHidden();
    await expectAccessible(bench);

    await desk.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Recollections' }).click();
    await expect(
      desk.getByRole('row', { name: new RegExp(`${rejected} .* ${code} Clotted Clot seen on inversion`) }),
    ).toBeVisible();
    await expect(
      desk.getByRole('region', { name: 'Rejection rate' }).getByText(/of \d+ samples received were rejected/),
    ).toBeVisible();
    await expectAccessible(desk);
    await desk.getByRole('button', { name: `Recollect sample ${rejected}` }).click();
    await expect(
      desk.getByText(/^Sample \d{10} labelled for visit MAIN-\d{6}-\d{4,}\. Print its label from the visit\./),
    ).toBeVisible();
    await expect(desk.getByRole('row', { name: new RegExp(rejected) })).toBeHidden();

    await desk.goto(visit);
    const recollected =
      (
        await samples
          .getByRole('row', { name: new RegExp(`Labelled Recollects ${rejected}`) })
          .getByRole('cell')
          .nth(1)
          .textContent()
      )?.trim() ?? '';
    expect(recollected).toMatch(/^\d{10}$/);
    await expect(
      samples.getByRole('row', {
        name: new RegExp(`${rejected} ${code} Rejected Clotted: Clot seen on inversion Recollected as ${recollected}`),
      }),
    ).toBeVisible();
    await samples.getByRole('button', { name: `Record that sample ${recollected} is collected` }).click();
    await expect(samples.getByText(`Sample ${recollected} collected.`)).toBeVisible();

    await receive(bench, recollected);
    await bench.getByRole('button', { name: `Accept sample ${recollected}` }).click();
    await expect(bench.getByText(`Sample ${recollected} accepted.`)).toBeVisible();
    await benchBrowser.close();

    await desk.goto(visit);
    await expect(desk.getByRole('row', { name: new RegExp(`^${code} Blood count ${code} In process`) })).toBeVisible();
    await deskBrowser.close();
  });
});

/** The ID of the one sample the [samples] region lists. */
async function labelledSampleId(samples: Locator): Promise<string> {
  await expect(samples.getByText('Labels made: 1 tube.')).toBeVisible();
  return (
    (
      await samples
        .getByRole('cell')
        .filter({ hasText: /^\d{10}$/ })
        .textContent()
    )?.trim() ?? ''
  );
}

/** The bench, on the sample receipt screen, scans [sampleId] and so receives it. */
async function receive(bench: Page, sampleId: string): Promise<void> {
  await bench.goto('/samples');
  const field = bench.getByRole('textbox', { name: 'Sample ID' });
  await field.fill(sampleId);
  await field.press('Enter');
  await expect(bench.getByText(`Sample ${sampleId} received.`)).toBeVisible();
}
