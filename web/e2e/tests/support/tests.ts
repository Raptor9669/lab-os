import { expect, type Browser, type Page } from '@playwright/test';

import { signIn } from './staff';

/*
 * The lab's tests, as the admin and the pathologist make them. The demo tenant's base catalogue is
 * tools/dev/demo-base-catalogue.csv: demo data, not reviewed. The range is a placeholder, not
 * clinical content.
 */

/**
 * Fills in the new-test form: a haematology test with one parameter, haemoglobin from the base
 * catalogue, with a range for women.
 */
export async function fillNewTest(page: Page, code: string, name: string): Promise<void> {
  await page.getByRole('textbox', { name: 'Test code' }).fill(code);
  await page.locator('input[name="name"]').fill(name);
  await page.getByRole('combobox', { name: 'Department' }).selectOption({ label: 'Haematology' });
  await page.getByRole('combobox', { name: 'Tube' }).selectOption({ label: 'EDTA (lavender top)' });
  await page.getByRole('textbox', { name: 'Routine turnaround, in hours' }).fill('6');

  const parameter = page.getByRole('group', { name: 'Parameter 1' });
  await parameter.getByRole('button', { name: 'Choose base test: Parameter 1' }).click();
  await page.getByRole('searchbox', { name: 'Search the base catalogue for Parameter 1' }).fill('haemo');
  await page.getByRole('button', { name: 'Use Haemoglobin for Parameter 1' }).click();
  await expect(parameter.getByRole('textbox', { name: 'Code' })).toHaveValue('HB');
  await parameter.getByRole('textbox', { name: 'Decimals' }).fill('1');
  await parameter.getByRole('button', { name: 'Add range' }).click();
  const range = page.getByRole('group', { name: 'Range 1' });
  await range.getByRole('combobox', { name: 'Sex' }).selectOption({ label: 'Female' });
  await range.getByRole('textbox', { name: 'Age from' }).fill('18');
  await range.getByRole('textbox', { name: 'Low', exact: true }).fill('12');
  await range.getByRole('textbox', { name: 'High', exact: true }).fill('15.5');
  await range.getByRole('textbox', { name: 'Source' }).fill('Placeholder source, not reviewed');
}

/** What the pathologist is asked when a version's ranges leave somebody out (ADR-129). */
export const WHY_RANGE_GAPS = 'Why is it right that some patients have no range?';

/**
 * A test the lab can order: the admin adds it, filling in what [more] does besides, and the
 * pathologist approves its first version.
 */
export async function addOrderableTest(
  browser: Browser,
  code: string,
  name: string,
  more?: (admin: Page) => Promise<void>,
): Promise<void> {
  const adminBrowser = await browser.newContext();
  const admin = await adminBrowser.newPage();
  await signIn(admin, 'admin', '/tests/new');
  await fillNewTest(admin, code, name);
  await more?.(admin);
  await admin.getByRole('button', { name: 'Save draft' }).click();
  await expect(admin.getByRole('heading', { name: 'Draft: version 1' })).toBeVisible();
  await adminBrowser.close();
  await approveFirstVersion(browser, code);
}

/**
 * The pathologist approves the first version of test [code], which the admin drafted. The range that
 * [fillNewTest] gives is for women only, so approving it asks why nobody else has one; a test with no
 * [rangeGaps] doesn't ask.
 */
export async function approveFirstVersion(
  browser: Browser,
  code: string,
  { rangeGaps = true }: { rangeGaps?: boolean } = {},
): Promise<void> {
  const pathologistBrowser = await browser.newContext();
  const pathologist = await pathologistBrowser.newPage();
  await signIn(pathologist, 'signatory', '/tests');
  await pathologist.getByRole('row', { name: code }).getByRole('link', { name: code }).click();
  const draft = pathologist.getByRole('region', { name: 'Draft: version 1' });
  await draft.getByRole('button', { name: 'Approve' }).click();
  if (rangeGaps) await draft.getByRole('textbox', { name: WHY_RANGE_GAPS }).fill('Placeholder range, not reviewed');
  await draft.getByRole('button', { name: 'Approve version 1' }).click();
  await expect(pathologist.getByText('Version 1 approved. It is active from now.')).toBeVisible();
  await pathologistBrowser.close();
}

/**
 * Finds [code] on a rate card's screen. A card lists a page of tests at a time, and the demo
 * tenant's list grows with every run, so a test is found by searching for it.
 */
export async function findRate(page: Page, code: string): Promise<void> {
  await page.getByRole('searchbox', { name: 'Find a test or package' }).fill(code);
}

/** The admin sets [code]'s walk-in price to [rupees], from now. */
export async function priceWalkIn(browser: Browser, code: string, rupees: string): Promise<void> {
  const adminBrowser = await browser.newContext();
  const admin = await adminBrowser.newPage();
  await signIn(admin, 'admin', '/rates');
  await findRate(admin, code);
  await admin
    .getByRole('row', { name: code })
    .getByRole('button', { name: `Change price of ${code}` })
    .click();
  const form = admin.getByRole('form', { name: `New price of ${code}` });
  await form.getByRole('textbox', { name: 'Price (₹)' }).fill(rupees);
  await form.getByRole('button', { name: 'Set price' }).click();
  await expect(admin.getByText(`${code} now costs ₹${rupees}.`)).toBeVisible();
  await adminBrowser.close();
}
