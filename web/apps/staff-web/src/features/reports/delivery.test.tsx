import type { PrintJob } from '@labos/api-client/connect';
import type { Delivery, Handover, ReportDeliveries, ReportDetails, ReportPrint } from '@labos/api-client/reporting';
import { screen, waitFor, within } from '@testing-library/react';
import { fakeApi, json, problem } from '../../test/fake-api';
import {
  adminSession,
  BILLS_PATH,
  cbcVisit,
  deskReportPrinter,
  deskSession,
  mainSite,
  pathologistSession,
  PRINT_JOBS_PATH,
  PRINTERS_PATH,
  readyReport,
  REPORTS_PATH,
  signedIn,
  SPECIMENS_PATH,
  VISITS_PATH,
} from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;
const SETTINGS = '/api/v1/reporting/delivery-settings';
const HANDOVERS = '/api/v1/reporting/handovers';
const deliveriesPath = (visitId: string) => `/api/v1/reporting/visits/${visitId}/deliveries`;
const PATIENT_ID = '6071829a-3b4c-4d5e-8f60-718293a4b5c6';

/** The desk and the signatory, who send signed reports to patients (ADR-050). */
const desk = { ...deskSession, permissions: [...deskSession.permissions, 'reporting.report.deliver'] };
const signatory = {
  ...pathologistSession,
  permissions: [...pathologistSession.permissions, 'reporting.report.deliver'],
};
const admin = { ...adminSession, permissions: [...adminSession.permissions, 'reporting.delivery.configure'] };

const signedReport: ReportDetails = {
  ...readyReport,
  status: 'authorised',
  authorisedAt: '2026-12-14T06:10:00Z',
  versions: [
    {
      id: '0a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d',
      number: 1,
      status: 'authorised',
      signedBy: 'Dr Pathologist Tester',
      signedAt: '2026-12-14T06:10:00Z',
      sha256: 'ab'.repeat(32),
      verificationUrl: 'https://verify.example.invalid/r/reference',
    },
  ],
};

const automatic: Delivery = {
  id: '1b2c3d4e-5f60-4718-9a2b-3c4d5e6f7081',
  versionNumber: 1,
  channel: 'whatsapp',
  lastFour: '3210',
  relationship: 'self',
  language: 'hi',
  status: 'sent',
  automatic: true,
  queuedAt: '2026-12-14T06:10:05Z',
  sentAt: '2026-12-14T06:10:09Z',
  expiresAt: '2027-01-13T18:30:00Z',
};

/** An amended version the patient, who agreed to no channel, still has to get (ADR-142). */
const amendedHandover: Handover = {
  id: '2c3d4e5f-6071-4829-ab3c-4d5e6f708192',
  reportId: signedReport.id,
  visitId: signedReport.visitId,
  visitNumber: signedReport.visitNumber,
  patientName: signedReport.patientName,
  patientNumber: signedReport.patientNumber,
  versionNumber: 2,
  signedAt: '2026-12-14T06:10:00Z',
  cause: 'amended',
  waitingFor: 'no-consent',
  openedAt: '2026-12-14T06:10:00Z',
};

const deliveries: ReportDeliveries = {
  reportId: signedReport.id,
  reportStatus: 'authorised',
  sensitive: false,
  mobiles: [
    { index: 0, lastFour: '1234', relationship: 'parent' },
    { index: 1, lastFour: '3210', relationship: 'self' },
  ],
  channels: ['whatsapp', 'sms'],
  language: 'hi',
  handovers: [],
  items: [automatic],
};

