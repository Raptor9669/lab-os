import type { ReportDetails } from '@labos/api-client/reporting';
import { screen, within } from '@testing-library/react';
import { fakeApi, json, problem } from '../../test/fake-api';
import {
  adminSession,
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
    expect(within(cbc).getByRole('row', { name: 'Total leucocyte count 7.50 10*3/uL 4.00–11.00' })).toBeInTheDocument();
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
