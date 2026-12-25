import type { ReportDetails } from '@labos/api-client/reporting';
import { screen, within } from '@testing-library/react';
import { fakeApi, json, problem } from '../../test/fake-api';
import {
  adminSession,
  biochemist,
  CO_SIGNATORIES_PATH,
  coSigning,
  deskSession,
  draftReport,
  mainSite,
  openBatch,
  pathologistSession,
  readyReport,
  readyToSign,
  REPORTS_PATH,
  reportSummaryOf,
  SIGN_BATCHES_PATH,
  signedIn,
} from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const DRAFT = `${REPORTS_PATH}/${draftReport.id}`;
const READY = `${REPORTS_PATH}/${readyReport.id}`;
const BATCH = `${SIGN_BATCHES_PATH}/${openBatch.id}`;
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;

const SECOND_VERSION = '1b2c3d4e-5f60-4a7b-8c9d-0e1f2a3b4c5d';

describe('the report queue', () => {
  it("is in the signatory's navigation, with the reports ready, and the drafts on asking", async () => {
    const api = fakeApi({
      ...signedIn(pathologistSession),
      [`GET ${REPORTS_PATH}`]: (request) =>
        json({
          items: [
            request.query.get('status') === 'draft' ? reportSummaryOf(draftReport) : reportSummaryOf(readyReport),
          ],
        }),
    });
    const { user } = renderApp('/');

    await user.click(await screen.findByRole('link', { name: 'Reports' }));

    expect(
      await screen.findByRole('row', {
        name: /^Asha Verma P00000043 MAIN-261214-0001 2 of 2 validated 1 flagged Ready /,
      }),
    ).toBeInTheDocument();
    expect(api.sentTo(`GET ${REPORTS_PATH}`)[0]?.query.get('status')).toBe('ready');

    await user.click(screen.getByRole('radio', { name: 'Drafts' }));
    expect(
      await screen.findByRole('row', { name: /^Asha Verma .* 1 of 2 validated 1 flagged Draft / }),
    ).toBeInTheDocument();
    expect(api.sentTo(`GET ${REPORTS_PATH}`).at(-1)?.query.get('status')).toBe('draft');
  });

  it('lets a signatory choose reports to authorise together, but not one with flagged results', async () => {
    const normal = { ...reportSummaryOf(readyReport), flaggedCount: 0 };
    const other = { ...normal, id: '8091a2b3-c4d5-4e6f-9071-829304152637', patientName: 'Ravi Kumar' };
    const flagged = {
      ...reportSummaryOf(readyReport),
      id: '91a2b3c4-d5e6-4f70-8182-930415263748',
      patientName: 'Meera Iyer',
    };
    const api = fakeApi({
      ...signedIn(pathologistSession),
      [`GET ${REPORTS_PATH}`]: json({ items: [normal, other, flagged] }),
      [`POST ${SIGN_BATCHES_PATH}`]: json({ ...openBatch, reportCount: 2 }, 201),
      [`GET ${BATCH}`]: json({ ...openBatch, reportCount: 2 }),
    });
    const { user } = renderApp('/reports');

    await user.click(await screen.findByRole('checkbox', { name: /^Choose the report for Asha Verma/ }));
    await user.click(screen.getByRole('checkbox', { name: /^Choose the report for Ravi Kumar/ }));
    expect(screen.queryByRole('checkbox', { name: /Meera Iyer/ })).toBeNull();
    await user.click(screen.getByRole('button', { name: 'Authorise 2 reports' }));

    expect(await screen.findByText('3F9A-07C2-B1D4-E865')).toBeInTheDocument();
    const [sent] = api.sentTo(`POST ${SIGN_BATCHES_PATH}`);
    expect(sent?.body).toEqual({ reports: [normal.id, other.id] });
  });

  it('lists urgent reports marked, says when more wait than it lists, and finds a report by its visit [REQ-REPT-031]', async () => {
    const urgent = { ...reportSummaryOf(readyReport), urgent: true };
    const api = fakeApi({
      ...signedIn(pathologistSession),
      [`GET ${REPORTS_PATH}`]: (request) =>
        request.query.get('visitNumber') === null
          ? json({ items: [urgent], more: true })
          : json({ items: [reportSummaryOf(draftReport)], more: false }),
    });
    const { user } = renderApp('/reports');

    expect(await screen.findByRole('row', { name: /^Asha Verma .* Ready Urgent / })).toBeInTheDocument();
    expect(screen.getByText(/^More reports wait than the 1 listed here/)).toBeInTheDocument();

    await user.type(screen.getByRole('textbox', { name: 'Visit number' }), 'not a number');
    await user.click(screen.getByRole('button', { name: 'Find' }));
    expect(await screen.findByText(/^Enter the visit's number, such as/)).toBeInTheDocument();

    await user.clear(screen.getByRole('textbox', { name: 'Visit number' }));
    await user.type(screen.getByRole('textbox', { name: 'Visit number' }), 'main-261214-0001');
    await user.click(screen.getByRole('button', { name: 'Find' }));
    expect(await screen.findByRole('row', { name: /^Asha Verma .* Draft / })).toBeInTheDocument();
    expect(api.sentTo(`GET ${REPORTS_PATH}`).at(-1)?.query.get('visitNumber')).toBe('MAIN-261214-0001');
    expect(screen.queryByRole('radio', { name: 'Drafts' })).toBeNull();

    await user.click(screen.getByRole('button', { name: 'Show the queue' }));
    expect(await screen.findByRole('radio', { name: 'Ready' })).toBeChecked();
  });

  it('names colleagues to co-sign, and lists the reports waiting for a co-signature [REQ-REPT-032]', async () => {
    const normal = { ...reportSummaryOf(readyReport), flaggedCount: 0 };
    const waiting = {
      ...normal,
      id: '8091a2b3-c4d5-4e6f-9071-829304152637',
      patientName: 'Ravi Kumar',
      coSigning: { ...coSigning, mine: false },
    };
    const mine = { ...waiting, coSigning };
    const api = fakeApi({
      ...signedIn(pathologistSession),
      [`GET ${CO_SIGNATORIES_PATH}`]: json({ items: [biochemist] }),
      [`GET ${REPORTS_PATH}`]: (request) =>
        json({ items: request.query.get('forMyCoSignature') === 'true' ? [mine] : [normal, waiting], more: false }),
      [`POST ${SIGN_BATCHES_PATH}`]: json(openBatch, 201),
      [`GET ${BATCH}`]: json({ ...openBatch, status: 'completed', awaitingCoSignature: [normal.id] }),
    });
    const { user } = renderApp('/reports');

    // A report someone else must co-sign next isn't theirs to choose.
    expect(await screen.findByRole('row', { name: /^Ravi Kumar .* Waiting for co-signature / })).toBeInTheDocument();
    expect(screen.queryByRole('checkbox', { name: /^Choose the report for Ravi Kumar/ })).toBeNull();
    await user.click(screen.getByRole('checkbox', { name: /^Choose the report for Asha Verma/ }));
    await user.click(await screen.findByRole('checkbox', { name: /^Dr Bina Chem/ }));
    await user.click(screen.getByRole('button', { name: 'Authorise' }));

    expect(await screen.findByText('You signed the report. It now waits for a co-signature.')).toBeInTheDocument();
    expect(api.sentTo(`POST ${SIGN_BATCHES_PATH}`)[0]?.body).toEqual({
      reports: [normal.id],
      coSignatories: [biochemist.id],
    });

    await user.click(screen.getByRole('button', { name: 'Choose more reports' }));
    await user.click(screen.getByRole('radio', { name: 'For my co-signature' }));
    expect(await screen.findByRole('row', { name: /Ravi Kumar .* Your co-signature / })).toBeInTheDocument();
    expect(screen.getByRole('checkbox', { name: /^Choose the report for Ravi Kumar/ })).toBeInTheDocument();
    expect(screen.queryByRole('group', { name: 'Co-signatories' })).toBeNull();
  });

  it("isn't open to the front desk", async () => {
    fakeApi(signedIn(deskSession));
    renderApp('/reports');

    expect(await screen.findByText(/permission/i)).toBeInTheDocument();
    expect(
      within(screen.getByRole('navigation', { name: 'Main' })).queryByRole('link', { name: 'Reports' }),
    ).toBeNull();
  });
});

describe('a report', () => {
  it('shows each validated test with its values, the tests still at the bench, and what the site lacks', async () => {
    fakeApi({ ...signedIn(pathologistSession), [`GET ${DRAFT}`]: json(draftReport) });
    renderApp(`/reports/${draftReport.id}`);

    expect(await screen.findByRole('heading', { name: 'Report for Asha Verma' })).toBeInTheDocument();
    expect(screen.getByText('F / 36 y')).toBeInTheDocument();
    const cbc = screen.getByRole('region', { name: 'Complete blood count CBC' });
    expect(within(cbc).getByText('Validated')).toBeInTheDocument();
    expect(within(cbc).getByText('Method: Fixture method')).toBeInTheDocument();
    expect(within(cbc).getByRole('row', { name: 'Haemoglobin 9.0 Low g/dL 12.0–15.5' })).toBeInTheDocument();
    expect(within(cbc).getByRole('row', { name: 'Total leucocyte count 7.50 10³/µL 4.00–11.00' })).toBeInTheDocument();
    const abo = screen.getByRole('region', { name: 'ABO blood group ABO' });
    expect(within(abo).getByText('Not yet validated')).toBeInTheDocument();
    expect(within(abo).queryByRole('table')).toBeNull();

    expect(screen.getByText('The report lacks details the site must print')).toBeInTheDocument();
    expect(screen.getByText("The site's address")).toBeInTheDocument();
    expect(screen.getByText('Ask the lab admin to add them under Sites.')).toBeInTheDocument();

    const preview = screen.getByRole('link', { name: 'Preview the PDF' });
    expect(preview).toHaveAttribute('href', `${DRAFT}/preview`);
    expect(preview).toHaveAttribute('target', '_blank');
    // The server says whether one may sign only to a signatory at the report's site.
    expect(screen.queryByRole('region', { name: 'Signing' })).toBeNull();
  });

  it('tells a signatory each thing that stops them signing, naming the test it concerns', async () => {
    fakeApi({
      ...signedIn(pathologistSession),
      [`GET ${DRAFT}`]: json({
        ...draftReport,
        signing: {
          eligible: false,
          coSignatureFor: [],
          blocks: [
            { reason: 'report_not_ready' },
            { reason: 'council_registration_expired' },
            { reason: 'outside_subject', testCode: 'CBC', department: 'haematology' },
          ],
        },
      }),
    });
    renderApp(`/reports/${draftReport.id}`);

    const signing = await screen.findByRole('region', { name: 'Signing' });
    expect(within(signing).getByText("You can't sign this report yet:")).toBeInTheDocument();
    expect(within(signing).getByText('Some of its tests still wait for validation.')).toBeInTheDocument();
    expect(within(signing).getByText(/Your council registration has passed its renewal date/)).toBeInTheDocument();
    expect(
      within(signing).getByText(
        'Complete blood count is a Haematology test, outside the subjects of your qualifications.',
      ),
    ).toBeInTheDocument();
  });

  it('has a signatory choose who co-signs the departments outside their subjects [REQ-REPT-032]', async () => {
    const outside = [{ reason: 'outside_subject' as const, testCode: 'CBC', department: 'haematology' as const }];
    const signing = { ...readyToSign, eligible: false, blocks: outside, coSignatureFor: ['haematology' as const] };
    const api = fakeApi({
      ...signedIn(pathologistSession),
      [`GET ${CO_SIGNATORIES_PATH}`]: json({ items: [biochemist] }),
      [`GET ${READY}`]: json({ ...readyReport, signing }),
      [`POST ${SIGN_BATCHES_PATH}`]: json(openBatch, 201),
      [`GET ${BATCH}`]: json(openBatch),
    });
    const { user } = renderApp(`/reports/${readyReport.id}`);

    const region = await screen.findByRole('region', { name: 'Signing' });
    expect(within(region).getByText(/^Tests in Haematology are outside your subjects/)).toBeInTheDocument();
    expect(within(region).getByRole('button', { name: 'Authorise' })).toBeDisabled();
    await user.click(await within(region).findByRole('checkbox', { name: /^Dr Bina Chem MD \(Biochemistry\)/ }));
    await user.click(within(region).getByRole('button', { name: 'Authorise' }));

    expect(await screen.findByText('3F9A-07C2-B1D4-E865')).toBeInTheDocument();
    expect(api.sentTo(`POST ${SIGN_BATCHES_PATH}`)[0]?.body).toEqual({
      reports: [readyReport.id],
      coSignatories: [biochemist.id],
    });
  });

  it('says no one can co-sign while the lab has no other signatory [REQ-REPT-032]', async () => {
    const outside = [{ reason: 'outside_subject' as const, testCode: 'CBC', department: 'haematology' as const }];
    fakeApi({
      ...signedIn(pathologistSession),
      [`GET ${READY}`]: json({
        ...readyReport,
        signing: { ...readyToSign, eligible: false, blocks: outside, coSignatureFor: ['haematology'] },
      }),
    });
    renderApp(`/reports/${readyReport.id}`);

    expect(await screen.findByText(/^No other signatory at your sites has a profile/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Authorise' })).toBeDisabled();
  });

  it('shows who has signed a report being co-signed, lets the next sign, and cancels with a reason [REQ-REPT-032]', async () => {
    const api = fakeApi({
      ...signedIn(pathologistSession),
      [`GET ${READY}`]: json({
        ...readyReport,
        coSigning,
        signing: { ...readyToSign, eligible: false, coSignatureFor: ['haematology'] },
      }),
      [`POST ${READY}/co-signing/cancellation`]: json({ ...readyReport, signing: readyToSign }),
    });
    const { user } = renderApp(`/reports/${readyReport.id}`);

    expect(await screen.findByText(/^This report is being co-signed/)).toBeInTheDocument();
    const signatures = screen.getAllByRole('listitem').filter((item) => item.textContent.includes('Dr '));
    expect(signatures[0]).toHaveTextContent(/^Dr Bina Chem\s*Biochemistry\s*Signed 14-12-2026/);
    expect(signatures[1]).toHaveTextContent(/^Dr Asha Path\s*Haematology\s*Waiting/);
    const region = screen.getByRole('region', { name: 'Signing' });
    expect(within(region).getByText(/^This report waits for your co-signature/)).toBeInTheDocument();
    expect(within(region).getByRole('button', { name: 'Authorise' })).toBeEnabled();

    await user.click(within(region).getByRole('button', { name: 'Cancel the co-signing' }));
    await user.click(within(region).getByRole('button', { name: 'Cancel the co-signing' }));
    expect(await within(region).findByText('Say why the co-signing is cancelled.')).toBeInTheDocument();
    await user.type(within(region).getByRole('textbox', { name: /^Why it is cancelled/ }), 'Dr Chem is away');
    await user.click(within(region).getByRole('button', { name: 'Cancel the co-signing' }));

    expect(await within(region).findByText(/^You may sign this report/)).toBeInTheDocument();
    expect(api.sentTo(`POST ${READY}/co-signing/cancellation`)[0]?.body).toEqual({ reason: 'Dr Chem is away' });
    expect(screen.queryByText(/^This report is being co-signed/)).toBeNull();
  });

  it('holds a co-signature back while something on the report is older than a correction [REQ-REPT-032]', async () => {
    fakeApi({
      ...signedIn(pathologistSession),
      [`GET ${READY}`]: json({
        ...readyReport,
        coSigning,
        signing: {
          ...readyToSign,
          eligible: false,
          coSignatureFor: ['haematology'],
          blocks: [
            { reason: 'outside_subject', testCode: 'CBC', department: 'haematology' },
            { reason: 'ranges_corrected', testCode: 'CBC' },
            { reason: 'comment_outdated' },
          ],
        },
      }),
    });
    renderApp(`/reports/${readyReport.id}`);

    const region = within(await screen.findByRole('region', { name: 'Signing' }));
    expect(region.getAllByRole('listitem')).toHaveLength(2);
    expect(
      region.getByText(/^Complete blood count was validated before its reference range was corrected/),
    ).toBeVisible();
    expect(region.getByText(/^A test was validated after the comment was written/)).toBeVisible();
    expect(region.queryByRole('button', { name: 'Authorise' })).not.toBeInTheDocument();
    expect(region.getByRole('button', { name: 'Cancel the co-signing' })).toBeEnabled();
  });

  it('lets a signatory authorise through their signing helper, showing the checksum the helper shows', async () => {
    const api = fakeApi({
      ...signedIn(pathologistSession),
      [`GET ${READY}`]: json({ ...readyReport, missing: [], signing: readyToSign }),
      [`POST ${SIGN_BATCHES_PATH}`]: json(openBatch, 201),
      [`GET ${BATCH}`]: [
        json(openBatch),
        json({
          ...openBatch,
          status: 'completed',
          authorised: [{ reportId: readyReport.id, versionId: openBatch.id }],
        }),
      ],
    });
    const { user } = renderApp(`/reports/${readyReport.id}`);

    const signing = within(await screen.findByRole('region', { name: 'Signing' }));
    expect(
      signing.getByText('You may sign this report: the signatory engine finds nothing in the way.'),
    ).toBeInTheDocument();
    expect(
      signing.getByText(
        "Your signing helper on Pathology room PC will ask for your token's PIN. It is at the site, on the network of Front desk PC.",
      ),
    ).toBeInTheDocument();
    await user.click(signing.getByRole('button', { name: 'Authorise' }));

    expect(
      await signing.findByText('Check that the signing helper shows this code before you enter the PIN:'),
    ).toBeInTheDocument();
    expect(signing.getByText('3F9A-07C2-B1D4-E865')).toBeInTheDocument();
    const [sent] = api.sentTo(`POST ${SIGN_BATCHES_PATH}`);
    expect(sent?.body).toEqual({ reports: [readyReport.id] });
    expect(sent?.headers.get('Idempotency-Key')).toMatch(UUID);
    expect(await screen.findByText('Authorised the report.', undefined, { timeout: 5000 })).toBeInTheDocument();
  });

  it('lets a signatory sign a draft as an interim report, and then shows the interim in force [REQ-REPT-017]', async () => {
    const interimSigning = {
      ...readyToSign,
      eligible: false,
      interimEligible: true,
      blocks: [{ reason: 'report_not_ready' as const }],
    };
    const api = fakeApi({
      ...signedIn(pathologistSession),
      [`GET ${DRAFT}`]: [
        json({ ...draftReport, missing: [], signing: interimSigning }),
        json({
          ...draftReport,
          missing: [],
          interimVersion: 1,
          signing: interimSigning,
          versions: [
            {
              id: openBatch.id,
              number: 1,
              status: 'authorised',
              interim: true,
              signedBy: 'Dr Fixture Signatory',
              signedAt: '2026-12-14T05:20:00Z',
              sha256: 'ab'.repeat(32),
              verificationUrl: 'https://verify.example.test/r/fixture',
            },
          ],
        }),
      ],
      [`POST ${SIGN_BATCHES_PATH}`]: json(openBatch, 201),
      [`GET ${BATCH}`]: json({
        ...openBatch,
        status: 'completed',
        authorised: [{ reportId: draftReport.id, versionId: openBatch.id }],
      }),
    });
    const { user } = renderApp(`/reports/${draftReport.id}`);

    const signing = within(await screen.findByRole('region', { name: 'Signing' }));
    expect(signing.getByText(/sign the tests validated so far as an interim report/)).toBeInTheDocument();
    await user.click(signing.getByRole('button', { name: 'Sign as an interim report' }));

    const [sent] = api.sentTo(`POST ${SIGN_BATCHES_PATH}`);
    expect(sent?.body).toEqual({ reports: [draftReport.id], interim: true });
    expect(
      await screen.findByText(/Interim report version 1 is signed/, undefined, { timeout: 5000 }),
    ).toBeInTheDocument();
    expect(screen.getByText('Interim report: some tests were still to come.')).toBeInTheDocument();
  });

  it("keeps Authorise off while none of the signatory's helpers is connected, and leads them to pair one", async () => {
    fakeApi({
      ...signedIn(pathologistSession),
      [`GET ${READY}`]: json({ ...readyReport, missing: [], signing: { ...readyToSign, helper: undefined } }),
    });
    renderApp(`/reports/${readyReport.id}`);

    const signing = within(await screen.findByRole('region', { name: 'Signing' }));
    expect(signing.getByText(/None of your signing helpers is connected/)).toBeInTheDocument();
    expect(signing.getByRole('link', { name: 'Open your signing helpers' })).toHaveAttribute('href', '/signing-helper');
    expect(signing.getByRole('button', { name: 'Authorise' })).toBeDisabled();
  });

  it("keeps Authorise off while the helper isn't at a site whose rules have reports signed there", async () => {
    const away = { name: 'Home laptop', presenceRequired: true, presenceShown: false };
    fakeApi({
      ...signedIn(pathologistSession),
      [`GET ${READY}`]: json({ ...readyReport, missing: [], signing: { ...readyToSign, helper: away } }),
    });
    renderApp(`/reports/${readyReport.id}`);

    expect(
      await screen.findByText(
        /This site's rules have its reports signed at the site, and Home laptop isn't on the network/,
      ),
    ).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Authorise' })).toBeDisabled();
  });

  it('says why a batch closed unsigned, and lets the signatory try again', async () => {
    fakeApi({
      ...signedIn(pathologistSession),
      [`GET ${READY}`]: json({ ...readyReport, missing: [], signing: readyToSign }),
      [`POST ${SIGN_BATCHES_PATH}`]: json(openBatch, 201),
      [`GET ${BATCH}`]: json({ ...openBatch, status: 'declined', reason: 'pin_refused' }),
    });
    const { user } = renderApp(`/reports/${readyReport.id}`);

    await user.click(await screen.findByRole('button', { name: 'Authorise' }));

    expect(await screen.findByText("The signing helper didn't sign the reports.")).toBeInTheDocument();
    expect(screen.getByText('The token refused the PIN, or it is locked.')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Try again' }));
    expect(screen.getByRole('button', { name: 'Authorise' })).toBeEnabled();
  });

  it("says what stops the server sending a batch, such as the site's presence rule", async () => {
    fakeApi({
      ...signedIn(pathologistSession),
      [`GET ${READY}`]: json({ ...readyReport, missing: [], signing: readyToSign }),
      [`POST ${SIGN_BATCHES_PATH}`]: problem(422, 'REPORTING_PRESENCE_NOT_SHOWN'),
    });
    const { user } = renderApp(`/reports/${readyReport.id}`);

    await user.click(await screen.findByRole('button', { name: 'Authorise' }));

    expect(
      await screen.findByText(/This site's rules have its reports signed at the site. Sign from a PC on its network/),
    ).toBeInTheDocument();
  });

  it("withholds a sensitive test's results from staff who may not see them, preview included [REQ-REPT-021]", async () => {
    const withheld = {
      ...draftReport,
      sensitive: true,
      restricted: true,
      tests: draftReport.tests.map((test) => ({ ...test, values: [] })),
    };
    fakeApi({ ...signedIn(adminSession), [`GET ${DRAFT}`]: json(withheld) });
    renderApp(`/reports/${draftReport.id}`);

    expect(
      await screen.findByText(/This report has a sensitive test\. Its results are shown only/),
    ).toBeInTheDocument();
    const cbc = screen.getByRole('region', { name: 'Complete blood count CBC' });
    expect(within(cbc).getByText(/Validated\. Its results are shown only to staff/)).toBeInTheDocument();
    expect(within(cbc).queryByRole('table')).toBeNull();
    expect(screen.queryByRole('link', { name: 'Preview the PDF' })).toBeNull();
  });

  it('tells the bench that opening a sensitive report is recorded [REQ-REPT-021]', async () => {
    fakeApi({ ...signedIn(pathologistSession), [`GET ${DRAFT}`]: json({ ...draftReport, sensitive: true }) });
    renderApp(`/reports/${draftReport.id}`);

    expect(
      await screen.findByText('This report has a sensitive test. Each time you open its results is recorded.'),
    ).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Preview the PDF' })).toBeInTheDocument();
  });

  it('leads the lab admin to the site, to give what the report lacks', async () => {
    fakeApi({ ...signedIn(adminSession), [`GET ${DRAFT}`]: json(draftReport) });
    renderApp(`/reports/${draftReport.id}`);

    expect(await screen.findByRole('link', { name: "Add them on the site's page" })).toHaveAttribute(
      'href',
      `/sites/${mainSite.id}`,
    );
  });

  it('says nothing is missing once the site has given everything', async () => {
    fakeApi({
      ...signedIn(pathologistSession),
      [`GET ${REPORTS_PATH}/${readyReport.id}`]: json({ ...readyReport, missing: [] }),
    });
    renderApp(`/reports/${readyReport.id}`);

    const abo = await screen.findByRole('region', { name: 'ABO blood group ABO' });
    expect(within(abo).getByRole('row', { name: 'Blood group B' })).toBeInTheDocument();
    expect(screen.queryByText(/lacks details/)).toBeNull();
  });
});

describe('amending a signed report', () => {
  const signatory = {
    ...pathologistSession,
    permissions: [...pathologistSession.permissions, 'reporting.report.amend'],
  };
  const firstVersion = {
    id: '0a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d',
    number: 1,
    status: 'authorised' as const,
    signedBy: 'Dr Pathologist Tester',
    signedAt: '2026-12-14T06:10:00Z',
    sha256: 'ab'.repeat(32),
    verificationUrl: 'https://verify.example.invalid/r/first',
  };
  const signed: ReportDetails = {
    ...readyReport,
    status: 'authorised',
    authorisedAt: firstVersion.signedAt,
    missing: [],
    versions: [firstVersion],
  };
  const reason = 'Haemoglobin was entered for the wrong sample';
  const amending: ReportDetails = {
    ...signed,
    status: 'draft',
    validatedCount: 1,
    readyAt: undefined,
    amendment: { replaces: 1, reason, startedAt: '2026-12-15T04:00:00Z' },
  };

  it('opens a replaced version as a marked copy, and its signed original apart [REQ-REPT-042]', async () => {
    fakeApi({
      ...signedIn(pathologistSession),
      [`GET ${READY}`]: json({
        ...signed,
        versions: [
          { ...firstVersion, status: 'superseded', markedCopy: true },
          { ...firstVersion, id: SECOND_VERSION, number: 2 },
        ],
      }),
    });

    renderApp(`/reports/${readyReport.id}`);

    expect(await screen.findByRole('link', { name: 'Copy marked as not in force' })).toHaveAttribute(
      'href',
      `${READY}/versions/${firstVersion.id}/marked-copy`,
    );
    expect(screen.getByRole('link', { name: 'Signed original' })).toHaveAttribute(
      'href',
      `${READY}/versions/${firstVersion.id}/pdf`,
    );
  });

  it("links a signed version's copy for the lab's pre-printed letterhead, when it has one [REQ-REPT-018]", async () => {
    fakeApi({
      ...signedIn(signatory),
      [`GET ${READY}`]: json({ ...signed, versions: [{ ...firstVersion, letterheadCopy: true }] }),
    });
    renderApp(`/reports/${readyReport.id}`);

    expect(await screen.findByRole('link', { name: 'Open the copy for letterhead' })).toHaveAttribute(
      'href',
      `${READY}/versions/${firstVersion.id}/letterhead-copy`,
    );
    expect(screen.getByRole('link', { name: 'Open the signed PDF' })).toBeInTheDocument();
  });

  it('lets a signatory reopen a signed report with a reason, sending the tests chosen back to the bench [REQ-REPT-015]', async () => {
    const api = fakeApi({
      ...signedIn(signatory),
      [`GET ${READY}`]: json(signed),
      [`POST ${READY}/amendment`]: json(amending),
    });
    const { user } = renderApp(`/reports/${readyReport.id}`);

    await user.click(await screen.findByRole('button', { name: 'Amend the report' }));
    const form = screen.getByRole('form', { name: 'Amend the report' });
    expect(within(form).getByRole('textbox', { name: /Why it is amended/ })).toHaveFocus();
    await user.click(within(form).getByRole('button', { name: 'Reopen to amend' }));
    expect(await within(form).findByText('Enter why the report is amended.')).toBeInTheDocument();
    expect(api.sentTo(`POST ${READY}/amendment`)).toHaveLength(0);

    await user.type(within(form).getByRole('textbox', { name: /Why it is amended/ }), reason);
    await user.click(within(form).getByRole('checkbox', { name: 'Complete blood count' }));
    await user.click(within(form).getByRole('button', { name: 'Reopen to amend' }));

    expect(
      await screen.findByText(/Being amended: it will replace version 1\. Reason: Haemoglobin/),
    ).toBeInTheDocument();
    const [sent] = api.sentTo(`POST ${READY}/amendment`);
    expect(sent?.body).toEqual({ reason, testResultIds: [readyReport.tests[0]?.testResultId] });
    expect(sent?.headers.get('Idempotency-Key')).toMatch(UUID);
    expect(screen.getByText(/Version 1, signed by Dr Pathologist Tester/)).toBeInTheDocument();
  });

  const twoTests: ReportDetails = {
    ...signed,
    tests: [
      ...signed.tests,
      ...signed.tests.slice(0, 1).map((first) => ({
        ...first,
        name: 'Fixture glucose',
        testCode: 'GLU',
        orderItemId: 'c1d2e3f4-a5b6-4c7d-8e9f-0a1b2c3d4e5f',
        testResultId: 'd2e3f4a5-b6c7-4d8e-9f0a-1b2c3d4e5f60',
      })),
    ],
  };

  it('withdraws a test that should never have been reported, but never every one [REQ-REPT-039]', async () => {
    const api = fakeApi({
      ...signedIn(signatory),
      [`GET ${READY}`]: json(twoTests),
      [`POST ${READY}/amendment`]: json(amending),
    });
    const { user } = renderApp(`/reports/${readyReport.id}`);

    await user.click(await screen.findByRole('button', { name: 'Amend the report' }));
    const form = screen.getByRole('form', { name: 'Amend the report' });
    await user.type(within(form).getByRole('textbox', { name: /Why it is amended/ }), reason);
    const withdrawals = within(form).getAllByRole('checkbox', { name: /^Withdraw / });
    for (const each of withdrawals) await user.click(each);
    expect(within(form).getByText(/At least one test must stay/)).toBeInTheDocument();
    await user.click(within(form).getByRole('button', { name: 'Reopen to amend' }));
    expect(api.sentTo(`POST ${READY}/amendment`)).toHaveLength(0);

    for (const each of withdrawals.slice(0, -1)) await user.click(each);
    // A test that leaves the report has nothing to go back to the bench for.
    expect(within(form).getByRole('checkbox', { name: 'Fixture glucose' })).toBeDisabled();
    await user.click(within(form).getByRole('button', { name: 'Reopen to amend' }));

    expect(await screen.findByText(/Being amended/)).toBeInTheDocument();
    expect(api.sentTo(`POST ${READY}/amendment`)[0]?.body).toEqual({
      reason,
      testResultIds: [],
      withdrawnTestResultIds: ['d2e3f4a5-b6c7-4d8e-9f0a-1b2c3d4e5f60'],
    });
  });

  it('calls off an amendment that changed nothing, and says why it cannot otherwise [REQ-REPT-040]', async () => {
    let calls = 0;
    fakeApi({
      ...signedIn(signatory),
      [`GET ${READY}`]: json(amending),
      [`DELETE ${READY}/amendment`]: () => (++calls === 1 ? problem(409, 'REPORTING_AMENDMENT_CHANGED') : json(signed)),
    });
    const { user } = renderApp(`/reports/${readyReport.id}`);

    await user.click(await screen.findByRole('button', { name: 'Call off the amendment' }));
    expect(await screen.findByText(/a test is still at the bench/)).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Call off the amendment' }));

    expect(await screen.findByText('Current')).toBeInTheDocument();
    expect(screen.queryByText(/Being amended/)).toBeNull();
  });

  it('voids a signed report with a reason, and shows its versions as voided [REQ-REPT-038]', async () => {
    const why = 'Signed for a patient of the same name';
    const voided: ReportDetails = {
      ...signed,
      status: 'ready',
      authorisedAt: undefined,
      versions: [{ ...firstVersion, status: 'voided', voidReason: why, voidedAt: '2026-12-15T04:00:00Z' }],
    };
    let report = signed;
    const api = fakeApi({
      ...signedIn(signatory),
      [`GET ${READY}`]: () => json(report),
      [`POST ${READY}/voiding`]: () => {
        report = voided;
        return json(voided);
      },
    });
    const { user } = renderApp(`/reports/${readyReport.id}`);

    await user.click(await screen.findByRole('button', { name: 'Void the report' }));
    const form = screen.getByRole('form', { name: 'Void the report' });
    await user.click(within(form).getByRole('button', { name: 'Void the report' }));
    expect(await within(form).findByText('Enter why the report is voided.')).toBeInTheDocument();
    expect(api.sentTo(`POST ${READY}/voiding`)).toHaveLength(0);

    await user.type(within(form).getByRole('textbox', { name: /Why it is voided/ }), why);
    await user.click(within(form).getByRole('button', { name: 'Void the report' }));

    expect(await screen.findByText(new RegExp(`^Voided on .*: ${why}$`))).toBeInTheDocument();
    expect(screen.getByText('Voided')).toBeInTheDocument();
    // Nothing signed is left to void.
    expect(screen.queryByRole('button', { name: 'Void the report' })).toBeNull();
    const [sent] = api.sentTo(`POST ${READY}/voiding`);
    expect(sent?.body).toEqual({ reason: why });
    expect(sent?.headers.get('Idempotency-Key')).toMatch(UUID);
  });

  it("keeps a signatory's comment, and has it read again after a test is validated [REQ-REPT-045]", async () => {
    const written: ReportDetails = {
      ...readyReport,
      comment: { text: 'Fixture comment', writtenAt: '2026-12-15T04:00:00Z' },
    };
    let report: ReportDetails = readyReport;
    const change = (next: ReportDetails) => () => {
      report = next;
      return json(next);
    };
    const api = fakeApi({
      ...signedIn(signatory),
      [`GET ${READY}`]: () => json(report),
      [`PUT ${READY}/comment`]: () => change(written)(),
      [`DELETE ${READY}/comment`]: change(readyReport),
    });
    const { user } = renderApp(`/reports/${readyReport.id}`);

    await user.click(await screen.findByRole('button', { name: 'Add a comment' }));
    await user.click(screen.getByRole('button', { name: 'Save the comment' }));
    expect(await screen.findByText('Write the comment, or cancel.')).toBeInTheDocument();
    expect(api.sentTo(`PUT ${READY}/comment`)).toHaveLength(0);
    await user.type(screen.getByRole('textbox', { name: /^Comment/ }), ' Fixture comment ');
    await user.click(screen.getByRole('button', { name: 'Save the comment' }));

    expect(await screen.findByText('Fixture comment')).toBeInTheDocument();
    expect(api.sentTo(`PUT ${READY}/comment`)[0]?.body).toEqual({ text: 'Fixture comment' });
    expect(screen.queryByText(/validated after this was written/)).toBeNull();

    await user.click(screen.getByRole('button', { name: 'Change the comment' }));
    await user.click(screen.getByRole('button', { name: 'Remove the comment' }));
    expect(await screen.findByRole('button', { name: 'Add a comment' })).toBeInTheDocument();
    expect(screen.queryByText('Fixture comment')).toBeNull();
  });

  it('warns that a comment may no longer fit the results, and shows it to others without a way to change it', async () => {
    const outdated: ReportDetails = {
      ...readyReport,
      comment: { text: 'Fixture comment', writtenAt: '2026-12-15T04:00:00Z', outdated: true },
    };
    const viewer = {
      ...signatory,
      permissions: signatory.permissions.filter((each) => each !== 'reporting.report.authorise'),
    };
    fakeApi({ ...signedIn(viewer), [`GET ${READY}`]: json(outdated) });
    renderApp(`/reports/${readyReport.id}`);

    expect(await screen.findByText('Fixture comment')).toBeInTheDocument();
    expect(screen.getByText(/validated after this was written/)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Change the comment' })).toBeNull();
  });

  it('lets the bench send a validated test back before signing, with a reason [REQ-REPT-026]', async () => {
    const bench = {
      ...pathologistSession,
      permissions: [...pathologistSession.permissions, 'reporting.report.return-tests'],
    };
    const back = 'Haemoglobin was typed for the wrong sample';
    const returned: ReportDetails = {
      ...draftReport,
      validatedCount: 0,
      tests: draftReport.tests.map((test) => ({ ...test, validated: false })),
    };
    const api = fakeApi({
      ...signedIn(bench),
      [`GET ${DRAFT}`]: json(draftReport),
      [`POST ${DRAFT}/test-returns`]: json(returned),
    });
    const { user } = renderApp(`/reports/${draftReport.id}`);

    await user.click(await screen.findByRole('button', { name: 'Send tests back' }));
    const form = screen.getByRole('form', { name: 'Send tests back to the bench' });
    // Only a validated test can go back.
    expect(within(form).getAllByRole('checkbox')).toHaveLength(1);
    await user.click(within(form).getByRole('button', { name: 'Send back to the bench' }));
    expect(await within(form).findByText('Choose at least one test.')).toBeInTheDocument();
    expect(within(form).getByText('Enter why the tests go back.')).toBeInTheDocument();
    expect(api.sentTo(`POST ${DRAFT}/test-returns`)).toHaveLength(0);

    await user.click(within(form).getByRole('checkbox', { name: 'Complete blood count' }));
    await user.type(within(form).getByRole('textbox', { name: /Why they go back/ }), back);
    await user.click(within(form).getByRole('button', { name: 'Send back to the bench' }));

    // Nothing validated is left, so nothing more can be sent back.
    expect(await screen.findAllByText('Not yet validated')).toHaveLength(2);
    expect(screen.queryByRole('button', { name: 'Send tests back' })).toBeNull();
    const [sent] = api.sentTo(`POST ${DRAFT}/test-returns`);
    expect(sent?.body).toEqual({ reason: back, testResultIds: [draftReport.tests[0]?.testResultId] });
    expect(sent?.headers.get('Idempotency-Key')).toMatch(UUID);
  });

  it("doesn't offer sending tests back without the permission, or once a signed version is in force", async () => {
    fakeApi({ ...signedIn(pathologistSession), [`GET ${DRAFT}`]: json(draftReport) });
    renderApp(`/reports/${draftReport.id}`);

    expect(await screen.findByRole('heading', { name: 'Report for Asha Verma' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Send tests back' })).toBeNull();
  });

  it('shows the version an amendment replaced as superseded, and the amended one with its reason [REQ-REPT-015]', async () => {
    const amended: ReportDetails = {
      ...signed,
      versions: [
        { ...firstVersion, status: 'superseded' },
        {
          ...firstVersion,
          id: '1b2c3d4e-5f60-4a7b-8c9d-0e1f2a3b4c5d',
          number: 2,
          signedAt: '2026-12-15T06:00:00Z',
          verificationUrl: 'https://verify.example.invalid/r/second',
          amendmentReason: reason,
        },
      ],
    };
    fakeApi({ ...signedIn(signatory), [`GET ${READY}`]: json(amended) });
    renderApp(`/reports/${readyReport.id}`);

    expect(await screen.findByText(`Amended: ${reason}`)).toBeInTheDocument();
    expect(screen.getByText('Superseded')).toBeInTheDocument();
    expect(screen.getByText('Current')).toBeInTheDocument();
  });

  it('marks a report being amended in the queue, and offers amending to signatories only', async () => {
    fakeApi({
      ...signedIn(adminSession),
      [`GET ${REPORTS_PATH}`]: json({ items: [{ ...reportSummaryOf(amending), amendment: amending.amendment }] }),
      [`GET ${READY}`]: json(signed),
    });
    const { user } = renderApp('/reports?status=draft');

    expect(await screen.findByText('Amendment')).toBeInTheDocument();
    await user.click(screen.getByRole('link', { name: new RegExp(readyReport.patient.name) }));
    expect(await screen.findByText(/Version 1, signed by/)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Amend the report' })).toBeNull();
  });
});
