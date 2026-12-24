import { expect, test } from '@playwright/test';

import { expectAccessible } from './support/accessibility';
import { inventedLabCode } from './support/demo-tenant';
import { choose } from './support/forms';
import { signIn } from './support/staff';
import { addOrderableTest, priceWalkIn } from './support/tests';
import { acceptAndOpenResult, labelAndCollect, makeVisit, makeWalkInVisit, registerWalkIn } from './support/visits';

/*
 * Each run makes tests with codes of its own and an invented patient. Every range, limit and rule is a
 * placeholder for the journey, not clinical content.
 */
test.describe('Clinical rules', () => {
  test("[REQ-CATL-012] [REQ-ORDR-018] [REQ-RSLT-026] a pregnant patient's value is read against the range for their trimester", async ({
    browser,
  }) => {
    test.slow();
    const code = inventedLabCode();
    const name = `Blood count ${code}`;
    await addOrderableTest(browser, code, name, async (admin) => {
      await admin.getByRole('group', { name: 'Parameter 1' }).getByRole('button', { name: 'Add range' }).click();
      const range = admin.getByRole('group', { name: 'Range 2' });
      await range.getByRole('combobox', { name: 'Sex' }).selectOption({ label: 'Female' });
      await range.getByRole('textbox', { name: 'Age from' }).fill('18');
      await range.getByRole('combobox', { name: 'Pregnancy (optional)' }).selectOption({ label: 'Second trimester' });
      await range.getByRole('textbox', { name: 'Low', exact: true }).fill('10');
      await range.getByRole('textbox', { name: 'High', exact: true }).fill('14');
      await range.getByRole('textbox', { name: 'Source' }).fill('Placeholder source, not reviewed');
    });
    await priceWalkIn(browser, code, '450');

    const deskBrowser = await browser.newContext();
    const desk = await deskBrowser.newPage();
    await signIn(desk, 'desk', '/');
    await registerWalkIn(desk);
    await makeVisit(desk, code, async () => {
      await choose(desk, 'Pregnant?', 'Yes');
      await desk.getByRole('textbox', { name: 'Weeks of pregnancy (optional)' }).fill('20');
      await expectAccessible(desk);
    });
    await expect(desk.getByText('Yes, 20 weeks')).toBeVisible();
    const sampleId = await labelAndCollect(desk);
    await deskBrowser.close();

    const benchBrowser = await browser.newContext();
    const bench = await benchBrowser.newPage();
    await signIn(bench, 'technologist', '/');
    await acceptAndOpenResult(bench, sampleId, name);
    const result = bench.getByRole('region', { name: `${name} ${code}` });
    await expect(result.getByText('Second trimester')).toBeVisible();
    await result.getByRole('button', { name: 'Enter Haemoglobin' }).click();
    await result.getByRole('textbox', { name: 'Value in g/dL' }).fill('11.0');
    await result.getByRole('button', { name: 'Save the value' }).click();
    // Low for a woman who isn't pregnant (12.0 to 15.5), and normal in the second trimester.
    await expect(result.getByRole('row', { name: /^Haemoglobin HB 11\.0 g\/dL 10\.0–14\.0 Normal/ })).toBeVisible();
    await expectAccessible(bench);
    await benchBrowser.close();
  });

  test('[REQ-CATL-013] [REQ-CATL-014] [REQ-RSLT-027] [REQ-RSLT-028] [REQ-SPEC-019] a validated value calls for a second test, which the signatory approves and the visit gets on the same sample', async ({
    browser,
  }) => {
    test.slow();
    const code = inventedLabCode();
    const second = inventedLabCode();
    const name = `Blood count ${code}`;
    const secondName = `Film review ${second}`;
    await addOrderableTest(browser, second, secondName, async (admin) => {
      await admin.getByRole('textbox', { name: 'Room temperature (hours)' }).fill('24');
      await admin.getByRole('textbox', { name: 'Source of the limits' }).fill('Placeholder source, not reviewed');
    });
    await priceWalkIn(browser, second, '200');
    await addOrderableTest(browser, code, name, async (admin) => {
      const parameter = admin.getByRole('group', { name: 'Parameter 1' });
      await parameter.getByRole('button', { name: 'Add a reflex test' }).click();
      const rule = parameter.getByRole('group', { name: 'Reflex test 1' });
      await rule.getByLabel(/^Test to add/).selectOption({ label: `${second} · ${secondName}` });
      await rule.getByLabel('When').selectOption({ label: 'The value is under or over a limit' });
      await rule.getByLabel(/^Under/).fill('10');
      await rule.getByLabel(/^Source/).fill('Placeholder protocol, not reviewed');
      await expectAccessible(admin);
    });
    await priceWalkIn(browser, code, '450');

    const deskBrowser = await browser.newContext();
    const desk = await deskBrowser.newPage();
    await signIn(desk, 'desk', '/');
    const patient = await registerWalkIn(desk);
    await makeVisit(desk, code);
    const visit = desk.url();
    const sampleId = await labelAndCollect(desk);

    const benchBrowser = await browser.newContext();
    const bench = await benchBrowser.newPage();
    await signIn(bench, 'technologist', '/');
    await acceptAndOpenResult(bench, sampleId, name);
    const result = bench.getByRole('region', { name: `${name} ${code}` });
    await result.getByRole('button', { name: 'Enter Haemoglobin' }).click();
    await result.getByRole('textbox', { name: 'Value in g/dL' }).fill('9.8');
    await result.getByRole('button', { name: 'Save the value' }).click();
    await expect(result.getByText('Haemoglobin recorded.')).toBeVisible();
    await result.getByRole('button', { name: 'Validate', exact: true }).click();
    await expect(result.getByText('Test validated.')).toBeVisible();
    await benchBrowser.close();

    const signatoryBrowser = await browser.newContext();
    const signatory = await signatoryBrowser.newPage();
    await signIn(signatory, 'signatory', '/reflex-tests');
    const reflex = signatory.getByRole('region', { name: `${secondName} for ${patient}` });
    await expect(async () => {
      await signatory.reload();
      await expect(reflex).toBeVisible({ timeout: 2_000 });
    }).toPass({ timeout: 30_000 });
    await expect(reflex.getByText('9.8 g/dL')).toBeVisible();
    await expectAccessible(signatory);
    await reflex.getByRole('button', { name: `Approve ${secondName} for ${patient}` }).click();
    await expect(signatory.getByText(new RegExp(`^${secondName} added to visit `))).toBeVisible();
    await signatoryBrowser.close();

    await desk.goto(visit);
    await expect(desk.getByRole('row', { name: new RegExp(`^${second} ${secondName}`) })).toBeVisible();
    await deskBrowser.close();
  });

  test('[REQ-CATL-015] [REQ-CATL-016] [REQ-ORDR-020] the admin makes a panel, one of its tests printed in lakhs, and the desk orders it by its code', async ({
    browser,
  }) => {
    test.slow();
    const count = inventedLabCode();
    const blood = inventedLabCode();
    const panel = inventedLabCode();
    const heading = `Blood panel ${panel}`;
    await addOrderableTest(browser, blood, `Blood count ${blood}`);
    await priceWalkIn(browser, blood, '450');
    await addOrderableTest(browser, count, `White cell count ${count}`, async (admin) => {
      const parameter = admin.getByRole('group', { name: 'Parameter 1' });
      await parameter.getByRole('button', { name: /base test: Parameter 1$/ }).click();
      await admin.getByRole('searchbox', { name: 'Search the base catalogue for Haemoglobin' }).fill('leucocyte');
      await admin.getByRole('button', { name: 'Use Total leucocyte count for Haemoglobin' }).click();
      await parameter.getByLabel('Unit on the report').selectOption({ label: 'lakhs/cumm' });
      await expectAccessible(admin);
    });
    await priceWalkIn(browser, count, '150');

    const adminBrowser = await browser.newContext();
    const admin = await adminBrowser.newPage();
    await signIn(admin, 'admin', '/panels/new');
    await admin.getByLabel(/^Code/).fill(panel);
    await admin.getByLabel(/^Heading on the report/).fill(heading);
    const finder = admin.getByRole('searchbox', { name: 'Add a test' });
    for (const code of [blood, count]) {
      await finder.fill(code);
      await admin.getByRole('button', { name: `Add ${code}` }).click();
    }
    await expect(admin.getByRole('heading', { name: '2 tests' })).toBeVisible();
    await expectAccessible(admin);
    await admin.getByRole('button', { name: 'Make panel' }).click();
    await expect(admin.getByText(`${panel} is made. The desk can now choose it on a new visit.`)).toBeVisible();
    await adminBrowser.close();

    const deskBrowser = await browser.newContext();
    const desk = await deskBrowser.newPage();
    await signIn(desk, 'desk', '/');
    await makeWalkInVisit(desk, panel);
    await expect(desk.getByText(new RegExp(`^${heading}: ${blood}, ${count}`))).toBeVisible();
    await expectAccessible(desk);
    await deskBrowser.close();
  });
});
