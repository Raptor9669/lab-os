import { expect, type Locator, type Page } from '@playwright/test';

import { inventedFamilyName } from './demo-tenant';
import { choose } from './forms';

/**
 * The desk, signed in on [desk], registers an invented patient and makes their walk-in visit for
 * [code] at the demo lab's main site, ending on the visit's screen.
 */
export async function makeWalkInVisit(desk: Page, code: string): Promise<void> {
  await registerWalkIn(desk);
  await makeVisit(desk, code);
}

/**
 * The desk, signed in on [desk], registers an invented woman of 41, by age alone, with the [mobile]
 * if given, ending on her record. Returns her name.
 */
export async function registerWalkIn(desk: Page, mobile?: string): Promise<string> {
  await desk.goto('/patients/new');
  const fullName = `Meena ${inventedFamilyName()}`;
  await desk.getByLabel('Full name').fill(fullName);
  await choose(desk, 'Sex', 'Female');
  await choose(desk, 'Date of birth or age', 'Age');
  await desk.getByRole('textbox', { name: 'Age' }).fill('41');
  if (mobile !== undefined) await desk.getByLabel('Mobile number 1').fill(mobile);
  await desk.getByRole('button', { name: 'Register patient' }).click();
  await expect(desk.getByRole('heading', { level: 1, name: fullName })).toBeVisible();
  return fullName;
}

/**
 * The desk, on the record of a patient, makes their walk-in visit for [code] at the main site,
 * answering what [more] does besides.
 */
export async function makeVisit(desk: Page, code: string, more?: () => Promise<void>): Promise<void> {
  await desk.getByRole('region', { name: 'Visits' }).getByRole('link', { name: 'New visit' }).click();
  const finder = desk.getByRole('searchbox', { name: 'Find a test, panel or package' });
  await finder.fill(code);
  await finder.press('Enter');
  await desk.getByRole('combobox', { name: 'Site' }).selectOption({ label: 'Demo Diagnostics, Sector 14' });
  await more?.();
  await desk.getByRole('button', { name: 'Make visit' }).click();
  await expect(desk.getByText(/^Visit MAIN-\d{6}-\d{4,} made\. Call it out to the patient\.$/)).toBeVisible();
}

/** The desk, on a visit's screen, makes its one tube's label and records it collected. Returns its sample ID. */
export async function labelAndCollect(desk: Page): Promise<string> {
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
  return sampleId;
}

/**
 * The bench, signed in on [bench], accepts sample [sampleId] and opens its test [name] from the
 * results worklist, once results has made it.
 */
export async function acceptAndOpenResult(bench: Page, sampleId: string, name: string): Promise<void> {
  await bench.goto('/samples');
  const field = bench.getByRole('textbox', { name: 'Sample ID' });
  await field.fill(sampleId);
  await field.press('Enter');
  await bench.getByRole('button', { name: `Accept sample ${sampleId}` }).click();
  await expect(bench.getByText(`Sample ${sampleId} accepted.`)).toBeVisible();
  const row = await findOnWorklist(bench, sampleId);
  await row.getByRole('link', { name }).click();
}

/**
 * Opens the results worklist on [bench] and finds sample [sampleId]'s tests with its search, so
 * earlier runs' tests on a long worklist never hide them (REQ-RSLT-014); waits, until [ready]
 * passes, for results to make them. Returns the sample's first row.
 */
export async function findOnWorklist(
  bench: Page,
  sampleId: string,
  ready: (row: Locator) => Promise<void> = (row) => expect(row).toBeVisible({ timeout: 1_000 }),
): Promise<Locator> {
  await bench.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Results' }).click();
  const search = bench.getByRole('search', { name: 'Find a sample' });
  const row = bench.getByRole('row', { name: new RegExp(`^${sampleId} `) }).first();
  await expect(async () => {
    await bench.reload();
    await search.getByLabel('Sample ID').fill(sampleId);
    await search.getByLabel('Sample ID').press('Enter');
    await ready(row);
  }).toPass({ timeout: 30_000 });
  return row;
}
