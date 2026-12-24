import { expect, type Locator, type Page, test } from '@playwright/test';

import { expectAccessible } from './support/accessibility';
import { inventedLabCode } from './support/demo-tenant';
import { choose } from './support/forms';
import { signIn } from './support/staff';
import { addOrderableTest, priceWalkIn } from './support/tests';
import { findOnWorklist, labelAndCollect, makeWalkInVisit } from './support/visits';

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

  test('[REQ-SPEC-017] [REQ-SPEC-018] the desk sends a sample in the fridge, and the bench is warned at receipt that its test keeps only at room temperature', async ({
    browser,
  }) => {
    const code = inventedLabCode();
    await addOrderableTest(browser, code, `Blood count ${code}`, async (admin) => {
      await admin.getByRole('textbox', { name: 'Room temperature (hours)' }).fill('8');
      await admin.getByRole('textbox', { name: 'Source of the limits' }).fill('Placeholder source, not reviewed');
    });
    await priceWalkIn(browser, code, '450');
    const deskBrowser = await browser.newContext();
    const desk = await deskBrowser.newPage();
    await signIn(desk, 'desk', '/');
    await makeWalkInVisit(desk, code);
    const sampleId = await labelAndCollect(desk);
    await desk.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Send samples' }).click();
    await desk.getByRole('combobox', { name: 'Kept at' }).selectOption({ label: 'Fridge (2–8 °C)' });
    const sending = desk.getByRole('textbox', { name: 'Sample ID' });
    await sending.fill(sampleId);
    await sending.press('Enter');
    await expect(desk.getByText(`Sample ${sampleId} sent.`)).toBeVisible();
    await expectAccessible(desk);
    await deskBrowser.close();

    const benchBrowser = await browser.newContext();
    const bench = await benchBrowser.newPage();
    await signIn(bench, 'technologist', '/samples');
    const field = bench.getByRole('textbox', { name: 'Sample ID' });
    await field.fill(sampleId);
    await field.press('Enter');
    await expect(bench.getByRole('status')).toContainText(
      `${code}: sent at Fridge (2–8 °C), which its sample isn't kept at.`,
    );
    await expect(bench.getByRole('button', { name: `Accept sample ${sampleId}` })).toBeVisible();
    await expectAccessible(bench);
    await benchBrowser.close();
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

  test('[REQ-SPEC-009] [REQ-SPEC-010] [REQ-SPEC-011] the bench stores an accepted sample in a rack of its site, then disposes of it, and the empty rack is retired', async ({
    browser,
  }) => {
    const code = inventedLabCode();
    const rack = `E2E rack ${code}`;
    await addOrderableTest(browser, code, `Blood count ${code}`);
    await priceWalkIn(browser, code, '450');

    const adminBrowser = await browser.newContext();
    const admin = await adminBrowser.newPage();
    const deskBrowser = await browser.newContext();
    const desk = await deskBrowser.newPage();
    const benchBrowser = await browser.newContext();
    const bench = await benchBrowser.newPage();
    await signIn(admin, 'admin', '/');
    await admin.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Racks' }).click();
    const add = admin.getByRole('region', { name: 'Add a rack' });
    await add.getByRole('combobox', { name: 'Site' }).selectOption({ label: 'Demo Diagnostics, Sector 14' });
    await add.getByRole('textbox', { name: /Name/ }).fill(rack);
    await add.getByRole('textbox', { name: /Rows/ }).fill('1');
    await add.getByRole('textbox', { name: /Columns/ }).fill('2');
    await add.getByRole('button', { name: 'Add rack' }).click();
    await expect(add.getByText(`Rack ${rack} added.`)).toBeVisible();
    await expectAccessible(admin);

    try {
      await signIn(desk, 'desk', '/');
      await makeWalkInVisit(desk, code);
      const visit = desk.url();
      const samples = desk.getByRole('region', { name: 'Samples' });
      await samples.getByRole('button', { name: 'Make labels' }).click();
      const sampleId = await labelledSampleId(samples);
      await samples.getByRole('button', { name: `Record that sample ${sampleId} is collected` }).click();
      await expect(samples.getByText(`Sample ${sampleId} collected.`)).toBeVisible();

      await signIn(bench, 'technologist', '/samples');
      await receive(bench, sampleId);
      await bench.getByRole('button', { name: `Accept sample ${sampleId}` }).click();
      await expect(bench.getByText(`Sample ${sampleId} accepted.`)).toBeVisible();
      await bench.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Store samples' }).click();
      await bench
        .getByRole('combobox', { name: 'Rack' })
        .selectOption({ label: `${rack}, Demo Diagnostics, Sector 14 (0 of 2 used)` });
      const field = bench.getByRole('textbox', { name: /Sample ID/ });
      await field.fill(sampleId);
      await field.press('Enter');
      await expect(bench.getByText(`Sample ${sampleId} stored in ${rack} at A1.`)).toBeVisible();
      await expect(bench.getByRole('cell', { name: `A1: sample ${sampleId}` })).toBeVisible();
      await expectAccessible(bench);

      await desk.goto(visit);
      await expect(
        samples.getByRole('row', { name: new RegExp(`${sampleId} ${code} Stored In ${rack} at A1`) }),
      ).toBeVisible();

      // A sample is kept while its test is still to validate or its report to sign (REQ-SPEC-011).
      const name = `Blood count ${code}`;
      await (await findOnWorklist(bench, sampleId)).getByRole('link', { name }).click();
      const result = bench.getByRole('region', { name: `${name} ${code}` });
      await result.getByRole('button', { name: 'Enter Haemoglobin' }).click();
      await result.getByRole('textbox', { name: 'Value in g/dL' }).fill('13.0');
      await result.getByRole('button', { name: 'Save the value' }).click();
      await expect(result.getByText('Haemoglobin recorded.')).toBeVisible();
      await result.getByRole('button', { name: 'Validate', exact: true }).click();
      await expect(result.getByText('Test validated.')).toBeVisible();

      await bench.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Disposal' }).click();
      await bench.getByRole('textbox', { name: 'Add a sample' }).fill(sampleId);
      await bench.getByRole('button', { name: 'Add', exact: true }).click();
      await expect(bench.getByRole('checkbox', { name: `Dispose of sample ${sampleId}` })).toBeChecked();
      // Only this run's sample goes: any others due at the demo lab are left as they are.
      for (const other of await bench.getByRole('checkbox', { name: /^Dispose of sample / }).all()) {
        if ((await other.getAttribute('aria-label')) !== `Dispose of sample ${sampleId}`) await other.uncheck();
      }
      await choose(bench, 'Waste category', 'Red');
      await bench.getByRole('button', { name: 'Dispose of 1 sample' }).click();
      await expect(bench.getByText(/^The report of one of these samples isn't signed yet/)).toBeVisible();

      // The lab admin calls the test off, so no report waits for the sample.
      const calledOff = await adminBrowser.newPage();
      await calledOff.goto(visit);
      await calledOff.getByRole('button', { name: 'Cancel tests' }).click();
      await calledOff.getByRole('checkbox', { name: new RegExp(name) }).check();
      await calledOff.getByRole('textbox', { name: 'Why they are cancelled' }).fill('Ordered by mistake');
      await calledOff.getByRole('button', { name: 'Cancel the tests chosen' }).click();
      await expect(calledOff.getByText('Cancelled: Ordered by mistake')).toBeVisible();

      await bench.getByRole('button', { name: 'Dispose of 1 sample' }).click();
      await expect(bench.getByText('1 sample disposed of: Red.')).toBeVisible();
      await expectAccessible(bench);

      // The test called off is no longer among the sample's.
      await desk.goto(visit);
      await expect(
        samples.getByRole('row', { name: new RegExp(`${sampleId} Disposed Disposed of: Red`) }),
      ).toBeVisible();
    } finally {
      await admin.reload();
      await admin.getByRole('button', { name: `Retire rack ${rack}` }).click();
      await expect(admin.getByText(`Rack ${rack} retired.`)).toBeVisible();
      await adminBrowser.close();
      await deskBrowser.close();
      await benchBrowser.close();
    }
  });

  test('[REQ-SPEC-012] the bench pours an aliquot from an accepted sample, and its test follows it to the aliquot’s own sample ID', async ({
    browser,
  }) => {
    const code = inventedLabCode();
    await addOrderableTest(browser, code, `Blood count ${code}`);
    await priceWalkIn(browser, code, '450');

    const deskBrowser = await browser.newContext();
    const desk = await deskBrowser.newPage();
    const benchBrowser = await browser.newContext();
    const bench = await benchBrowser.newPage();
    try {
      await signIn(desk, 'desk', '/');
      await makeWalkInVisit(desk, code);
      const visit = desk.url();
      const samples = desk.getByRole('region', { name: 'Samples' });
      await samples.getByRole('button', { name: 'Make labels' }).click();
      const sampleId = await labelledSampleId(samples);
      await samples.getByRole('button', { name: `Record that sample ${sampleId} is collected` }).click();
      await expect(samples.getByText(`Sample ${sampleId} collected.`)).toBeVisible();

      await signIn(bench, 'technologist', '/samples');
      await receive(bench, sampleId);
      await bench.getByRole('button', { name: `Accept sample ${sampleId}` }).click();
      await expect(bench.getByText(`Sample ${sampleId} accepted.`)).toBeVisible();
      await bench.getByRole('button', { name: `Pour aliquot from sample ${sampleId}` }).click();
      await bench.getByRole('checkbox', { name: `Blood count ${code}` }).check();
      await expectAccessible(bench);
      await bench.getByRole('button', { name: 'Pour', exact: true }).click();
      // Its label prints when the site has a label printer; the aliquot is poured either way.
      const poured = bench.getByText(new RegExp(`^Aliquot \\d{10} poured for ${code}\\.`));
      await expect(poured).toBeVisible();
      const aliquotId = /^Aliquot (\d{10})/.exec((await poured.textContent()) ?? '')?.[1] ?? '';
      expect(aliquotId).not.toBe(sampleId);
      await expect(
        bench.getByRole('row', { name: new RegExp(`^${aliquotId} .* ${code} Accepted Aliquot of ${sampleId}`) }),
      ).toBeVisible();
      await expect(
        bench.getByRole('row', { name: new RegExp(`^${sampleId} .* Accepted Aliquots: ${aliquotId}`) }),
      ).toBeVisible();

      // The test is on the worklist under the aliquot's sample ID, not the first sample's.
      await findOnWorklist(bench, aliquotId);
      const search = bench.getByRole('search', { name: 'Find a sample' });
      await search.getByLabel('Sample ID').fill(sampleId);
      await search.getByLabel('Sample ID').press('Enter');
      await expect(bench.getByText(`No tests of sample ${sampleId} here.`)).toBeVisible();

      await desk.goto(visit);
      await expect(
        samples.getByRole('row', { name: new RegExp(`${aliquotId} ${code} Accepted Aliquot of ${sampleId}`) }),
      ).toBeVisible();
    } finally {
      await deskBrowser.close();
      await benchBrowser.close();
    }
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