describe("a signed report's delivery", () => {
  it('shows where its link has gone, and sends it again by a channel the patient agreed to', async () => {
    const sent: Delivery = {
      ...automatic,
      id: '2c3d4e5f-6071-4829-8a3b-4c5d6e7f8092',
      channel: 'sms',
      language: 'en',
      status: 'queued',
      automatic: false,
      sentBy: 'Pathologist Tester',
    };
    const api = fakeApi({
      ...signedIn(signatory),
      [`GET ${REPORTS_PATH}/${signedReport.id}`]: json(signedReport),
      [`GET ${deliveriesPath(signedReport.visitId)}`]: [
        json(deliveries),
        json({ ...deliveries, items: [automatic, sent] }),
      ],
      [`POST ${deliveriesPath(signedReport.visitId)}`]: json(sent, 201),
    });
    const { user } = renderApp(`/reports/${signedReport.id}`);

    const delivery = await screen.findByRole('region', { name: 'Sending to the patient' });
    expect(
      await within(delivery).findByRole('row', {
        name: /WhatsApp to the number ending 3210 \(Patient's own\) ?Sent ?Not opened.*On its own, once signed/,
      }),
    ).toBeInTheDocument();
    // The patient's own number is chosen first, and the language they read the notice in.
    expect(within(delivery).getByRole('radio', { name: "Number ending 3210 (Patient's own)" })).toBeChecked();
    await user.click(within(delivery).getByRole('radio', { name: 'SMS' }));
    await user.click(within(delivery).getByRole('radio', { name: 'English' }));
    await user.click(within(delivery).getByRole('button', { name: 'Send the link' }));

    expect(
      await within(delivery).findByText("The report's link was sent by SMS to the number ending 3210."),
    ).toBeInTheDocument();
    const [request] = api.sentTo(`POST ${deliveriesPath(signedReport.visitId)}`);
    expect(request?.body).toEqual({ channel: 'sms', mobile: 1, language: 'en' });
    expect(request?.headers.get('Idempotency-Key')).toMatch(UUID);
    expect(
      await within(delivery).findByRole('row', {
        name: /SMS to the number ending 3210 \(Patient's own\) ?Queued.*Pathologist Tester/,
      }),
    ).toBeInTheDocument();
  });

  it('withdraws a link, after asking, and then offers nothing more for it [REQ-REPT-029]', async () => {
    const withdrawn: Delivery = { ...automatic, withdrawnAt: '2026-12-14T07:00:00Z' };
    const withdrawal = `PUT ${deliveriesPath(signedReport.visitId)}/${automatic.id}/withdrawal`;
    const api = fakeApi({
      ...signedIn(signatory),
      [`GET ${REPORTS_PATH}/${signedReport.id}`]: json(signedReport),
      [`GET ${deliveriesPath(signedReport.visitId)}`]: json(deliveries),
      [withdrawal]: json({ ...deliveries, items: [withdrawn] }),
    });
    const { user } = renderApp(`/reports/${signedReport.id}`);
    const delivery = await screen.findByRole('region', { name: 'Sending to the patient' });

    await user.click(await within(delivery).findByRole('button', { name: 'Withdraw link' }));
    expect(api.sentTo(withdrawal)).toHaveLength(0);
    await user.click(within(delivery).getByRole('button', { name: 'Withdraw: the link stops opening' }));

    expect(await within(delivery).findByText(/^Withdrawn .*: the link no longer opens$/)).toBeInTheDocument();
    expect(api.sentTo(withdrawal)).toHaveLength(1);
    expect(within(delivery).queryByRole('button', { name: 'Withdraw link' })).not.toBeInTheDocument();
  });

  it('lists who still has to get a report and why, and records one given on paper [REQ-REPT-030]', async () => {
    const api = fakeApi({
      ...signedIn(desk),
      [`GET ${HANDOVERS}`]: [json({ items: [amendedHandover] }), json({ items: [] })],
      [`POST ${HANDOVERS}/${amendedHandover.id}/record`]: new Response(null, { status: 204 }),
    });
    const { user } = renderApp('/');

    await user.click(await screen.findByRole('link', { name: 'Reports to give' }));
    const row = await screen.findByRole('row', { name: new RegExp(`^${signedReport.patientName} .*Version 2`) });
    expect(within(row).getByText('Amended')).toBeInTheDocument();
    expect(within(row).getByText("The patient hasn't agreed to reports by message.")).toBeInTheDocument();
    expect(within(row).getByRole('link', { name: signedReport.visitNumber })).toHaveAttribute(
      'href',
      `/visits/${signedReport.visitId}`,
    );

    await user.click(within(row).getByRole('button', { name: 'Record as given' }));
    await user.click(within(row).getByRole('radio', { name: 'Told, such as by phone' }));
    await user.click(within(row).getByRole('button', { name: 'Save' }));
    expect(await within(row).findByText('Say whom you told, and how.')).toBeInTheDocument();
    await user.click(within(row).getByRole('radio', { name: 'Given on paper' }));
    await user.click(within(row).getByRole('button', { name: 'Save' }));

    expect(await screen.findByText('Every signed report has reached whoever it is for.')).toBeInTheDocument();
    expect(api.sentTo(`POST ${HANDOVERS}/${amendedHandover.id}/record`)[0]?.body).toEqual({ how: 'handed-over' });
  });

  it('says at the report who is to be told that it was voided [REQ-REPT-030]', async () => {
    const voided: Handover = { ...amendedHandover, versionNumber: 1, cause: 'voided', waitingFor: 'voided' };
    const record = `POST ${HANDOVERS}/${voided.id}/record`;
    const api = fakeApi({
      ...signedIn(signatory),
      [`GET ${REPORTS_PATH}/${signedReport.id}`]: json(signedReport),
      [`GET ${deliveriesPath(signedReport.visitId)}`]: json({
        ...deliveries,
        reportStatus: 'ready',
        handovers: [voided, { ...amendedHandover, id: PATIENT_ID }],
      }),
      [record]: new Response(null, { status: 204 }),
    });
    const { user } = renderApp(`/reports/${signedReport.id}`);

    const delivery = await screen.findByRole('region', { name: 'Sending to the patient' });
    expect(await within(delivery).findByText(/Tell them not to use this report/)).toBeInTheDocument();
    expect(within(delivery).queryByText('Amended')).toBeNull();
    await user.click(within(delivery).getByRole('button', { name: 'Record as told' }));
    await user.type(within(delivery).getByRole('textbox', { name: /Whom did you tell, and how/ }), 'Told by phone');
    await user.click(within(delivery).getByRole('button', { name: 'Save' }));
    await waitFor(() => {
      expect(api.sentTo(record)[0]?.body).toEqual({ how: 'told', note: 'Told by phone' });
    });
  });

  it('says why nothing can be sent: no consent to either channel, or a sensitive test', async () => {
    fakeApi({
      ...signedIn(signatory),
      [`GET ${REPORTS_PATH}/${signedReport.id}`]: json(signedReport),
      [`GET ${deliveriesPath(signedReport.visitId)}`]: json({
        ...deliveries,
        channels: [],
        sensitive: true,
        items: [],
      }),
    });
    renderApp(`/reports/${signedReport.id}`);

    const delivery = await screen.findByRole('region', { name: 'Sending to the patient' });
    expect(await within(delivery).findByText(/A test of this visit is sensitive/)).toBeInTheDocument();
    expect(within(delivery).getByText("The report's link hasn't been sent yet.")).toBeInTheDocument();
    expect(within(delivery).getByText(/hasn't agreed to receive reports by WhatsApp or SMS/)).toBeInTheDocument();
    expect(within(delivery).queryByRole('button', { name: 'Send the link' })).toBeNull();
  });

  it("adds the patient's email address, then sends the link by email [REQ-REPT-023]", async () => {
    const byEmail: Delivery = {
      ...automatic,
      id: '5f607182-93a4-4b52-8d6e-7f8091a2b3c5',
      channel: 'email',
      lastFour: undefined,
      email: 'i•••@example.com',
      status: 'queued',
      automatic: false,
      sentBy: 'Pathologist Tester',
    };
    const withEmail = { ...deliveries, patientId: PATIENT_ID, channels: ['whatsapp', 'email'] as const };
    const api = fakeApi({
      ...signedIn({ ...signatory, permissions: [...signatory.permissions, 'identity.patient.register'] }),
      [`GET ${REPORTS_PATH}/${signedReport.id}`]: json(signedReport),
      [`GET ${deliveriesPath(signedReport.visitId)}`]: [
        json({ ...withEmail, channels: [...withEmail.channels] }),
        json({ ...withEmail, channels: [...withEmail.channels], email: 'i•••@example.com' }),
        json({
          ...withEmail,
          channels: [...withEmail.channels],
          email: 'i•••@example.com',
          items: [automatic, byEmail],
        }),
      ],
      [`PUT /api/v1/identity/patients/${PATIENT_ID}/email`]: json({ id: PATIENT_ID }),
      [`POST ${deliveriesPath(signedReport.visitId)}`]: json(byEmail, 201),
    });
    const { user } = renderApp(`/reports/${signedReport.id}`);

    const delivery = await screen.findByRole('region', { name: 'Sending to the patient' });
    await user.click(await within(delivery).findByRole('radio', { name: 'Email' }));
    expect(within(delivery).queryByRole('radiogroup', { name: 'To' })).toBeNull();
    expect(within(delivery).getByRole('button', { name: 'Send the link' })).toBeDisabled();
    await user.type(within(delivery).getByRole('textbox', { name: /Patient's email address/ }), 'not an address');
    await user.click(within(delivery).getByRole('button', { name: 'Save the address' }));
    expect(await within(delivery).findByText('Enter one email address, such as name@example.com.')).toBeInTheDocument();
    const address = within(delivery).getByRole('textbox', { name: /Patient's email address/ });
    await user.clear(address);
    await user.type(address, 'invented.patient@example.com');
    await user.click(within(delivery).getByRole('button', { name: 'Save the address' }));
    expect(api.sentTo(`PUT /api/v1/identity/patients/${PATIENT_ID}/email`)[0]?.body).toEqual({
      email: 'invented.patient@example.com',
    });

    expect(
      await within(delivery).findByText("It goes to the patient's own address, i•••@example.com."),
    ).toBeInTheDocument();
    await user.click(within(delivery).getByRole('button', { name: 'Send the link' }));
    expect(
      await within(delivery).findByText("The report's link was sent by email to i•••@example.com."),
    ).toBeInTheDocument();
    expect(api.sentTo(`POST ${deliveriesPath(signedReport.visitId)}`)[0]?.body).toEqual({
      channel: 'email',
      language: 'hi',
    });
    expect(
      await within(delivery).findByRole('row', { name: /Email to i•••@example\.com ?Queued.*Pathologist Tester/ }),
    ).toBeInTheDocument();
  });

  it("says a report held for dues isn't sent until the bill is paid [REQ-REPT-014]", async () => {
    fakeApi({
      ...signedIn(signatory),
      [`GET ${REPORTS_PATH}/${signedReport.id}`]: json(signedReport),
      [`GET ${deliveriesPath(signedReport.visitId)}`]: json({
        ...deliveries,
        items: [],
        heldFor: 'dues',
        heldForDuesPaise: 45_000,
      }),
    });
    renderApp(`/reports/${signedReport.id}`);

    const delivery = await screen.findByRole('region', { name: 'Sending to the patient' });
    expect(await within(delivery).findByText(/₹450 is due on this visit/)).toBeInTheDocument();
    expect(within(delivery).queryByRole('button', { name: 'Send the link' })).toBeNull();
  });

  it('says a report of a visit not billed yet is held until it is billed and paid [REQ-REPT-014]', async () => {
    fakeApi({
      ...signedIn(signatory),
      [`GET ${REPORTS_PATH}/${signedReport.id}`]: json(signedReport),
      [`GET ${deliveriesPath(signedReport.visitId)}`]: json({ ...deliveries, items: [], heldFor: 'not-billed' }),
    });
    renderApp(`/reports/${signedReport.id}`);

    const delivery = await screen.findByRole('region', { name: 'Sending to the patient' });
    expect(await within(delivery).findByText(/this visit has no bill yet/)).toBeInTheDocument();
    expect(within(delivery).queryByRole('button', { name: 'Send the link' })).toBeNull();
  });

  it("shows the server's reason when it refuses, such as consent withdrawn since the page loaded", async () => {
    fakeApi({
      ...signedIn(signatory),
      [`GET ${REPORTS_PATH}/${signedReport.id}`]: json(signedReport),
      [`GET ${deliveriesPath(signedReport.visitId)}`]: json(deliveries),
      [`POST ${deliveriesPath(signedReport.visitId)}`]: problem(422, 'REPORTING_NO_CHANNEL_CONSENT'),
    });
    const { user } = renderApp(`/reports/${signedReport.id}`);

    const delivery = await screen.findByRole('region', { name: 'Sending to the patient' });
    await user.click(await within(delivery).findByRole('button', { name: 'Send the link' }));
    expect(
      await within(delivery).findByText(/The patient hasn't agreed to receive reports this way/),
    ).toBeInTheDocument();
  });
});

describe("the visit's report, for the desk", () => {
  const visitReplies = {
    [`GET ${VISITS_PATH}/${cbcVisit.id}`]: json(cbcVisit),
    [`GET ${BILLS_PATH}`]: json({ items: [] }),
    [`GET ${SPECIMENS_PATH}`]: json({ items: [] }),
  };

  it('shows where the signed report went, on the visit page', async () => {
    fakeApi({
      ...signedIn(desk),
      ...visitReplies,
      [`GET ${deliveriesPath(cbcVisit.id)}`]: json(deliveries),
    });
    renderApp(`/visits/${cbcVisit.id}`);

    const report = await screen.findByRole('region', { name: 'Report' });
    expect(await within(report).findByRole('row', { name: /WhatsApp to the number ending 3210/ })).toBeInTheDocument();
    expect(within(report).getByRole('button', { name: 'Send the link' })).toBeEnabled();
    // The desk sends reports but doesn't read them: the link to the report is for those who may.
    expect(within(report).queryByRole('link', { name: 'Open the report' })).toBeNull();
  });

  it('links the visit to its report for staff who may see reports [REQ-REPT-031]', async () => {
    fakeApi({
      ...signedIn({ ...desk, permissions: [...desk.permissions, 'reporting.report.view'] }),
      ...visitReplies,
      [`GET ${deliveriesPath(cbcVisit.id)}`]: json(deliveries),
    });
    renderApp(`/visits/${cbcVisit.id}`);

    const report = await screen.findByRole('region', { name: 'Report' });
    expect(await within(report).findByRole('link', { name: 'Open the report' })).toHaveAttribute(
      'href',
      `/reports/${signedReport.id}`,
    );
  });

  it("gives the referring doctor's number, then sends the doctor a copy [REQ-REPT-022]", async () => {
    const referrer = {
      practitionerId: '3d4e5f60-7182-4930-9b4c-5d6e7f8091a3',
      name: 'Ravi Mehta',
      qualification: 'MBBS',
    };
    const toDoctor: Delivery = {
      ...automatic,
      id: '4e5f6071-8293-4a41-8c5d-6e7f8091a2b4',
      channel: 'sms',
      lastFour: '9988',
      relationship: 'referring-doctor',
      status: 'queued',
      automatic: false,
      sentBy: 'Desk Tester',
    };
    const api = fakeApi({
      ...signedIn({ ...desk, permissions: [...desk.permissions, 'identity.practitioner.register'] }),
      ...visitReplies,
      [`GET ${deliveriesPath(cbcVisit.id)}`]: [
        json({ ...deliveries, referrer }),
        json({ ...deliveries, referrer: { ...referrer, lastFour: '9988' } }),
        json({ ...deliveries, referrer: { ...referrer, lastFour: '9988' }, items: [automatic, toDoctor] }),
      ],
      [`PUT /api/v1/identity/practitioners/${referrer.practitionerId}/mobile`]: json({
        id: referrer.practitionerId,
        fullName: referrer.name,
        registerKind: 'medical',
        registerState: 'IN-HR',
        registrationNumber: 'HR/1234',
        mobile: '9876549988',
      }),
      [`POST /api/v1/reporting/visits/${cbcVisit.id}/doctor-deliveries`]: json(toDoctor, 201),
    });
    const { user } = renderApp(`/visits/${cbcVisit.id}`);

    const copy = await screen.findByRole('region', { name: 'Copy for Ravi Mehta, MBBS' });
    await user.type(within(copy).getByRole('textbox', { name: /Doctor's mobile number/ }), '12345');
    await user.click(within(copy).getByRole('button', { name: 'Save the number' }));
    expect(await within(copy).findByText('Enter ten digits, starting with 6, 7, 8 or 9.')).toBeInTheDocument();
    const mobile = within(copy).getByRole('textbox', { name: /Doctor's mobile number/ });
    await user.clear(mobile);
    await user.type(mobile, '98765 49988');
    await user.click(within(copy).getByRole('button', { name: 'Save the number' }));
    expect(api.sentTo(`PUT /api/v1/identity/practitioners/${referrer.practitionerId}/mobile`)[0]?.body).toEqual({
      mobile: '9876549988',
    });

    await user.click(await within(copy).findByRole('radio', { name: 'SMS' }));
    await user.click(within(copy).getByRole('button', { name: 'Send to the doctor' }));
    expect(await within(copy).findByText("Sent to the doctor's number ending 9988.")).toBeInTheDocument();
    const [request] = api.sentTo(`POST /api/v1/reporting/visits/${cbcVisit.id}/doctor-deliveries`);
    expect(request?.body).toEqual({ channel: 'sms', language: 'hi' });
    expect(request?.headers.get('Idempotency-Key')).toMatch(UUID);
    const report = screen.getByRole('region', { name: 'Report' });
    expect(
      await within(report).findByRole('row', { name: /SMS to the number ending 9988 \(Referring doctor\)/ }),
    ).toBeInTheDocument();
  });

  it("says a sensitive test's report isn't sent to the doctor [REQ-REPT-022]", async () => {
    fakeApi({
      ...signedIn(desk),
      ...visitReplies,
      [`GET ${deliveriesPath(cbcVisit.id)}`]: json({
        ...deliveries,
        sensitive: true,
        referrer: { practitionerId: '3d4e5f60-7182-4930-9b4c-5d6e7f8091a3', name: 'Ravi Mehta', lastFour: '9988' },
      }),
    });
    renderApp(`/visits/${cbcVisit.id}`);

    const copy = await screen.findByRole('region', { name: 'Copy for Ravi Mehta' });
    expect(
      within(copy).getByText("A report with a sensitive test isn't sent to the doctor. The patient shares it."),
    ).toBeInTheDocument();
    expect(within(copy).queryByRole('button', { name: 'Send to the doctor' })).toBeNull();
  });

  it('prints the signed report on a report printer at its site, on plain paper or letterhead [REQ-REPT-024]', async () => {
    const printed: ReportPrint = {
      printJobId: '5f607182-93a4-4b52-9d6e-7f8091a2b3c5',
      printer: { id: deskReportPrinter.id, name: deskReportPrinter.name },
      versionNumber: 1,
    };
    const job = (status: PrintJob['status']): PrintJob => ({
      id: printed.printJobId,
      printer: printed.printer,
      status,
      createdAt: '2026-12-14T06:20:00Z',
    });
    const api = fakeApi({
      ...signedIn(desk),
      ...visitReplies,
      [`GET ${deliveriesPath(cbcVisit.id)}`]: json({ ...deliveries, siteId: mainSite.id, letterhead: true }),
      [`GET ${PRINTERS_PATH}`]: json({ items: [deskReportPrinter] }),
      [`POST /api/v1/reporting/visits/${cbcVisit.id}/report-prints`]: json(printed, 201),
      [`GET ${PRINT_JOBS_PATH}/${printed.printJobId}`]: [json(job('waiting')), json(job('printed'))],
    });
    const { user } = renderApp(`/visits/${cbcVisit.id}`);

    const print = await screen.findByRole('region', { name: 'Print' });
    expect(await within(print).findByRole('combobox', { name: 'Report printer' })).toHaveValue(deskReportPrinter.id);
    const [asked] = api.sentTo(`GET ${PRINTERS_PATH}`);
    expect(asked?.query.get('siteId')).toBe(mainSite.id);
    expect(asked?.query.get('kind')).toBe('report');
    expect(within(print).getByRole('radio', { name: "The lab's letterhead" })).toBeChecked();
    await user.selectOptions(within(print).getByRole('combobox', { name: 'Copies' }), '2');
    await user.click(within(print).getByRole('radio', { name: 'Plain paper, as signed' }));
    await user.click(within(print).getByRole('button', { name: 'Print' }));

    expect(
      await within(print).findByText('Version 1 printed on Reception laser.', {}, { timeout: 3_000 }),
    ).toBeInTheDocument();
    const [request] = api.sentTo(`POST /api/v1/reporting/visits/${cbcVisit.id}/report-prints`);
    expect(request?.body).toEqual({ printerId: deskReportPrinter.id, copies: 2, stationery: 'plain' });
    expect(request?.headers.get('Idempotency-Key')).toMatch(UUID);
  });

  it("says a sensitive test's report prints only for staff who may see sensitive results [REQ-REPT-024]", async () => {
    const api = fakeApi({
      ...signedIn(desk),
      ...visitReplies,
      [`GET ${deliveriesPath(cbcVisit.id)}`]: json({ ...deliveries, sensitive: true, siteId: mainSite.id }),
    });
    renderApp(`/visits/${cbcVisit.id}`);

    const print = await screen.findByRole('region', { name: 'Print' });
    expect(
      within(print).getByText('This report has a sensitive test: only staff who may see sensitive results print it.'),
    ).toBeInTheDocument();
    expect(api.sentTo(`GET ${PRINTERS_PATH}`)).toHaveLength(0);
  });

  it('says nothing is sent while a signatory amends the report [REQ-REPT-015]', async () => {
    fakeApi({
      ...signedIn(desk),
      ...visitReplies,
      [`GET ${deliveriesPath(cbcVisit.id)}`]: json({ ...deliveries, reportStatus: 'draft', beingAmended: true }),
    });
    renderApp(`/visits/${cbcVisit.id}`);

    const report = await screen.findByRole('region', { name: 'Report' });
    expect(await within(report).findByText(/A signatory is amending the report/)).toBeInTheDocument();
    expect(within(report).queryByRole('button', { name: 'Send the link' })).toBeNull();
  });

  it("says the visit has no report yet, or that it isn't signed", async () => {
    fakeApi({
      ...signedIn(desk),
      ...visitReplies,
      [`GET ${deliveriesPath(cbcVisit.id)}`]: json({
        sensitive: false,
        mobiles: [],
        channels: [],
        language: 'en',
        items: [],
      }),
    });
    const { unmount } = renderApp(`/visits/${cbcVisit.id}`);
    expect(
      await within(await screen.findByRole('region', { name: 'Report' })).findByText(/The visit has no report yet/),
    ).toBeInTheDocument();
    unmount();

    fakeApi({
      ...signedIn(desk),
      ...visitReplies,
      [`GET ${deliveriesPath(cbcVisit.id)}`]: json({ ...deliveries, reportStatus: 'ready', items: [] }),
    });
    renderApp(`/visits/${cbcVisit.id}`);
    const report = await screen.findByRole('region', { name: 'Report' });
    expect(await within(report).findByText(/The report isn't signed yet/)).toBeInTheDocument();
    expect(within(report).queryByRole('button', { name: 'Send the link' })).toBeNull();
  });

  it("isn't on the visit page without the permission to send reports", async () => {
    const api = fakeApi({ ...signedIn(deskSession), ...visitReplies });
    renderApp(`/visits/${cbcVisit.id}`);

    expect(await screen.findByRole('heading', { name: `Visit ${cbcVisit.number}` })).toBeInTheDocument();
    expect(screen.queryByRole('region', { name: 'Report' })).toBeNull();
    expect(api.sentTo(`GET ${deliveriesPath(cbcVisit.id)}`)).toHaveLength(0);
  });
});

describe('the delivery settings', () => {
  it('let the lab admin stop reports going out on their own, and set how long links open', async () => {
    const api = fakeApi({
      ...signedIn(admin),
      [`GET ${SETTINGS}`]: json({ automatic: true, linkDays: 30, version: 0 }),
      [`PUT ${SETTINGS}`]: json({ automatic: false, linkDays: 7, version: 1 }),
    });
    const { user } = renderApp('/');

    await user.click(await screen.findByRole('link', { name: 'Report delivery' }));
    expect(await screen.findByRole('radio', { name: 'On its own' })).toBeChecked();
    const days = screen.getByRole('textbox', { name: 'Days a link opens for' });
    await user.clear(days);
    await user.type(days, '91');
    await user.click(screen.getByRole('button', { name: 'Save' }));
    expect(await screen.findByText('Enter a number of days from 1 to 90.')).toBeInTheDocument();
    expect(api.sentTo(`PUT ${SETTINGS}`)).toHaveLength(0);

    await user.click(screen.getByRole('radio', { name: 'Only when the desk sends it' }));
    await user.clear(days);
    await user.type(days, '7');
    await user.click(screen.getByRole('button', { name: 'Save' }));

    expect(await screen.findByText('The delivery settings are saved.')).toBeInTheDocument();
    const [sent] = api.sentTo(`PUT ${SETTINGS}`);
    expect(sent?.body).toEqual({
      automatic: false,
      linkDays: 7,
      holdForDues: false,
      resultsOnPage: false,
    });
    expect(sent?.headers.get('If-Match')).toBe('"0"');
  });

  it('let the lab admin set quiet hours for routine reports [REQ-REPT-043]', async () => {
    const api = fakeApi({
      ...signedIn(admin),
      [`GET ${SETTINGS}`]: json({ automatic: true, linkDays: 30, version: 0 }),
      [`PUT ${SETTINGS}`]: json({
        automatic: true,
        linkDays: 30,
        version: 1,
        quietHours: { from: '22:00', until: '08:00' },
      }),
    });
    const { user } = renderApp('/report-delivery');

    await user.click(await screen.findByRole('radio', { name: 'Wait until morning' }));
    const until = screen.getByLabelText(/^Until/);
    await user.clear(until);
    await user.type(until, '22:00');
    await user.click(screen.getByRole('button', { name: 'Save' }));
    expect(await screen.findByText('Give two different times.')).toBeVisible();
    expect(api.sentTo(`PUT ${SETTINGS}`)).toHaveLength(0);

    await user.clear(until);
    await user.type(until, '08:00');
    await user.click(screen.getByRole('button', { name: 'Save' }));

    expect(await screen.findByText('The delivery settings are saved.')).toBeVisible();
    expect(api.sentTo(`PUT ${SETTINGS}`)[0]?.body).toMatchObject({ quietHours: { from: '22:00', until: '08:00' } });
  });

  it('let the lab admin hold reports while their bills are due [REQ-REPT-014]', async () => {
    const api = fakeApi({
      ...signedIn(admin),
      [`GET ${SETTINGS}`]: json({ automatic: true, linkDays: 30, version: 2 }),
      [`PUT ${SETTINGS}`]: json({ automatic: true, linkDays: 30, holdForDues: true, version: 3 }),
    });
    const { user } = renderApp('/report-delivery');

    const hold = await screen.findByRole('radiogroup', { name: 'Hold a report while its bill is due' });
    expect(within(hold).getByRole('radio', { name: "Don't hold" })).toBeChecked();
    expect(screen.getByText(/A report with a critical value is never held/)).toBeInTheDocument();
    await user.click(within(hold).getByRole('radio', { name: 'Hold until paid' }));
    await user.click(screen.getByRole('button', { name: 'Save' }));

    expect(await screen.findByText('The delivery settings are saved.')).toBeInTheDocument();
    expect(api.sentTo(`PUT ${SETTINGS}`)[0]?.body).toEqual({
      automatic: true,
      linkDays: 30,
      holdForDues: true,
      resultsOnPage: false,
    });
  });

  it('let the lab admin show results on the page a link opens [REQ-REPT-046]', async () => {
    const api = fakeApi({
      ...signedIn(admin),
      [`GET ${SETTINGS}`]: json({ automatic: true, linkDays: 30, version: 0 }),
      [`PUT ${SETTINGS}`]: json({ automatic: true, linkDays: 30, resultsOnPage: true, version: 1 }),
    });
    const { user } = renderApp('/report-delivery');

    const results = await screen.findByRole('radiogroup', { name: 'What a link shows' });
    expect(within(results).getByRole('radio', { name: 'The PDF only' })).toBeChecked();
    await user.click(within(results).getByRole('radio', { name: 'The PDF, and the results on the page' }));
    await user.click(screen.getByRole('button', { name: 'Save' }));

    expect(await screen.findByText('The delivery settings are saved.')).toBeInTheDocument();
    expect(api.sentTo(`PUT ${SETTINGS}`)[0]?.body).toMatchObject({ resultsOnPage: true });
  });

  it("aren't in the navigation of anyone but the lab admin", async () => {
    fakeApi(signedIn(signatory));
    renderApp('/');

    expect(await screen.findByRole('link', { name: 'Reports' })).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Report delivery' })).toBeNull();
  });
});
