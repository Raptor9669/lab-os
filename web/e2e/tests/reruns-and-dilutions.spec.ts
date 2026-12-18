import { expect, test } from '@playwright/test';

import { expectAccessible } from './support/accessibility';
import { inventedLabCode } from './support/demo-tenant';
import { signIn } from './support/staff';
import { addOrderableTest, priceWalkIn } from './support/tests';
import { acceptAndOpenResult, labelAndCollect, makeWalkInVisit } from './support/visits';

/*
 * Each run adds a test with a code of its own: haemoglobin with the placeholder range
 * support/tests.ts gives. The values and the dilution are made up.
 */
test.describe('Reruns and dilutions', () => {
  test('[REQ-RSLT-011] the bench reruns a sample and then dilutes it, entering the reading and the factor: the value reported is the reading times the factor, and the history keeps every value and how it came about', async ({
    browser,
  }) => {
    // Three people and a test made for the run: three times a journey's usual time.
    test.slow();
    const code = inventedLabCode();
    const name = `Blood count ${code}`;
    await addOrderableTest(browser, code, name);
    await priceWalkIn(browser, code, '450');

    const deskBrowser = await browser.newContext();
    const desk = await deskBrowser.newPage();
    await signIn(desk, 'desk', '/');
    await makeWalkInVisit(desk, code);
    const sampleId = await labelAndCollect(desk);
    await deskBrowser.close();

    const benchBrowser = await browser.newContext();
    const bench = await benchBrowser.newPage();
    await signIn(bench, 'technologist', '/');
    await acceptAndOpenResult(bench, sampleId, name);
    const result = bench.getByRole('region', { name: `${name} ${code}` });
    await result.getByRole('button', { name: 'Enter Haemoglobin' }).click();
    await result.getByRole('textbox', { name: 'Value in g/dL' }).fill('13.0');
    await result.getByRole('button', { name: 'Save the value' }).click();
    await expect(result.getByText('Haemoglobin recorded.')).toBeVisible();

    // A rerun of the same sample.
    await result.getByRole('button', { name: 'Change Haemoglobin' }).click();
    let change = result.getByRole('form', { name: 'Change Haemoglobin' });
    await change.getByRole('radio', { name: 'Rerun' }).check();
    await change.getByRole('textbox', { name: 'Value in g/dL' }).fill('13.4');
    await change.getByRole('textbox', { name: 'Reason for the change' }).fill('Clot suspected');
    await change.getByRole('button', { name: 'Save the value' }).click();
    await expect(result.getByRole('row', { name: /^Haemoglobin HB 13\.4 g\/dL/ })).toBeVisible();

    // A reading on a 1 in 10 dilution: the server reports it times 10, and flags it.
    await result.getByRole('button', { name: 'Change Haemoglobin' }).click();
    change = result.getByRole('form', { name: 'Change Haemoglobin' });
    await change.getByRole('radio', { name: 'Diluted' }).check();
    await change.getByRole('textbox', { name: 'Dilution factor' }).fill('10');
    await change.getByRole('textbox', { name: 'Reading on the diluted sample in g/dL' }).fill('1.62');
    await change.getByRole('textbox', { name: 'Reason for the change' }).fill('Repeated on a dilution');
    await expectAccessible(bench);
    await change.getByRole('button', { name: 'Save the value' }).click();
    await expect(result.getByRole('row', { name: /^Haemoglobin HB 16\.2 g\/dL 12\.0–15\.5 High/ })).toBeVisible();

    await result.getByText('Haemoglobin: 3 values').click();
    await expect(result.getByText('A rerun of the same sample.')).toBeVisible();
    await expect(result.getByText('Diluted 1 in 10: the reading 1.62 g/dL, times 10.')).toBeVisible();
    await expectAccessible(bench);
    await benchBrowser.close();
  });
});
