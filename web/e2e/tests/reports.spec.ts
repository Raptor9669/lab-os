import { readFile } from 'node:fs/promises';

import { type APIRequestContext, type Browser, devices, expect, type Page, test } from '@playwright/test';

import { expectAccessible } from './support/accessibility';
import { inventedLabCode, inventedMobile } from './support/demo-tenant';
import { Agent, enrolPc, SigningHelper } from './support/lab-connect';
import { messageTo } from './support/messages';
import { demoStaff, openStaffMember, signIn } from './support/staff';
import { addOrderableTest, priceWalkIn } from './support/tests';
import { acceptAndOpenResult, labelAndCollect, makeVisit, makeWalkInVisit, registerWalkIn } from './support/visits';

/*
 * A walk-in's test goes from the bench to the signatory's report queue, with a preview of its PDF,
 * and the signatory engine finds nothing stopping the signatory from signing it. The patient is
 * invented and the value made up; the range is the placeholder support/tests.ts gives. The site's
 * address and registration number, and the signatory's council registration, are demo data.
 */
test.describe('Reports', () => {
  test("[REQ-PLAT-022] [REQ-PLAT-023] [REQ-PLAT-024] [REQ-CATL-006] [REQ-REPT-002] [REQ-REPT-003] [REQ-REPT-004] [REQ-REPT-005] [REQ-REPT-006] [REQ-REPT-031] [REQ-REPT-045] the admin gives the site the details its reports print and registers the signatory, and a visit's haematology report is ready for the signatory once its test is validated, with their comment and a watermarked preview, for them to sign", async ({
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
    await expect(
      admin.getByText("The site's details are saved. Reports and bills made from now on print them."),
    ).toBeVisible();
    await expectAccessible(admin);

    await registerSignatory(admin);
    await adminBrowser.close();

    const visitNumber = await validatedVisit(browser, code, name);

    // The visit's report is ready for the signatory, with nothing missing, and its preview is a PDF.
    const signatoryBrowser = await browser.newContext();
    const signatory = await signatoryBrowser.newPage();
    await signIn(signatory, 'signatory', '/');
    await signatory
      .getByRole('navigation', { name: 'Main' })
      .getByRole('link', { name: 'Reports', exact: true })
      .click();
    const queued = await findInQueue(signatory, visitNumber);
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
    await signatory.getByRole('button', { name: 'Add a comment' }).click();
    const comment = 'Suggest a repeat count if symptoms continue.';
    await signatory.getByRole('textbox', { name: 'Comment' }).fill(comment);
    await signatory.getByRole('button', { name: 'Save the comment' }).click();
    await expect(signatory.getByText(comment)).toBeVisible();
    await expect(signatory.getByRole('button', { name: 'Change the comment' })).toBeVisible();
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

  test("[REQ-CONN-008] [REQ-CONN-009] [REQ-REPT-007] [REQ-REPT-008] [REQ-REPT-010] [REQ-REPT-011] [REQ-REPT-012] [REQ-REPT-013] [REQ-REPT-015] [REQ-REPT-024] [REQ-REPT-036] [REQ-REPT-046] [REQ-CONN-010] [REQ-INTG-002] the signatory pairs a signing helper on a PC at the site and authorises a report by entering their token's PIN in it, the patient gets its link by WhatsApp, opens it with a code sent to their number and reads the results on the page, the report goes to the site PC's report printer, and the signatory amends the report, whose new version reaches the patient too", async ({
    browser,
    baseURL,
    request,
  }) => {
    // Four people, an agent and a signing helper that each start their own JVM: three times a journey's usual time.
    test.slow();
    const code = inventedLabCode();
    const name = `Blood count ${code}`;
    const pc = `Reporting room PC ${code}`;
    const helperName = `Pathology room PC ${code}`;
    const reportPrinter = `Reception laser ${code}`;
    const queue = `Lab OS journey queue ${code}`;
    const mobile = inventedMobile();
    const agent = new Agent();
    const helper = new SigningHelper();
    try {
      await addOrderableTest(browser, code, name);
      await priceWalkIn(browser, code, '450');

      // The lab admin registers the signatory, and enrols a PC at the Haryana site, whose rule-pack
      // has reports signed at the site: the signing helper shows it is there by sharing its network.
      const adminBrowser = await browser.newContext();
      const admin = await adminBrowser.newPage();
      await signIn(admin, 'admin', '/');
      await registerSignatory(admin);
      await enrolPc(admin, agent, baseURL ?? '', pc);
      await showResultsOnThePage(admin);

      const visitNumber = await validatedVisit(browser, code, name, { request, mobile });

      // The signatory pairs the signing helper with the code it prints, and it registers the token's certificate.
      const signatoryBrowser = await browser.newContext();
      const signatory = await signatoryBrowser.newPage();
      await signIn(signatory, 'signatory', '/');
      await signatory.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Signing helper' }).click();
      const labId = signatory.locator('dt:text-is("Lab ID") + dd');
      await expect(labId).not.toHaveText('…');
      const lab = (await labId.textContent()) ?? '';
      const pairingCode = await helper.startPairing(baseURL ?? '', lab.trim());
      await signatory.getByRole('textbox', { name: /^Code/ }).fill(pairingCode);
      await signatory.getByRole('textbox', { name: /^PC name/ }).fill(helperName);
      await signatory.getByRole('button', { name: 'Pair', exact: true }).click();
      await expect(signatory.getByText(`Paired ${helperName}. It connects within a minute.`)).toBeVisible();
      await helper.paired();
      helper.run(REGISTERED_NAME);
      const helperCard = signatory.getByRole('region', { name: helperName, exact: true });
      await expect(async () => {
        await signatory.reload();
        await expect(helperCard.getByText('Online', { exact: true })).toBeVisible({ timeout: 1_000 });
        await expect(signatory.getByText(`CN=${REGISTERED_NAME}`, { exact: false })).toBeVisible({ timeout: 1_000 });
      }).toPass({ timeout: 60_000 });
      await expectAccessible(signatory);

      // The report says the helper is at the site, and the signatory authorises it.
      await signatory
        .getByRole('navigation', { name: 'Main' })
        .getByRole('link', { name: 'Reports', exact: true })
        .click();
      const queued = await findInQueue(signatory, visitNumber);
      await queued.getByRole('link').click();
      const signing = signatory.getByRole('region', { name: 'Signing' });
      await expect(signing).toBeVisible();
      const reportPage = signatory.url();
      // Presence rests on the helper's and the PC's heartbeats, so it can take a moment to show.
      await expect(async () => {
        await signatory.reload();
        await expect(
          signing.getByText(
            `Your signing helper on ${helperName} will ask for your token's PIN. It is at the site, on the network of ${pc}.`,
          ),
        ).toBeVisible({ timeout: 1_000 });
      }).toPass({ timeout: 30_000 });
      await signing.getByRole('button', { name: 'Authorise' }).click();
      // Once the helper has signed, the page shows the signed version in place of signing.
      const signed = signatory.getByText(new RegExp(`^Version 1, signed by ${REGISTERED_NAME} on `));
      await expect(signed).toBeVisible({ timeout: 30_000 });
      await expect(signatory.getByRole('link', { name: 'Open the signed PDF' })).toBeVisible();
      await expectAccessible(signatory);

      await openReportLink(browser, request, mobile);

      // The signatory sees where the report went, and that the patient opened it.
      await signatory.reload();
      const delivered = signatory
        .getByRole('region', { name: 'Sending to the patient' })
        .getByRole('row', { name: new RegExp(`WhatsApp to the number ending ${mobile.slice(-4)} `) });
      await expect(delivered).toContainText('Sent');
      await expect(delivered).toContainText('On its own, once signed');
      await expect(delivered).not.toContainText('Not opened');
      await expectAccessible(signatory);

      // The lab admin adds a report printer to the site's PC, and the signatory prints the report on it. The PC
      // has no print queue of that name, so its agent says so, and the screen shows why the report didn't print.
      await admin.goto('/lab-connect');
      const sitePc = admin.getByRole('region', { name: pc, exact: true });
      await sitePc.getByRole('button', { name: `Add a printer to ${pc}` }).click();
      await sitePc.getByRole('textbox', { name: "The printer's name" }).fill(reportPrinter);
      await sitePc.getByRole('radio', { name: 'Reports, on a printer installed on this PC' }).check();
      await sitePc.getByRole('textbox', { name: /^Printer on the PC/ }).fill(queue);
      await sitePc.getByRole('button', { name: 'Add the printer' }).click();
      await expect(sitePc.getByText(`${reportPrinter} added.`)).toBeVisible();
      await signatory.reload();
      const printing = signatory.getByRole('region', { name: 'Print', exact: true });
      await expect(printing.getByRole('combobox', { name: 'Report printer' })).toContainText(reportPrinter);
      await printing.getByRole('button', { name: 'Print', exact: true }).click();
      await expect(
        printing.getByText(`${reportPrinter} didn't print it: There is no printer named “${queue}” on this PC`),
      ).toBeVisible({ timeout: 30_000 });
      await expectAccessible(signatory);

      // The signatory amends the report: only the visit's details were wrong, so no test goes back to
      // the bench. The next version replaces the first, says why, and goes to the patient again.
      await signatory.getByRole('button', { name: 'Amend the report' }).click();
      const amendment = signatory.getByRole('form', { name: 'Amend the report' });
      await amendment.getByRole('textbox', { name: /Why it is amended/ }).fill(AMENDMENT_REASON);
      await amendment.getByRole('button', { name: 'Reopen to amend' }).click();
      await expect(signatory.getByText(/^Being amended: it will replace version 1\./)).toBeVisible();
      await expectAccessible(signatory);
      await expect(async () => {
        await signatory.reload();
        await expect(
          signing.getByText(
            `Your signing helper on ${helperName} will ask for your token's PIN. It is at the site, on the network of ${pc}.`,
          ),
        ).toBeVisible({ timeout: 1_000 });
      }).toPass({ timeout: 30_000 });
      await signing.getByRole('button', { name: 'Authorise' }).click();
      await expect(signatory.getByText(new RegExp(`^Version 2, signed by ${REGISTERED_NAME} on `))).toBeVisible({
        timeout: 30_000,
      });
      await expect(signatory.getByText(`Amended: ${AMENDMENT_REASON}`)).toBeVisible();
      await expect(signatory.getByText('Superseded', { exact: true })).toBeVisible();
      await expectAccessible(signatory);
      expect(await messageTo(request, mobile, 'reporting.report-amended', 'whatsapp')).toContain('was corrected');

      await signatory
        .getByRole('navigation', { name: 'Main' })
        .getByRole('link', { name: 'Reports', exact: true })
        .click();
      await expect(await findInQueue(signatory, visitNumber)).toContainText('Authorised');

      // The lab admin draws the signed version's data for an evidence certificate: the file is unchanged.
      await admin.goto(new URL(reportPage).pathname);
      await admin.getByRole('link', { name: 'Evidence data' }).first().click();
      await expect(admin.getByRole('heading', { level: 1, name: 'Evidence data for a signed report' })).toBeVisible();
      await expect(admin.getByText(/^The file in storage now is the file that was signed/)).toBeVisible();
      await expectAccessible(admin);

      // The signatory revokes the helper, and the lab admin the PC, as when they leave the lab.
      await signatory.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Signing helper' }).click();
      await helperCard.getByRole('button', { name: `Revoke ${helperName}` }).click();
      await helperCard.getByRole('button', { name: 'Revoke the signing helper' }).click();
      await expect(helperCard.getByText('Revoked', { exact: true })).toBeVisible();
      await signatoryBrowser.close();

      await admin.goto('/lab-connect');
      const device = admin.getByRole('region', { name: pc, exact: true });
      await device.getByRole('button', { name: `Revoke ${pc}` }).click();
      await device.getByRole('button', { name: 'Revoke the PC' }).click();
      await expect(device.getByText(`${pc} is revoked.`)).toBeVisible();
      await adminBrowser.close();
    } finally {
      await helper.stop();
      await agent.stop();
    }
  });

  // Holding and releasing a report, and quiet hours, are proved against the server (ReportDeliveryTest): saving the
  // setting here would hold the demo lab's reports in the journeys running alongside this one.
  test('[REQ-REPT-014] [REQ-REPT-043] the lab admin finds, with the delivery settings, quiet hours, and whether reports are held while their bills are due, never one with a critical value', async ({
    page,
  }) => {
    await signIn(page, 'admin', '/');
    await page.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Report delivery' }).click();
    const hold = page.getByRole('radiogroup', { name: 'Hold a report while its bill is due' });
    await expect(hold.getByRole('radio', { name: 'Hold until paid' })).toBeVisible();
    await expect(hold.getByRole('radio', { name: "Don't hold" })).toBeVisible();
    await expect(page.getByText('A report with a critical value is never held.', { exact: false })).toBeVisible();
    await page
      .getByRole('radiogroup', { name: 'Quiet hours' })
      .getByRole('radio', { name: 'Wait until morning' })
      .check();
    await expect(page.getByRole('textbox', { name: 'From' })).toHaveValue('22:00');
    await expect(page.getByRole('textbox', { name: 'Until' })).toHaveValue('07:00');
    await expectAccessible(page);
  });

  // Earlier results and letterhead copies are proved against the server (ReportCumulativeTest,
  // ReportLetterheadTest): saving the settings here would change the journeys running alongside.
  test('[REQ-REPT-016] [REQ-REPT-018] [REQ-REPT-019] [REQ-REPT-044] the lab admin finds, with the report settings, how many earlier results each test shows, how tests are laid out, the paper reports print on, how they look, and a sample of one', async ({
    page,
  }) => {
    await signIn(page, 'admin', '/');
    await page.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Report settings' }).click();
    const earlier = page.getByRole('radiogroup', { name: 'Earlier results shown beside each test' });
    await expect(earlier.getByRole('radio', { name: 'None' })).toBeVisible();
    await expect(earlier.getByRole('radio', { name: 'The last 3' })).toBeVisible();
    const layout = page.getByRole('radiogroup', { name: 'How reports lay out their tests' });
    await expect(layout.getByRole('radio', { name: 'By department, each on a page of its own' })).toBeVisible();
    const paper = page.getByRole('radiogroup', { name: 'Paper the lab prints reports on' });
    await expect(paper.getByRole('radio', { name: 'Plain paper only' })).toBeVisible();
    await expect(paper.getByRole('radio', { name: 'Also pre-printed letterhead' })).toBeVisible();
    await expect(page.getByRole('radiogroup', { name: 'Typeface' })).toBeVisible();
    await expect(page.getByRole('form', { name: "The lab's logo" })).toBeVisible();
    await expectAccessible(page);
    const sample = await page.getByRole('link', { name: 'See a sample report' }).getAttribute('href');
    const pdf = await page.request.get(sample ?? '');
    expect(pdf.headers()['content-type']).toBe('application/pdf');
  });
});

/** Why the journey's report is amended: a detail of the visit, so no test goes back to the bench. */
const AMENDMENT_REASON = 'The referring doctor was recorded wrongly';

/** The name the signatory is registered under with the council, which their DSC certificate carries. */
const REGISTERED_NAME = `Dr ${demoStaff.signatory}`;

/** The lab admin, on [admin], records the signatory's council registration and their MD in pathology. */
async function registerSignatory(admin: Page): Promise<void> {
  await openStaffMember(admin, demoStaff.signatory);
  const registration = admin.getByRole('form', { name: 'Signatory registration' });
  await registration.getByRole('textbox', { name: 'Name as registered with the council' }).fill(REGISTERED_NAME);
  await registration.getByRole('checkbox', { name: 'MD Pathology' }).check();
  await registration.getByRole('textbox', { name: 'Council', exact: true }).fill('Demo Medical Council');
  await registration.getByRole('textbox', { name: 'Registration number' }).fill('DMC/2011/0001');
  await registration.getByLabel('Valid until').fill('2030-03-31');
  await registration.getByRole('button', { name: 'Save the registration' }).click();
  await expect(
    registration.getByText('The registration is saved. The signatory engine uses it from now on.'),
  ).toBeVisible();
  await expectAccessible(admin);
}

/** The lab admin, on [admin], has report links show the results on the page too. No other journey opens a report's link. */
async function showResultsOnThePage(admin: Page): Promise<void> {
  await admin.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Report delivery' }).click();
  await admin
    .getByRole('radiogroup', { name: 'What a link shows' })
    .getByRole('radio', { name: 'The PDF, and the results on the page' })
    .check();
  await admin.getByRole('button', { name: 'Save', exact: true }).click();
  await expect(admin.getByText('The delivery settings are saved.')).toBeVisible();
}

/**
 * The patient opens, on their phone, the link to their signed report that came by WhatsApp: their
 * record has only an age, so a code sent to their [mobile] opens it. They read the results and download the signed PDF.
 */
async function openReportLink(browser: Browser, request: APIRequestContext, mobile: string): Promise<void> {
  const ready = await messageTo(request, mobile, 'reporting.report-ready', 'whatsapp');
  expect(ready).toContain('is ready. To open it, go to');
  const link = /https?:\/\/\S+\/d\/[A-Za-z0-9_-]{43}/.exec(ready)?.[0];
  if (link === undefined) throw new Error(`No link in “${ready}”`);
  const phoneBrowser = await browser.newContext({ ...devices['Pixel 7'], acceptDownloads: true });
  const phone = await phoneBrowser.newPage();
  await phone.goto(link);
  await expect(phone.getByRole('heading', { level: 1, name: 'Your lab report' })).toBeVisible();
  await expectAccessible(phone);
  await phone.getByRole('button', { name: 'Send code' }).click();
  await expect(
    phone.getByText(`A code was sent to the number ending ${mobile.slice(-4)} by WhatsApp.`, { exact: false }),
  ).toBeVisible();

  const message = await messageTo(request, mobile, 'reporting.report-code', 'whatsapp');
  const code = /\d{6}/.exec(message)?.[0];
  if (code === undefined) throw new Error(`No code in “${message}”`);
  await phone.getByRole('textbox', { name: 'Code from the message' }).fill(code);
  await phone.getByRole('button', { name: 'Open my report' }).click();

  await expect(phone.getByRole('heading', { name: 'Your report is ready' })).toBeVisible();
  await expect(phone.getByRole('heading', { name: 'Your results' })).toBeVisible();
  await expect(phone.getByText("Below the lab's range")).toBeVisible();
  await expectAccessible(phone);
  const download = phone.waitForEvent('download');
  await phone.getByRole('button', { name: 'Download the report (PDF)' }).click();
  const pdf = await readFile(await (await download).path());
  expect(pdf.subarray(0, 5).toString('latin1')).toBe('%PDF-');
  // The page keeps nothing on the phone: the check passed travels with each form, not in a cookie.
  expect((await phoneBrowser.cookies()).length).toBe(0);
  await phoneBrowser.close();
}

/**
 * The desk makes a walk-in visit for the test [code] and collects its tube, and the bench enters a
 * low haemoglobin and validates the test [name]. Returns the visit's number. With [consenting], the
 * patient has that mobile on their record, and agrees at the desk to have their reports by WhatsApp.
 */
async function validatedVisit(
  browser: Browser,
  code: string,
  name: string,
  consenting?: { request: APIRequestContext; mobile: string },
): Promise<string> {
  // The desk makes the visit, labels its tube and collects it.
  const deskBrowser = await browser.newContext();
  const desk = await deskBrowser.newPage();
  await signIn(desk, 'desk', '/');
  if (consenting === undefined) await makeWalkInVisit(desk, code);
  else {
    await registerWalkIn(desk, consenting.mobile);
    await agreeToReportsByWhatsApp(desk, consenting.request, consenting.mobile);
    await makeVisit(desk, code);
  }
  const made = (await desk.getByText(/^Visit MAIN-\d{6}-\d{4,} made\./).textContent()) ?? '';
  const visitNumber = /MAIN-\d{6}-\d{4,}/.exec(made)?.[0] ?? '';
  const sampleId = await labelAndCollect(desk);
  await deskBrowser.close();

  // The bench accepts the tube, enters a low haemoglobin and validates the test.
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
  return visitNumber;
}

/** The patient on [desk]'s record agrees to testing and to reports by WhatsApp, confirmed by a code sent to [mobile]. */
async function agreeToReportsByWhatsApp(desk: Page, request: APIRequestContext, mobile: string): Promise<void> {
  await desk.getByRole('region', { name: 'Privacy choices' }).getByRole('link', { name: 'Ask for consent' }).click();
  for (const purpose of ['Testing your samples and reporting the results', 'Reports by WhatsApp'])
    await desk.getByRole('checkbox', { name: `I agree to: ${purpose}` }).check();
  await desk.getByRole('button', { name: 'Send code' }).click();
  const code = /\d{6}/.exec(await messageTo(request, mobile, 'consent.mobile-check'))?.[0];
  if (code === undefined) throw new Error('No code in the message');
  await desk.getByRole('textbox', { name: 'Code from the message' }).fill(code);
  await desk.getByRole('button', { name: 'Record choices' }).click();
  await expect(desk.getByText(/^Choices recorded on /)).toBeFocused();
  await desk.getByRole('link', { name: 'Back to the record' }).click();
}

/**
 * The row of [visitNumber]'s report in the queue, found by the visit's number (REQ-REPT-031): the
 * queue lists the 200 longest waiting, and the report is drafted a moment after its test is validated.
 */
async function findInQueue(page: Page, visitNumber: string) {
  const row = page.getByRole('row', { name: new RegExp(` ${visitNumber} `) });
  await expect(async () => {
    await page.reload();
    await page.getByRole('textbox', { name: 'Visit number' }).fill(visitNumber);
    await page.getByRole('button', { name: 'Find', exact: true }).click();
    await expect(row).toBeVisible({ timeout: 1_000 });
  }).toPass({ timeout: 30_000 });
  return row;
}
