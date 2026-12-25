import { screen, within } from '@testing-library/react';
import { fakeApi, json, problem } from '../../test/fake-api';
import {
  adminSession,
  analyzerDetails,
  ANALYZER_MAPPINGS_PATH,
  ANALYZERS_PATH,
  cbcTest,
  deskPc,
  deskSession,
  DEVICES_PATH,
  haematologyAnalyzer,
  hgbMapping,
  pathologistSession,
  signedIn,
  technologistSession,
  testSummaryOf,
  TESTS_PATH,
  UNMATCHED_PATH,
  unmatchedHgb,
} from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;
const ANALYZER = `${ANALYZERS_PATH}/${haematologyAnalyzer.id}`;
const cbc = { ...cbcTest(), id: hgbMapping.testId };

/** The analyzer screen's replies, with [details] as the analyzer and its codes. */
function analyzerReplies(details = analyzerDetails()) {
  return {
    [`GET ${ANALYZER}`]: json(details),
    [`GET ${TESTS_PATH}`]: json({ items: [testSummaryOf(cbc)] }),
    [`GET ${ANALYZER}/messages`]: json({ items: [] }),
  };
}

describe('analyzers', () => {
  it("are in the lab admin's navigation, and a new one is added to a PC and opened", async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${ANALYZERS_PATH}`]: json({ items: [] }),
      [`GET ${DEVICES_PATH}`]: json({ items: [deskPc] }),
      [`POST ${ANALYZERS_PATH}`]: json(haematologyAnalyzer, 201),
      ...analyzerReplies(analyzerDetails(haematologyAnalyzer, [])),
    });
    const { user } = renderApp('/');

    await user.click(await screen.findByRole('link', { name: 'Analyzers' }));
    expect(await screen.findByText('No analyzers yet.')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Add an analyzer' }));
    const form = within(screen.getByRole('form', { name: 'Add an analyzer' }));
    expect(form.getByRole('textbox', { name: 'Name at the lab' })).toHaveFocus();
    await user.click(form.getByRole('button', { name: 'Add the analyzer' }));
    expect(form.getByText('Enter a name.')).toBeInTheDocument();
    expect(form.getByText('Choose the PC.')).toBeInTheDocument();
    expect(api.sentTo(`POST ${ANALYZERS_PATH}`)).toHaveLength(0);

    await user.type(form.getByRole('textbox', { name: 'Name at the lab' }), 'Haematology 1');
    await user.type(form.getByRole('textbox', { name: 'Make' }), 'Synthetic');
    await user.type(form.getByRole('textbox', { name: 'Model' }), 'H-100');
    await user.selectOptions(
      form.getByRole('combobox', { name: 'Lab Connect PC' }),
      'Front desk PC, Demo Diagnostics, Main Road',
    );
    const address = form.getByRole('textbox', { name: "The analyzer's address" });
    await user.type(form.getByRole('textbox', { name: 'Port' }), '5000');
    for (const impossible of ['999.1.1.1', '192.168.1', '192.168.1.60.']) {
      await user.clear(address);
      await user.type(address, impossible);
      await user.click(form.getByRole('button', { name: 'Add the analyzer' }));
      expect(address).toBeInvalid();
    }
    expect(api.sentTo(`POST ${ANALYZERS_PATH}`)).toHaveLength(0);
    await user.clear(address);
    await user.type(address, '192.168.1.60');
    await user.click(form.getByRole('button', { name: 'Add the analyzer' }));

    expect(await screen.findByRole('heading', { name: 'Haematology 1', level: 1 })).toBeInTheDocument();
    expect(
      screen.getByText(/^In validation: what it sends is kept, and its results are held from patients/),
    ).toBeInTheDocument();
    const sent = api.sentTo(`POST ${ANALYZERS_PATH}`);
    expect(sent[0]?.body).toEqual({
      name: 'Haematology 1',
      make: 'Synthetic',
      model: 'H-100',
      deviceId: deskPc.id,
      link: { mode: 'connect', host: '192.168.1.60', port: 5000 },
      dialect: 'lis02-a2',
    });
    expect(sent[0]?.headers.get('Idempotency-Key')).toMatch(UUID);
  });

  it('[REQ-INST-014] [REQ-INST-015] sets up an analyzer on a serial port that speaks HL7', async () => {
    const serial = {
      port: 'COM3',
      baudRate: 19200,
      dataBits: 8,
      parity: 'even' as const,
      stopBits: 1,
      flowControl: 'none' as const,
    };
    const onSerial = {
      ...haematologyAnalyzer,
      link: { mode: 'serial' as const, serial },
      dialect: 'hl7-v2-obr' as const,
    };
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${ANALYZERS_PATH}`]: json({ items: [] }),
      [`GET ${DEVICES_PATH}`]: json({ items: [deskPc] }),
      [`POST ${ANALYZERS_PATH}`]: json(onSerial, 201),
      ...analyzerReplies(analyzerDetails(onSerial, [])),
    });
    const { user } = renderApp('/analyzers');

    await user.click(await screen.findByRole('button', { name: 'Add an analyzer' }));
    const form = within(screen.getByRole('form', { name: 'Add an analyzer' }));
    await user.type(form.getByRole('textbox', { name: 'Name at the lab' }), 'Haematology 1');
    await user.type(form.getByRole('textbox', { name: 'Make' }), 'Synthetic');
    await user.type(form.getByRole('textbox', { name: 'Model' }), 'H-100');
    await user.selectOptions(form.getByRole('combobox', { name: 'Lab Connect PC' }), deskPc.id);
    await user.click(form.getByRole('radio', { name: "The analyzer is on the PC's serial port" }));
    expect(form.queryByRole('textbox', { name: "The analyzer's address" })).not.toBeInTheDocument();
    await user.click(form.getByRole('button', { name: 'Add the analyzer' }));
    expect(form.getByText('Enter a port such as COM3 or /dev/ttyUSB0.')).toBeInTheDocument();

    await user.type(form.getByRole('textbox', { name: 'Serial port' }), 'COM3');
    await user.selectOptions(form.getByRole('combobox', { name: 'Baud rate' }), '19200');
    await user.selectOptions(form.getByRole('combobox', { name: 'Parity' }), 'Even');
    await user.selectOptions(form.getByRole('combobox', { name: 'It speaks' }), 'HL7 v2, sample ID in OBR-3');
    expect(form.getByText(/Lab Connect can't tell it which tests to run/)).toBeInTheDocument();
    await user.click(form.getByRole('button', { name: 'Add the analyzer' }));

    expect(await screen.findByText('Serial port COM3, 19200 baud')).toBeInTheDocument();
    expect(screen.getByText('HL7 v2, sample ID in OBR-3')).toBeInTheDocument();
    expect(api.sentTo(`POST ${ANALYZERS_PATH}`)[0]?.body).toMatchObject({
      link: { mode: 'serial', serial },
      dialect: 'hl7-v2-obr',
    });
  });

  it('[REQ-INST-017] sets up an analyzer that asks for its tests, with the port it takes them on', async () => {
    const link = { mode: 'listen' as const, host: '192.168.1.60', port: 5000, ordersPort: 6000 };
    const asks = { ...haematologyAnalyzer, link, dialect: 'ihe-law' as const };
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${ANALYZERS_PATH}`]: json({ items: [] }),
      [`GET ${DEVICES_PATH}`]: json({ items: [deskPc] }),
      [`POST ${ANALYZERS_PATH}`]: json(asks, 201),
      ...analyzerReplies(analyzerDetails(asks, [])),
    });
    const { user } = renderApp('/analyzers');

    await user.click(await screen.findByRole('button', { name: 'Add an analyzer' }));
    const form = within(screen.getByRole('form', { name: 'Add an analyzer' }));
    await user.type(form.getByRole('textbox', { name: 'Name at the lab' }), 'Haematology 1');
    await user.type(form.getByRole('textbox', { name: 'Make' }), 'Synthetic');
    await user.type(form.getByRole('textbox', { name: 'Model' }), 'H-100');
    await user.selectOptions(form.getByRole('combobox', { name: 'Lab Connect PC' }), deskPc.id);
    await user.type(form.getByRole('textbox', { name: "The analyzer's address" }), '192.168.1.60');
    await user.type(form.getByRole('textbox', { name: 'Port' }), '5000');
    expect(form.queryByRole('textbox', { name: 'Port for its tests' })).not.toBeInTheDocument();
    await user.selectOptions(form.getByRole('combobox', { name: 'It speaks' }), 'HL7 v2.5.1, IHE LAW profile');
    await user.click(form.getByRole('button', { name: 'Add the analyzer' }));
    expect(form.getByText('An analyzer of the LAW profile connects to the PC. Choose that.')).toBeInTheDocument();
    expect(form.getByText('Enter a port from 1 to 65535.')).toBeInTheDocument();

    await user.click(form.getByRole('radio', { name: 'The analyzer connects to the PC' }));
    await user.type(form.getByRole('textbox', { name: 'Port for its tests' }), '6000');
    await user.click(form.getByRole('button', { name: 'Add the analyzer' }));

    expect(await screen.findByText('Port for its tests')).toBeInTheDocument();
    expect(api.sentTo(`POST ${ANALYZERS_PATH}`)[0]?.body).toMatchObject({ link, dialect: 'ihe-law' });
  });

  it("drafts a code for a test's parameter, for the signatory to approve", async () => {
    const drafted = { ...hgbMapping, id: '9f16c7d8-e9f0-4a1b-8c2d-d3e4f5a6b7c8', code: 'WBC', parameterCode: 'TLC' };
    const api = fakeApi({
      ...signedIn(adminSession),
      ...analyzerReplies(),
      [`GET ${TESTS_PATH}/${cbc.id}`]: json(cbc),
      [`POST ${ANALYZER}/test-mappings`]: json(drafted, 201),
    });
    const { user } = renderApp(`/analyzers/${haematologyAnalyzer.id}`);

    const codes = within(await screen.findByRole('region', { name: 'Test codes' }));
    expect(
      await codes.findByRole('row', { name: /^HGB Complete blood count \(CBC\) HB Draft Retire$/ }),
    ).toBeInTheDocument();
    expect(codes.queryByRole('button', { name: 'Approve code HGB' })).not.toBeInTheDocument();

    await user.click(codes.getByRole('button', { name: 'Add a test code' }));
    const form = within(codes.getByRole('form', { name: 'Add a test code to Haematology 1' }));
    await user.type(form.getByRole('textbox', { name: "Analyzer's code" }), 'W|BC');
    await user.click(form.getByRole('button', { name: 'Draft the code' }));
    expect(form.getByText('Enter the code, without | \\ ^ or &.')).toBeInTheDocument();

    await user.clear(form.getByRole('textbox', { name: "Analyzer's code" }));
    await user.type(form.getByRole('textbox', { name: "Analyzer's code" }), 'WBC');
    await user.selectOptions(form.getByRole('combobox', { name: 'Test' }), 'Complete blood count (CBC)');
    await user.selectOptions(await form.findByRole('combobox', { name: 'Parameter' }), 'Haemoglobin (HB)');
    // Nobody has said yet that the analyzer reports in the parameter's unit when it sends none.
    const vouched = form.getByRole('checkbox', { name: /sends no unit with this code, and is set to report in g\/dL/ });
    expect(vouched).not.toBeChecked();
    await user.click(vouched);
    await user.type(form.getByRole('textbox', { name: 'Other ways the analyzer writes g/dL' }), 'gm/dl, g%, ');
    await user.click(form.getByRole('button', { name: 'Draft the code' }));

    expect(await codes.findByText('Code WBC drafted. A signatory approves it.')).toBeInTheDocument();
    const sent = api.sentTo(`POST ${ANALYZER}/test-mappings`);
    expect(sent[0]?.body).toEqual({
      code: 'WBC',
      testId: cbc.id,
      parameterCode: 'HB',
      unitWhenNone: 'g/dL',
      unitSpellings: ['gm/dl', 'g%'],
    });
    expect(sent[0]?.headers.get('Idempotency-Key')).toMatch(UUID);
  });

  it('lets the signatory approve a code and the interface validation, with its evidence', async () => {
    const live = { ...haematologyAnalyzer, status: 'live' as const, version: 2, liveSince: '2026-12-15T06:00:00Z' };
    const api = fakeApi({
      ...signedIn(pathologistSession),
      ...analyzerReplies(),
      [`PUT ${ANALYZER_MAPPINGS_PATH}/${hgbMapping.id}/approval`]: json({
        ...hgbMapping,
        status: 'approved',
        version: 2,
      }),
      [`PUT ${ANALYZER}/interface-validation`]: json(live),
    });
    const { user } = renderApp(`/analyzers/${haematologyAnalyzer.id}`);

    const codes = within(await screen.findByRole('region', { name: 'Test codes' }));
    await user.click(await codes.findByRole('button', { name: 'Approve code HGB' }));
    expect(await codes.findByText('Code HGB approved.')).toBeInTheDocument();
    expect(api.sentTo(`PUT ${ANALYZER_MAPPINGS_PATH}/${hgbMapping.id}/approval`)[0]?.headers.get('If-Match')).toBe(
      '"1"',
    );

    const approval = within(screen.getByRole('form', { name: 'Approve the interface validation' }));
    await user.click(approval.getByRole('button', { name: 'Approve and go live' }));
    expect(approval.getByText('Describe the evidence.')).toBeInTheDocument();
    await user.type(approval.getByRole('textbox', { name: 'Evidence' }), '20 samples compared with the printout');
    await user.click(approval.getByRole('button', { name: 'Approve and go live' }));

    expect(await screen.findByText('Haematology 1 is live. Its results now reach patients.')).toBeInTheDocument();
    expect(screen.queryByRole('form', { name: 'Approve the interface validation' })).not.toBeInTheDocument();
    const sent = api.sentTo(`PUT ${ANALYZER}/interface-validation`);
    expect(sent[0]?.body).toEqual({ evidence: '20 samples compared with the printout' });
    expect(sent[0]?.headers.get('If-Match')).toBe('"1"');
  });
});

describe('the unmatched queue', () => {
  it('assigns a result to its sample, and says when no sample has the ID', async () => {
    const api = fakeApi({
      ...signedIn(technologistSession),
      [`GET ${ANALYZERS_PATH}`]: json({ items: [haematologyAnalyzer] }),
      [`GET ${UNMATCHED_PATH}`]: json({ items: [unmatchedHgb] }),
      [`PUT ${UNMATCHED_PATH}/${unmatchedHgb.result.id}/assignment`]: [
        problem(422, 'INSTRUMENTS_SAMPLE_UNKNOWN'),
        json({ ...unmatchedHgb.result, outcome: 'received' }),
      ],
    });
    const { user } = renderApp('/analyzers');

    await user.click(await screen.findByRole('link', { name: 'Unmatched results' }));
    const card = within(await screen.findByRole('region', { name: 'HGB for sample ID 0000000031' }));
    expect(card.getByText('9.9 g/dL')).toBeInTheDocument();
    await user.click(card.getByRole('button', { name: 'Assign to a sample: HGB for 0000000031' }));
    const form = within(card.getByRole('form', { name: 'Assign to a sample' }));
    await user.type(form.getByRole('textbox', { name: "The sample's ID" }), '0000000030');
    await user.click(form.getByRole('button', { name: 'Assign' }));
    expect(await form.findByText('No accepted sample has that ID. Check the label and try again.')).toBeInTheDocument();

    await user.clear(form.getByRole('textbox', { name: "The sample's ID" }));
    await user.type(form.getByRole('textbox', { name: "The sample's ID" }), '0000000013');
    await user.click(form.getByRole('button', { name: 'Assign' }));

    expect(await screen.findByText('HGB assigned to sample 0000000013.')).toBeInTheDocument();
    expect(screen.getByText('No unmatched results.')).toBeInTheDocument();
    expect(api.sentTo(`PUT ${UNMATCHED_PATH}/${unmatchedHgb.result.id}/assignment`)[1]?.body).toEqual({
      sampleId: '0000000013',
    });
  });

  it('dismisses a result only with a reason', async () => {
    const api = fakeApi({
      ...signedIn(technologistSession),
      [`GET ${UNMATCHED_PATH}`]: json({ items: [unmatchedHgb] }),
      [`PUT ${UNMATCHED_PATH}/${unmatchedHgb.result.id}/dismissal`]: json({
        ...unmatchedHgb.result,
        outcome: 'dismissed',
      }),
    });
    const { user } = renderApp('/analyzers/unmatched');

    await user.click(await screen.findByRole('button', { name: 'Dismiss HGB for 0000000031' }));
    const form = within(screen.getByRole('form', { name: 'Dismiss the result' }));
    await user.click(form.getByRole('button', { name: 'Dismiss the result' }));
    expect(form.getByText('Give a reason.')).toBeInTheDocument();
    expect(api.sentTo(`PUT ${UNMATCHED_PATH}/${unmatchedHgb.result.id}/dismissal`)).toHaveLength(0);
    await user.type(form.getByRole('textbox', { name: 'Reason' }), 'Calibrator run');
    await user.click(form.getByRole('button', { name: 'Dismiss the result' }));

    expect(await screen.findByText('HGB for 0000000031 dismissed.')).toBeInTheDocument();
    expect(api.sentTo(`PUT ${UNMATCHED_PATH}/${unmatchedHgb.result.id}/dismissal`)[0]?.body).toEqual({
      reason: 'Calibrator run',
    });
  });

  it("isn't open to the front desk or the lab admin", async () => {
    fakeApi(signedIn(deskSession));
    const { unmount } = renderApp('/analyzers/unmatched');
    expect(await screen.findByText(/permission/i)).toBeInTheDocument();
    unmount();

    fakeApi({ ...signedIn(adminSession), [`GET ${ANALYZERS_PATH}`]: json({ items: [haematologyAnalyzer] }) });
    renderApp('/analyzers');
    expect(await screen.findByRole('link', { name: 'Haematology 1' })).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Unmatched results' })).not.toBeInTheDocument();
  });
});
