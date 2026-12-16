import { expect, test } from '@playwright/test';

import { expectAccessible } from './support/accessibility';
import { inventedLabCode } from './support/demo-tenant';
import { demoStaff, signIn } from './support/staff';
import { addOrderableTest, priceWalkIn } from './support/tests';
import { makeWalkInVisit } from './support/visits';

/*
 * A walk-in's test goes from the bench to the signatory's report queue, with a preview of its PDF,
 * and the signatory engine finds nothing stopping the signatory from signing it. The patient is
 * invented and the value made up; the range is the placeholder support/tests.ts gives. The site's
 * address and registration number, and the signatory's council registration, are demo data.
 */
test.describe('Reports', () => {
  test("[REQ-PLAT-022] [REQ-PLAT-023] [REQ-PLAT-024] [REQ-CATL-006] [REQ-REPT-002] [REQ-REPT-003] [REQ-REPT-004] [REQ-REPT-005] [REQ-REPT-006] the admin gives the site the details its reports print and registers the signatory, and a visit's haematology report is ready for the signatory once its test is validated, with a watermarked preview, for them to sign", async ({
    browser,
  }) => {
    // Four people and a test made for the run: three times a journey's usual time.
    test.slow();
    const code = inventedLabCode();
    const name = `Blood count ${code}`;
    await addOrderableTest(browser, code, name);
    await priceWalkIn(browser, code, '450');

    // The lab admin gives the Haryana site its address and its Clinical Establishments number.
    const adminBrowser = await browser.newContext();
    const admin = await adminBrowser.newPage();
    await signIn(admin, 'admin', '/');
    await admin.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Sites' }).click();
    await admin.getByRole('link', { name: 'Demo Diagnostics, Sector 14' }).click();
    await expect(admin.getByText(/Follows the Haryana rule-pack/)).toBeVisible();
    await admin.getByRole('textbox', { name: 'Address' }).fill('14 Demo Road, Sector 14\nGurugram 122001');
    await admin.getByRole('textbox', { name: 'CE Registration No.' }).fill('DEMO/GGN/0001');
    await admin.getByRole('button', { name: 'Save' }).click();
    await expect(admin.getByText("The site's details are saved. Reports drawn from now on print them.")).toBeVisible();
    await expectAccessible(admin);

    // The lab admin records the signatory's council registration and their MD in pathology.
    await admin.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Staff' }).click();
    await admin.getByRole('link', { name: demoStaff.signatory }).click();
    const registration = admin.getByRole('form', { name: 'Signatory registration' });
    await registration
      .getByRole('textbox', { name: 'Name as registered with the council' })
      .fill(`Dr ${demoStaff.signatory}`);
    await registration.getByRole('checkbox', { name: 'MD Pathology' }).check();
    await registration.getByRole('textbox', { name: 'Council', exact: true }).fill('Demo Medical Council');
    await registration.getByRole('textbox', { name: 'Registration number' }).fill('DMC/2011/0001');
    await registration.getByLabel('Valid until').fill('2030-03-31');
    await registration.getByRole('button', { name: 'Save the registration' }).click();
    await expect(
      registration.getByText('The registration is saved. The signatory engine uses it from now on.'),
    ).toBeVisible();
    await expectAccessible(admin);
    await adminBrowser.close();

    // The desk makes the visit, labels its tube and collects it.
    const deskBrowser = await browser.newContext();
    const desk = await deskBrowser.newPage();
    await signIn(desk, 'desk', '/');
    await makeWalkInVisit(desk, code);
    const made = (await desk.getByText(/^Visit MAIN-\d{6}-\d{4,} made\./).textContent()) ?? '';
    const visitNumber = /MAIN-\d{6}-\d{4,}/.exec(made)?.[0] ?? '';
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
    await deskBrowser.close();

    // The bench accepts the tube, enters a low haemoglobin and validates the test.
    const benchBrowser = await browser.newContext();
    const bench = await benchBrowser.newPage();
    await signIn(bench, 'technologist', '/samples');
    const field = bench.getByRole('textbox', { name: 'Sample ID' });
    await field.fill(sampleId);
    await field.press('Enter');
    await bench.getByRole('button', { name: `Accept sample ${sampleId}` }).click();
    await expect(bench.getByText(`Sample ${sampleId} accepted.`)).toBeVisible();
    await bench.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Results' }).click();
    const row = bench.getByRole('row', { name: new RegExp(`^${sampleId} `) });
    await expect(async () => {
      await bench.reload();
      await expect(row).toBeVisible({ timeout: 1_000 });
    }).toPass({ timeout: 30_000 });
    await row.getByRole('link', { name }).click();
    const result = bench.getByRole('region', { name: `${name} ${code}` });
    await result.getByRole('button', { name: 'Enter Haemoglobin' }).click();
    await result.getByRole('textbox', { name: 'Value in g/dL' }).fill('9.8');
    await result.getByRole('button', { name: 'Save the value' }).click();
    await expect(result.getByText('Haemoglobin recorded.')).toBeVisible();
    await result.getByRole('button', { name: 'Validate', exact: true }).click();
    await expect(result.getByText('Test validated.')).toBeVisible();
    await benchBrowser.close();

    // The visit's report is ready for the signatory, with nothing missing, and its preview is a PDF.
    const signatoryBrowser = await browser.newContext();
    const signatory = await signatoryBrowser.newPage();
    await signIn(signatory, 'signatory', '/');
    await signatory.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Reports' }).click();
    const queued = signatory.getByRole('row', { name: new RegExp(` ${visitNumber} `) });
    await expect(async () => {
      await signatory.reload();
      await expect(queued).toBeVisible({ timeout: 1_000 });
    }).toPass({ timeout: 30_000 });
    await expect(queued).toContainText('1 of 1 validated');
    await expect(queued).toContainText('1 flagged');
    await expect(queued).toContainText('Ready');
    await expectAccessible(signatory);
    await queued.getByRole('link').click();

    const report = signatory.getByRole('region', { name: `${name} ${code}` });
    await expect(report.getByText('Validated')).toBeVisible();
    await expect(report.getByRole('row', { name: 'Haemoglobin 9.8 Low g/dL 12.0–15.5' })).toBeVisible();
    await expect(signatory.getByText('The report lacks details the site must print')).toHaveCount(0);
    await expect(
      signatory
        .getByRole('region', { name: 'Signing' })
        .getByText('You may sign this report: the signatory engine finds nothing in the way.'),
    ).toBeVisible();
    await expectAccessible(signatory);
    const preview = signatory.getByRole('link', { name: 'Preview the PDF' });
    await expect(preview).toHaveAttribute('target', '_blank');
    const response = await signatory.request.get((await preview.getAttribute('href')) ?? '');
    expect(response.status()).toBe(200);
    expect(response.headers()['content-type']).toBe('application/pdf');
    expect(response.headers()['cache-control']).toContain('no-store');
    expect((await response.body()).subarray(0, 5).toString('latin1')).toBe('%PDF-');
    await signatoryBrowser.close();
  });
});
