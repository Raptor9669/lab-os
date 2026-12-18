import { expect, test } from '@playwright/test';

import { expectAccessible } from './support/accessibility';
import { inventedLabCode } from './support/demo-tenant';
import { signIn } from './support/staff';
import { approveFirstVersion, fillNewTest, priceWalkIn } from './support/tests';
import { acceptAndOpenResult, labelAndCollect, makeWalkInVisit } from './support/visits';

/*
 * Each run adds a test with a code of its own: haemoglobin with the placeholder range support/tests.ts
 * gives, and a placeholder critical low of 7.0 (not clinical content). The patient, the doctor and
 * the number called are invented.
 */
test.describe('Critical calls', () => {
  test("[REQ-CATL-009] [REQ-RSLT-009] [REQ-RSLT-010] a value below the test's critical low is flagged and opens an alert on the board, and the bench logs the call that tells the doctor, with their read-back, which closes it", async ({
    browser,
  }) => {
    // Four people and a test made for the run: three times a journey's usual time.
    test.slow();
    const code = inventedLabCode();
    const name = `Blood count ${code}`;

    // The admin drafts the test with a critical low on its range, and the pathologist approves it.
    const adminBrowser = await browser.newContext();
    const admin = await adminBrowser.newPage();
    await signIn(admin, 'admin', '/tests/new');
    await fillNewTest(admin, code, name);
    await admin.getByRole('group', { name: 'Range 1' }).getByRole('textbox', { name: 'Critical low' }).fill('7');
    await admin.getByRole('button', { name: 'Save draft' }).click();
    const draft = admin.getByRole('region', { name: 'Draft: version 1' });
    await expect(draft.getByText('Critical below 7.0 g/dL')).toBeVisible();
    await adminBrowser.close();
    await approveFirstVersion(browser, code);
    await priceWalkIn(browser, code, '450');

    const deskBrowser = await browser.newContext();
    const desk = await deskBrowser.newPage();
    await signIn(desk, 'desk', '/');
    await makeWalkInVisit(desk, code);
    const sampleId = await labelAndCollect(desk);
    await deskBrowser.close();

    // The bench enters a haemoglobin below the critical low: it is flagged at once.
    const benchBrowser = await browser.newContext();
    const bench = await benchBrowser.newPage();
    await signIn(bench, 'technologist', '/');
    await acceptAndOpenResult(bench, sampleId, name);
    const result = bench.getByRole('region', { name: `${name} ${code}` });
    await result.getByRole('button', { name: 'Enter Haemoglobin' }).click();
    await result.getByRole('textbox', { name: 'Value in g/dL' }).fill('6.1');
    await result.getByRole('button', { name: 'Save the value' }).click();
    await expect(
      result.getByRole('row', { name: /^Haemoglobin HB 6\.1 g\/dL 12\.0–15\.5 Critical low/ }),
    ).toBeVisible();

    // The board shows the alert; the bench logs the call that reached the doctor.
    await bench.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Critical calls' }).click();
    // Alerts of earlier runs may be open too: this run's is the one for its sample.
    const alert = bench.getByRole('region').filter({ hasText: `sample ${sampleId}.` });
    await expect(alert.getByText('Open', { exact: true })).toBeVisible();
    await expect(alert.getByRole('list', { name: 'Critical values' })).toContainText('6.1 g/dL');
    await expectAccessible(bench);
    await alert.getByRole('button', { name: /^Log a call about/ }).click();
    const call = bench.getByRole('form', { name: new RegExp(`^Log a call about ${name}`) });
    await call.getByRole('textbox', { name: 'Whom you called' }).fill('Dr Invented');
    await call.getByRole('textbox', { name: 'Number called' }).fill('+91 99999 00001');
    await call.getByRole('textbox', { name: 'What they read back' }).fill('Haemoglobin 6.1, critical low');
    await expectAccessible(bench);
    await call.getByRole('button', { name: 'Log the call' }).click();

    await expect(
      bench.getByText(new RegExp(`^Call logged\\. The alert for ${name} \\(.+\\) is closed\\.$`)),
    ).toBeVisible();
    const closed = bench.getByRole('region', { name: 'Closed this week' });
    await expect(closed.getByRole('row').filter({ hasText: name })).toContainText('Told Dr Invented (doctor)');
    await benchBrowser.close();
  });
});
