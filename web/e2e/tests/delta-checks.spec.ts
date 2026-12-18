import { expect, test, type Browser } from '@playwright/test';

import { expectAccessible } from './support/accessibility';
import { inventedLabCode } from './support/demo-tenant';
import { signIn } from './support/staff';
import { approveFirstVersion, fillNewTest, priceWalkIn } from './support/tests';
import { acceptAndOpenResult, labelAndCollect, makeVisit, registerWalkIn } from './support/visits';

/*
 * Each run adds a test with a code of its own: haemoglobin with the placeholder range support/tests.ts
 * gives, and a placeholder delta rule of 2.0 g/dL within 30 days (not clinical content). The patient
 * and the values are invented.
 */
test.describe('Delta checks', () => {
  test("[REQ-CATL-010] [REQ-RSLT-012] a value far from the patient's last validated value of the test fails its delta check, and the bench sees the last value", async ({
    browser,
  }) => {
    // Four people, two visits and a test made for the run: three times a journey's usual time.
    test.slow();
    const code = inventedLabCode();
    const name = `Blood count ${code}`;

    // The admin drafts the test with a delta rule, and the pathologist approves it.
    const adminBrowser = await browser.newContext();
    const admin = await adminBrowser.newPage();
    await signIn(admin, 'admin', '/tests/new');
    await fillNewTest(admin, code, name);
    const parameter = admin.getByRole('group', { name: 'Parameter 1' });
    await parameter.getByRole('checkbox', { name: "Check each value against the patient's last" }).check();
    const rule = parameter.getByRole('group', { name: 'Delta check' });
    await rule.getByRole('textbox', { name: 'Largest change in g/dL' }).fill('2');
    await rule.getByRole('textbox', { name: 'Within days' }).fill('30');
    await rule.getByRole('textbox', { name: /^Source/ }).fill('Placeholder rule, not reviewed');
    await expectAccessible(admin);
    await admin.getByRole('button', { name: 'Save draft' }).click();
    const draft = admin.getByRole('region', { name: 'Draft: version 1' });
    await expect(
      draft.getByText('Delta check: a change above 2.0 g/dL from the last value within 30 days'),
    ).toBeVisible();
    await adminBrowser.close();
    await approveFirstVersion(browser, code);
    await priceWalkIn(browser, code, '450');

    // One patient, two visits for the test.
    const deskBrowser = await browser.newContext();
    const desk = await deskBrowser.newPage();
    await signIn(desk, 'desk', '/');
    await registerWalkIn(desk);
    const record = desk.url();
    await makeVisit(desk, code);
    const first = await labelAndCollect(desk);
    await desk.goto(record);
    await makeVisit(desk, code);
    const second = await labelAndCollect(desk);
    await deskBrowser.close();

    // The first value is validated; the second, 4.0 g/dL lower, fails its check.
    await enterValue(browser, first, name, code, '13.0', true);
    const bench = await enterValue(browser, second, name, code, '9.0', false);
    const result = bench.getByRole('region', { name: `${name} ${code}` });
    const row = result.getByRole('row', { name: /^Haemoglobin HB 9\.0 g\/dL 12\.0–15\.5 Low Delta check/ });
    await expect(row).toBeVisible();
    await expect(row.getByText(/^Last 13\.0 g\/dL, collected .+\. Look at it before validating\.$/)).toBeVisible();
    await expect(result.getByText('Some values are flagged. Look at each before validating this test.')).toBeVisible();
    await expectAccessible(bench);
    await bench.context().close();
  });
});

/** The bench accepts [sampleId] and enters [value] for its haemoglobin, then validates the test if [validate]; it stays open. */
async function enterValue(
  browser: Browser,
  sampleId: string,
  name: string,
  code: string,
  value: string,
  validate: boolean,
) {
  const context = await browser.newContext();
  const bench = await context.newPage();
  await signIn(bench, 'technologist', '/');
  await acceptAndOpenResult(bench, sampleId, name);
  const result = bench.getByRole('region', { name: `${name} ${code}` });
  await result.getByRole('button', { name: 'Enter Haemoglobin' }).click();
  await result.getByRole('textbox', { name: 'Value in g/dL' }).fill(value);
  await result.getByRole('button', { name: 'Save the value' }).click();
  await expect(result.getByText('Haemoglobin recorded.')).toBeVisible();
  if (validate) {
    await result.getByRole('button', { name: 'Validate', exact: true }).click();
    await expect(result.getByText('Test validated.')).toBeVisible();
    await context.close();
  }
  return bench;
}
