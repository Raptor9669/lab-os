import { expect, test, type Page } from '@playwright/test';

import { expectAccessible } from './support/accessibility';
import { inventedLabCode } from './support/demo-tenant';
import { signIn } from './support/staff';
import { approveFirstVersion, fillNewTest, priceWalkIn } from './support/tests';
import { acceptAndOpenResult, labelAndCollect, makeWalkInVisit } from './support/visits';

/*
 * Each run adds a test with a code of its own: haemoglobin with the placeholder range support/tests.ts
 * gives, a leucocyte count, and an invented ratio of the two, worked out by an invented formula (not
 * clinical content). The patient and the values are invented.
 */
test.describe('Calculated parameters', () => {
  test('[REQ-CATL-011] [REQ-RSLT-013] a parameter calculated by the formula approved with its version is worked out once the values it uses are in, and shows its formula', async ({
    browser,
  }) => {
    // Three people and a test made for the run: three times a journey's usual time.
    test.slow();
    const code = inventedLabCode();
    const name = `Blood ratio ${code}`;

    // The admin drafts the test with a calculated third parameter, and the pathologist approves it.
    const adminBrowser = await browser.newContext();
    const admin = await adminBrowser.newPage();
    await signIn(admin, 'admin', '/tests/new');
    await fillNewTest(admin, code, name);
    await addParameter(admin, 2, 'leucocyte', 'Total leucocyte count');
    const leucocytes = admin.getByRole('group', { name: 'Parameter 2' });
    await leucocytes.getByRole('textbox', { name: 'Decimals' }).fill('2');
    await addParameter(admin, 3, 'haemo', 'Haemoglobin');
    const ratio = admin.getByRole('group', { name: 'Parameter 3' });
    await ratio.getByRole('textbox', { name: 'Code' }).fill('RATIO');
    await ratio.getByRole('textbox', { name: 'Name' }).fill('Invented ratio');
    await ratio.getByRole('textbox', { name: 'Decimals' }).fill('1');
    await ratio.getByRole('checkbox', { name: 'Calculated from other parameters' }).check();
    const calculation = ratio.getByRole('group', { name: 'Calculation' });
    await calculation.getByRole('textbox', { name: /^Formula/ }).fill('{HB} / {TLC} * 10');
    await calculation.getByRole('textbox', { name: /^Source/ }).fill('Invented formula, not reviewed');
    await expectAccessible(admin);
    await admin.getByRole('button', { name: 'Save draft' }).click();
    const draft = admin.getByRole('region', { name: 'Draft: version 1' });
    await expect(draft.getByText('Calculated: {HB} / {TLC} * 10')).toBeVisible();
    await adminBrowser.close();
    await approveFirstVersion(browser, code);
    await priceWalkIn(browser, code, '500');

    const deskBrowser = await browser.newContext();
    const desk = await deskBrowser.newPage();
    await signIn(desk, 'desk', '/');
    await makeWalkInVisit(desk, code);
    const sampleId = await labelAndCollect(desk);
    await deskBrowser.close();

    // The bench enters the two values; the ratio is worked out and can't be entered by hand.
    const benchBrowser = await browser.newContext();
    const bench = await benchBrowser.newPage();
    await signIn(bench, 'technologist', '/');
    await acceptAndOpenResult(bench, sampleId, name);
    const result = bench.getByRole('region', { name: `${name} ${code}` });
    await expect(result.getByRole('button', { name: 'Enter Invented ratio' })).toHaveCount(0);
    await result.getByRole('button', { name: 'Enter Haemoglobin' }).click();
    await result.getByRole('textbox', { name: 'Value in g/dL' }).fill('12.0');
    await result.getByRole('button', { name: 'Save the value' }).click();
    await expect(result.getByText('Haemoglobin recorded.')).toBeVisible();
    await result.getByRole('button', { name: 'Enter Total leucocyte count' }).click();
    await result.getByRole('textbox', { name: 'Value in 10*3/uL' }).fill('4.00');
    await result.getByRole('button', { name: 'Save the value' }).click();

    const row = result.getByRole('row', {
      name: /^Invented ratio RATIO 30\.0 g\/dL .*Calculated Formula: \{HB\} \/ \{TLC\} \* 10$/,
    });
    await expect(row).toBeVisible();
    await expectAccessible(bench);
    await benchBrowser.close();
  });
});

/** The admin adds parameter [number], the base test found by [search] named [baseTest]. */
async function addParameter(admin: Page, number: number, search: string, baseTest: string): Promise<void> {
  await admin.getByRole('button', { name: 'Add parameter' }).click();
  const parameter = admin.getByRole('group', { name: `Parameter ${String(number)}` });
  await parameter.getByRole('button', { name: `Choose base test: Parameter ${String(number)}` }).click();
  await admin
    .getByRole('searchbox', { name: `Search the base catalogue for Parameter ${String(number)}` })
    .fill(search);
  await admin.getByRole('button', { name: `Use ${baseTest} for Parameter ${String(number)}` }).click();
}
