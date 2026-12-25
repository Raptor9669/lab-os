import type { ParameterResult, TestResultDetails } from '@labos/api-client/results';
import { act, screen, waitFor, within } from '@testing-library/react';
import { fakeApi, json, problem } from '../../test/fake-api';
import {
  cbcResult,
  cbcWithValues,
  deskSession,
  enteredValue,
  haematologyAnalyzer,
  haemoglobinResult,
  HB_RANGE,
  leucocyteResult,
  resultSummaryOf,
  signedIn,
  technologistSession,
  TEST_RESULTS_PATH,
  TLC_RANGE,
  VALIDATIONS_PATH,
  withValues,
} from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const CBC = `${TEST_RESULTS_PATH}/${cbcResult.id}`;
const normal = cbcWithValues('13.0', 'normal');
const low = { ...cbcWithValues('9.0', 'low'), id: '7df4a5b6-c7d8-4e9f-9a0b-b1c2d3e4f5a6', sampleId: '0000000021' };

describe('the results worklist', () => {
  it("is in the technologist's navigation, with each test's patient, values and status", async () => {
    const api = fakeApi({
      ...signedIn(technologistSession),
      [`GET ${TEST_RESULTS_PATH}`]: (request) =>
        json({ items: request.query.has('status') ? [] : [resultSummaryOf(cbcResult), resultSummaryOf(low)] }),
    });
    const { user } = renderApp('/');

    await user.click(await screen.findByRole('link', { name: 'Results' }));

    expect(
      await screen.findByRole('row', {
        name: '0000000013 Asha Verma F / 36 y P00000043 Complete blood count CBC 0 of 2 In process',
      }),
    ).toBeInTheDocument();
    expect(screen.getByRole('row', { name: /^0000000021 .* 2 of 2 1 flagged To validate$/ })).toBeInTheDocument();
    expect(screen.queryByRole('checkbox')).not.toBeInTheDocument();
    expect(api.sentTo(`GET ${TEST_RESULTS_PATH}`)[0]?.query.get('status')).toBeNull();

    await user.click(screen.getByRole('radio', { name: 'Validated' }));
    expect(await screen.findByText('No validated tests yet.')).toBeInTheDocument();
    expect(api.sentTo(`GET ${TEST_RESULTS_PATH}`).at(-1)?.query.get('status')).toBe('validated');
  });

  it('shows one department, and says when more wait than are listed [REQ-RSLT-037]', async () => {
    const api = fakeApi({
      ...signedIn(technologistSession),
      [`GET ${TEST_RESULTS_PATH}`]: (request) =>
        json({ items: [resultSummaryOf(cbcResult)], more: !request.query.has('department') }),
    });
    const { user } = renderApp('/results');

    expect(
      await screen.findByText('There are more than are listed here. Choose a department, or find a sample by its ID.'),
    ).toBeInTheDocument();
    await user.selectOptions(screen.getByLabelText('Department'), 'Clinical pathology');
    await waitFor(() => {
      expect(screen.queryByText(/There are more/)).not.toBeInTheDocument();
    });
    expect(api.sentTo(`GET ${TEST_RESULTS_PATH}`).at(-1)?.query.get('department')).toBe('clinical_pathology');
  });

  it("marks an urgent visit's test, on the worklist and on its page [REQ-RSLT-024]", async () => {
    fakeApi({
      ...signedIn(technologistSession),
      [`GET ${TEST_RESULTS_PATH}`]: json({ items: [{ ...resultSummaryOf(cbcResult), urgent: true }] }),
      [`GET ${TEST_RESULTS_PATH}/${cbcResult.id}`]: json({ ...cbcResult, urgent: true }),
    });
    const { user } = renderApp('/results');

    const row = await screen.findByRole('row', { name: /^0000000013 .* 0 of 2 Urgent In process$/ });
    await user.click(within(row).getByRole('link', { name: 'Complete blood count' }));

    const page = await screen.findByRole('region', { name: 'Complete blood count CBC' });
    expect(within(page).getByText('Urgent')).toBeInTheDocument();
  });

  it('validates the normal tests together, and leaves a flagged one to be opened', async () => {
    const other = { ...normal, id: '8e05b6c7-d8e9-4f0a-8b1c-c2d3e4f5a6b7', sampleId: '0000000039' };
    const api = fakeApi({
      ...signedIn(technologistSession),
      [`GET ${TEST_RESULTS_PATH}`]: [
        json({ items: [normal, other, low].map(resultSummaryOf) }),
        json({ items: [resultSummaryOf(low)] }),
      ],
      [`POST ${VALIDATIONS_PATH}`]: json({
        items: [normal, other].map((each) => resultSummaryOf({ ...each, status: 'validated', version: 4 })),
      }),
    });
    const { user } = renderApp('/results');

    expect(
      await screen.findByRole('checkbox', { name: 'Validate CBC of sample 0000000013 with others' }),
    ).not.toBeChecked();
    expect(screen.queryByRole('checkbox', { name: /0000000021/ })).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Validate 0 tests' })).toBeDisabled();

    await user.click(screen.getByRole('button', { name: 'Choose the 2 normal tests' }));
    await user.click(screen.getByRole('button', { name: 'Validate 2 tests' }));

    expect(await screen.findByText('2 tests validated.')).toBeInTheDocument();
    expect(api.sentTo(`POST ${VALIDATIONS_PATH}`)[0]?.body).toEqual({
      items: [
        { testResultId: normal.id, version: 3 },
        { testResultId: other.id, version: 3 },
      ],
    });
    expect(await screen.findByRole('row', { name: /^0000000021 .* To validate$/ })).toBeInTheDocument();
    expect(screen.queryByRole('row', { name: /^0000000013 / })).not.toBeInTheDocument();
  });

  it("finds a sample's tests by its sample ID, however long the worklist (REQ-RSLT-014)", async () => {
    const api = fakeApi({
      ...signedIn(technologistSession),
      [`GET ${TEST_RESULTS_PATH}`]: (request) => {
        const sampleId = request.query.get('sampleId');
        const status = request.query.get('status');
        const items = [resultSummaryOf(cbcResult), resultSummaryOf(low)].filter(
          (each) => (sampleId === null || each.sampleId === sampleId) && (status === null || each.status === status),
        );
        return json({ items });
      },
    });
    const { user } = renderApp('/results');
    const search = await screen.findByRole('search', { name: 'Find a sample' });
    expect(await screen.findByRole('row', { name: /^0000000013 / })).toBeInTheDocument();

    await user.type(within(search).getByLabelText('Sample ID'), '12345');
    await user.click(within(search).getByRole('button', { name: 'Find' }));
    expect(within(search).getByLabelText('Sample ID')).toHaveAccessibleDescription(
      "Type or scan the ten digits on the sample's label. Enter the sample's ten-digit ID.",
    );
    expect(api.sentTo(`GET ${TEST_RESULTS_PATH}`).every((each) => !each.query.has('sampleId'))).toBe(true);

    await user.clear(within(search).getByLabelText('Sample ID'));
    await user.type(within(search).getByLabelText('Sample ID'), '0000000021{Enter}');
    expect(await screen.findByRole('row', { name: /^0000000021 / })).toBeInTheDocument();
    expect(screen.queryByRole('row', { name: /^0000000013 / })).not.toBeInTheDocument();
    expect(api.sentTo(`GET ${TEST_RESULTS_PATH}`).at(-1)?.query.get('sampleId')).toBe('0000000021');

    await user.click(screen.getByRole('radio', { name: 'Validated' }));
    expect(await screen.findByText('No tests of sample 0000000021 here.')).toBeInTheDocument();
    expect(api.sentTo(`GET ${TEST_RESULTS_PATH}`).at(-1)?.query.get('status')).toBe('validated');

    await user.click(within(search).getByRole('button', { name: 'Show all' }));
    expect(api.sentTo(`GET ${TEST_RESULTS_PATH}`).at(-1)?.query.has('sampleId')).toBe(false);
    expect(within(search).getByLabelText('Sample ID')).toHaveValue('');
  });

  it("isn't open to the front desk", async () => {
    fakeApi(signedIn(deskSession));
    renderApp('/results');

    expect(await screen.findByText(/permission/i)).toBeInTheDocument();
    expect(
      within(screen.getByRole('navigation', { name: 'Main' })).queryByRole('link', { name: 'Results' }),
    ).toBeNull();
  });
});

describe('a test result', () => {
  it('enters each value, and asks the reason for one that replaces another', async () => {
    const hb = enteredValue('13.0', 'normal', HB_RANGE);
    const rerun = enteredValue('11.4', 'low', HB_RANGE, 2, 'Rerun after mixing');
    const tlc = withValues(leucocyteResult, enteredValue('7.50', 'normal', TLC_RANGE));
    const afterHb = {
      ...cbcResult,
      version: 2,
      values: 1,
      results: [withValues(haemoglobinResult, hb), leucocyteResult],
    };
    const replaced = {
      ...normal,
      version: 4,
      flagged: 1,
      reviewNeeded: true,
      results: [withValues(haemoglobinResult, hb, rerun), tlc],
    };
    const api = fakeApi({
      ...signedIn(technologistSession),
      // A test with a value missing needs review, though nothing is flagged yet.
      [`GET ${CBC}`]: json({
        ...cbcResult,
        reviewNeeded: true,
        results: [{ ...haemoglobinResult, range: HB_RANGE }, leucocyteResult],
      }),
      [`PUT ${CBC}/parameters/HB`]: [json(afterHb), json(replaced)],
      [`PUT ${CBC}/parameters/TLC`]: json(normal),
    });
    const { user } = renderApp(`/results/${cbcResult.id}`);

    const card = within(await screen.findByRole('region', { name: 'Complete blood count CBC' }));
    // The range a value will be flagged against shows before one is entered.
    expect(card.getByRole('row', { name: 'Haemoglobin HB No value yet g/dL 12.0–15.5 Enter' })).toBeInTheDocument();
    expect(card.queryByRole('button', { name: 'Validate' })).not.toBeInTheDocument();
    expect(
      card.queryByText('Some values are flagged. Look at each before validating this test.'),
    ).not.toBeInTheDocument();

    await user.click(card.getByRole('button', { name: 'Enter Haemoglobin' }));
    const entry = within(card.getByRole('form', { name: 'Enter Haemoglobin' }));
    expect(entry.getByRole('textbox', { name: 'Value in g/dL' })).toHaveFocus();
    await user.click(entry.getByRole('button', { name: 'Save the value' }));
    expect(entry.getByText('Enter a value.')).toBeInTheDocument();
    // A measurement is a number, never other text (ADR-099).
    await user.type(entry.getByRole('textbox', { name: 'Value in g/dL' }), 'abc');
    await user.click(entry.getByRole('button', { name: 'Save the value' }));
    expect(entry.getByText('Enter a number, such as 13.5, or a limit, such as <0.1.')).toBeInTheDocument();
    expect(api.sentTo(`PUT ${CBC}/parameters/HB`)).toHaveLength(0);
    await user.clear(entry.getByRole('textbox', { name: 'Value in g/dL' }));
    await user.type(entry.getByRole('textbox', { name: 'Value in g/dL' }), ' 13.0 ');
    await user.click(entry.getByRole('button', { name: 'Save the value' }));

    expect(await card.findByText('Haemoglobin recorded.')).toBeInTheDocument();
    expect(
      card.getByRole('row', { name: /^Haemoglobin HB 13\.0 g\/dL 12\.0–15\.5 Normal Entered/ }),
    ).toBeInTheDocument();
    const first = api.sentTo(`PUT ${CBC}/parameters/HB`)[0];
    expect(first?.body).toEqual({ value: '13.0' });
    expect(first?.headers.get('If-Match')).toBe('"1"');

    await user.click(card.getByRole('button', { name: 'Enter Total leucocyte count' }));
    await user.type(card.getByRole('textbox', { name: 'Value in 10³/µL' }), '7.50');
    await user.click(card.getByRole('button', { name: 'Save the value' }));
    expect(await card.findByRole('button', { name: 'Validate' })).toBeInTheDocument();
    expect(api.sentTo(`PUT ${CBC}/parameters/TLC`)[0]?.headers.get('If-Match')).toBe('"2"');

    await user.click(card.getByRole('button', { name: 'Change Haemoglobin' }));
    const change = within(card.getByRole('form', { name: 'Change Haemoglobin' }));
    expect(change.getByText('Now 13.0 g/dL. The new value replaces it, and both are kept.')).toBeInTheDocument();
    await user.type(change.getByRole('textbox', { name: 'Value in g/dL' }), '11.4');
    await user.click(change.getByRole('button', { name: 'Save the value' }));
    expect(change.getByText('Say why the value changes.')).toBeInTheDocument();
    await user.type(change.getByRole('textbox', { name: 'Reason for the change' }), 'Rerun after mixing');
    await user.click(change.getByRole('button', { name: 'Save the value' }));

    expect(
      await card.findByText('Some values are flagged. Look at each before validating this test.'),
    ).toBeInTheDocument();
    expect(card.getByText('Haemoglobin: 2 values')).toBeInTheDocument();
    expect(card.getByText('Reason: Rerun after mixing')).toBeInTheDocument();
    expect(api.sentTo(`PUT ${CBC}/parameters/HB`)[1]?.body).toEqual({ value: '11.4', reason: 'Rerun after mixing' });
  });

  it('enters a dilution as its reading and factor, checked first, and marks it and a rerun in the history (ADR-069)', async () => {
    const hb = enteredValue('13.0', 'normal', HB_RANGE);
    const rerun = { ...enteredValue('13.2', 'normal', HB_RANGE, 2, 'Clot suspected'), kind: 'rerun' as const };
    const diluted = {
      ...enteredValue('2.21', 'high', HB_RANGE, 3, 'Above linearity'),
      reportedValue: '22.1',
      kind: 'dilution' as const,
      dilutionFactor: 10,
    };
    const before = {
      ...cbcResult,
      version: 3,
      values: 1,
      results: [withValues(haemoglobinResult, hb, rerun), leucocyteResult],
    };
    const after = {
      ...before,
      version: 4,
      results: [withValues(haemoglobinResult, hb, rerun, diluted), leucocyteResult],
    };
    const api = fakeApi({
      ...signedIn(technologistSession),
      [`GET ${CBC}`]: json(before),
      [`PUT ${CBC}/parameters/HB`]: json(after),
    });
    const { user } = renderApp(`/results/${cbcResult.id}`);

    const card = within(await screen.findByRole('region', { name: 'Complete blood count CBC' }));
    expect(card.getByText('A rerun of the same sample.')).toBeInTheDocument();
    await user.click(card.getByRole('button', { name: 'Change Haemoglobin' }));
    const change = within(card.getByRole('form', { name: 'Change Haemoglobin' }));
    expect(change.getByRole('radio', { name: 'As measured' })).toBeChecked();
    expect(change.getByRole('radio', { name: 'Rerun' })).toBeInTheDocument();
    await user.click(change.getByRole('radio', { name: 'Diluted' }));
    await user.type(change.getByRole('textbox', { name: /^Dilution factor/ }), '1');
    await user.type(change.getByRole('textbox', { name: /^Reading on the diluted sample in g\/dL/ }), '>2');
    await user.type(change.getByRole('textbox', { name: /^Reason for the change/ }), 'Above linearity');
    await user.click(change.getByRole('button', { name: 'Save the value' }));
    expect(change.getByText('Enter the reading as a number.')).toBeInTheDocument();
    expect(change.getByText('Give a whole number from 2 to 10,000.')).toBeInTheDocument();
    expect(api.sentTo(`PUT ${CBC}/parameters/HB`)).toHaveLength(0);

    await user.type(change.getByRole('textbox', { name: /^Dilution factor/ }), '0');
    const reading = change.getByRole('textbox', { name: /^Reading on the diluted sample/ });
    await user.clear(reading);
    await user.type(reading, '2.21');
    await user.click(change.getByRole('button', { name: 'Save the value' }));

    expect(await card.findByText('Diluted 1 in 10: the reading 2.21 g/dL, times 10.')).toBeInTheDocument();
    expect(api.sentTo(`PUT ${CBC}/parameters/HB`)[0]?.body).toEqual({
      value: '2.21',
      reason: 'Above linearity',
      repeat: 'dilution',
      dilutionFactor: 10,
    });
  });

  it("marks a value that failed its delta check with the patient's last value, in the table and the history (ADR-070)", async () => {
    const delta = {
      previousValue: '13.0',
      previousMigrated: false,
      previousCollectedAt: '2026-12-01T04:30:00Z',
      maxChange: '2.0',
      withinDays: 30,
      failed: true,
    };
    const first = { ...enteredValue('9.1', 'low', HB_RANGE), delta };
    const failed = { ...enteredValue('9.0', 'low', HB_RANGE, 2, 'Rerun to confirm'), kind: 'rerun' as const, delta };
    const test = {
      ...cbcResult,
      version: 3,
      values: 1,
      reviewNeeded: true,
      results: [withValues(haemoglobinResult, first, failed), leucocyteResult],
    };
    fakeApi({ ...signedIn(technologistSession), [`GET ${CBC}`]: json(test) });
    const { user } = renderApp(`/results/${cbcResult.id}`);

    const card = within(await screen.findByRole('region', { name: 'Complete blood count CBC' }));
    const row = card.getByRole('row', { name: /^Haemoglobin HB 9\.0 g\/dL 12\.0–15\.5 Low Delta check/ });
    expect(
      within(row).getByText('Last 13.0 g/dL, collected 01-12-2026 10:00 AM. Look at it before validating.'),
    ).toBeInTheDocument();
    await user.click(card.getByText('Haemoglobin: 2 values'));
    expect(
      card.getAllByText('Failed its delta check: the last value was 13.0 g/dL, collected 01-12-2026 10:00 AM.'),
    ).toHaveLength(2);
  });

  it('says why an analyzer value must be looked at: sent more than once, or not as final [REQ-RSLT-025]', async () => {
    const fromAnalyzer = { source: 'analyzer' as const, analyzerUnits: 'g/dL', analyzerFlags: 'N' };
    const test = {
      ...cbcResult,
      version: 3,
      values: 2,
      reviewNeeded: true,
      patientAgeFromDays: 6564,
      patientAgeToDays: 6929,
      results: [
        {
          ...withValues(haemoglobinResult, {
            ...enteredValue('13.2', 'unit-missing'),
            ...fromAnalyzer,
            analyzerUnitMissing: true,
          }),
          analyzerRepeated: true,
        },
        withValues(leucocyteResult, {
          ...enteredValue('7.50', 'normal'),
          ...fromAnalyzer,
          analyzerStatus: 'P',
          analyzerUnsettled: true,
        }),
      ],
    };
    fakeApi({ ...signedIn(technologistSession), [`GET ${CBC}`]: json(test) });
    renderApp(`/results/${cbcResult.id}`);

    const card = within(await screen.findByRole('region', { name: 'Complete blood count CBC' }));
    expect(card.getByText(/sent this parameter more than one value/)).toBeInTheDocument();
    expect(
      card.getByText('The analyzer sent this value with status P, not as final. Check it before validating.'),
    ).toBeInTheDocument();
    expect(card.getByText(/sent this value without a unit, so it is compared with nothing/)).toBeInTheDocument();
    expect(card.getByText(/birth date is not known for certain/)).toBeInTheDocument();
  });

  it("says when the last value came from the lab's earlier system (ADR-093)", async () => {
    const delta = {
      previousValue: '13.0',
      previousMigrated: true,
      previousCollectedAt: '2026-12-01T04:30:00Z',
      maxChange: '2.0',
      withinDays: 30,
      failed: true,
    };
    const test = {
      ...cbcResult,
      version: 2,
      values: 1,
      reviewNeeded: true,
      results: [withValues(haemoglobinResult, { ...enteredValue('9.0', 'low', HB_RANGE), delta }), leucocyteResult],
    };
    fakeApi({ ...signedIn(technologistSession), [`GET ${CBC}`]: json(test) });
    renderApp(`/results/${cbcResult.id}`);

    const card = within(await screen.findByRole('region', { name: 'Complete blood count CBC' }));
    expect(
      card.getByText(
        'Last 13.0 g/dL, collected 01-12-2026 10:00 AM, from your earlier system. Look at it before validating.',
      ),
    ).toBeInTheDocument();
  });

  it('shows a calculated value with its formula, and offers no way to enter it by hand (ADR-071)', async () => {
    const calculated = {
      ...enteredValue('30', 'normal', { low: '20.0', high: '40.0' }),
      reportedValue: '30.0',
      source: 'calculated' as const,
      formula: '{HB} / {TLC} * 10',
    };
    const ratio = {
      ...withValues(haemoglobinResult, calculated),
      code: 'R',
      name: 'Invented ratio',
      formula: '{HB} / {TLC} * 10',
    };
    const test = { ...cbcResult, version: 3, values: 1, results: [haemoglobinResult, leucocyteResult, ratio] };
    fakeApi({ ...signedIn(technologistSession), [`GET ${CBC}`]: json(test) });
    renderApp(`/results/${cbcResult.id}`);

    const card = within(await screen.findByRole('region', { name: 'Complete blood count CBC' }));
    const row = card.getByRole('row', { name: /^Invented ratio R 30\.0 g\/dL 20\.0–40\.0 Normal Calculated/ });
    expect(within(row).getByText('Formula: {HB} / {TLC} * 10')).toBeInTheDocument();
    expect(within(row).queryByRole('button')).not.toBeInTheDocument();
    expect(card.getByRole('button', { name: 'Enter Haemoglobin' })).toBeInTheDocument();
  });

  it("shows a value as the report prints it, beside the bench's own unit [REQ-REPT-035]", async () => {
    fakeApi({
      ...signedIn(technologistSession),
      [`GET ${CBC}`]: json({
        ...cbcResult,
        results: [
          haemoglobinResult,
          {
            ...withValues(leucocyteResult, enteredValue('7.50', 'normal', TLC_RANGE)),
            printed: { value: '7,500', unit: 'cells/cumm' },
          },
        ],
      }),
    });

    renderApp(`/results/${cbcResult.id}`);

    const row = await screen.findByRole('row', { name: /TLC/ });
    expect(row).toHaveTextContent('On the report: 7,500 cells/cumm');
    expect(row).toHaveTextContent('10³/µL');
    expect(screen.getAllByText(/^On the report/)).toHaveLength(1);
  });

  it("says why a parameter can't be measured, in place of a value [REQ-RSLT-032]", async () => {
    const clotted: ParameterResult = withValues(leucocyteResult, {
      ...enteredValue('Not measurable: sample clotted', 'not-measurable'),
      notMeasurable: 'clotted',
    });
    const api = fakeApi({
      ...signedIn(technologistSession),
      [`GET ${CBC}`]: json(cbcResult),
      [`PUT ${CBC}/parameters/TLC`]: json({ ...cbcResult, version: 2, results: [haemoglobinResult, clotted] }),
    });
    const { user } = renderApp(`/results/${cbcResult.id}`);
    const card = within(await screen.findByRole('region', { name: 'Complete blood count CBC' }));

    await user.click(card.getByRole('button', { name: 'Enter Total leucocyte count' }));
    await user.click(card.getByRole('radio', { name: "Can't be measured" }));
    expect(card.queryByRole('textbox', { name: /^Value/ })).not.toBeInTheDocument();
    await user.click(card.getByRole('button', { name: 'Save the value' }));
    expect(card.getByText("Choose why it can't be measured.")).toBeInTheDocument();
    await user.selectOptions(card.getByRole('combobox', { name: "Why it can't be measured" }), 'Sample clotted');
    await user.click(card.getByRole('button', { name: 'Save the value' }));

    expect(await card.findByText('Not measurable: sample clotted')).toBeInTheDocument();
    expect(api.sentTo(`PUT ${CBC}/parameters/TLC`)[0]?.body).toEqual({ notMeasurable: 'clotted' });
  });

  it("withdraws another sample's values with a reason, and keeps them in the history [REQ-RSLT-033]", async () => {
    const withdrawn = {
      reason: 'Tubes swapped',
      at: '2026-12-15T05:30:00Z',
      by: '7df4a5b6-c7d8-4e9f-9a0b-b1c2d3e4f5a7',
    };
    const api = fakeApi({
      ...signedIn(technologistSession),
      [`GET ${CBC}`]: json(normal),
      [`PUT ${CBC}/withdrawal`]: json({
        ...cbcResult,
        version: 4,
        results: [
          { ...haemoglobinResult, revisions: [{ ...enteredValue('13.0', 'normal', HB_RANGE), withdrawn }] },
          leucocyteResult,
        ],
      }),
    });
    const { user } = renderApp(`/results/${cbcResult.id}`);
    const card = within(await screen.findByRole('region', { name: 'Complete blood count CBC' }));

    await user.click(card.getByRole('button', { name: 'Withdraw the values' }));
    expect(card.getByRole('button', { name: 'Validate' })).toBeDisabled();
    const form = within(card.getByRole('form', { name: 'Withdraw the values of Complete blood count' }));
    await user.click(form.getByRole('button', { name: 'Withdraw the values' }));
    expect(form.getByText('Say why, in 3 to 500 characters.')).toBeInTheDocument();
    await user.type(form.getByRole('textbox', { name: "Why they aren't this sample's" }), 'Tubes swapped');
    await user.click(form.getByRole('button', { name: 'Withdraw the values' }));

    expect(await card.findByText(/^The values were withdrawn\./)).toBeInTheDocument();
    expect(card.getByText(/^Withdrawn, .*: Tubes swapped$/)).toBeInTheDocument();
    expect(card.queryByRole('button', { name: 'Withdraw the values' })).not.toBeInTheDocument();
    const [sent] = api.sentTo(`PUT ${CBC}/withdrawal`);
    expect(sent?.body).toEqual({ reason: 'Tubes swapped' });
    expect(sent?.headers.get('If-Match')).toBe('"3"');
  });

  it('warns of values measured without QC, and holds them when the lab says so [REQ-QUAL-017]', async () => {
    fakeApi({
      ...signedIn(technologistSession),
      [`GET ${CBC}`]: [json({ ...normal, qcMissing: true }), json({ ...normal, qcMissing: true, qcHeld: true })],
    });
    const first = renderApp(`/results/${cbcResult.id}`);
    expect(await screen.findByText(/Check QC before validating/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Validate' })).toBeEnabled();
    first.unmount();

    renderApp(`/results/${cbcResult.id}`);
    expect(await screen.findByText(/can't be validated until one does/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Validate' })).toBeDisabled();
  });

  it('offers a first value as measured or diluted, never as a rerun', async () => {
    fakeApi({ ...signedIn(technologistSession), [`GET ${CBC}`]: json(cbcResult) });
    const { user } = renderApp(`/results/${cbcResult.id}`);

    const card = within(await screen.findByRole('region', { name: 'Complete blood count CBC' }));
    await user.click(card.getByRole('button', { name: 'Enter Haemoglobin' }));
    const entry = within(card.getByRole('form', { name: 'Enter Haemoglobin' }));
    expect(entry.queryByRole('radio', { name: 'Rerun' })).not.toBeInTheDocument();
    expect(entry.getByRole('radio', { name: 'Diluted' })).toBeInTheDocument();
  });

  it("says what a value can be when the server refuses one as impossible, and starts another test's page afresh [REQ-RSLT-038]", async () => {
    const possible = { low: 2, high: 25, source: 'Placeholder source' };
    fakeApi({
      ...signedIn(technologistSession),
      [`GET ${CBC}`]: json({ ...cbcResult, results: [{ ...haemoglobinResult, possible }, leucocyteResult] }),
      [`GET ${TEST_RESULTS_PATH}/${low.id}`]: json(low),
      [`PUT ${CBC}/parameters/HB`]: problem(400, 'RESULTS_VALUE_INVALID', [{ field: 'value', code: 'Impossible' }]),
    });
    const { user } = renderApp(`/results/${cbcResult.id}`);

    await user.click(await screen.findByRole('button', { name: 'Enter Haemoglobin' }));
    await user.type(screen.getByRole('textbox', { name: 'Value in g/dL' }), '130');
    await user.click(screen.getByRole('button', { name: 'Save the value' }));
    expect(await screen.findByText(/^This can't be right: a value here is from 2 to 25 g\/dL\./)).toBeInTheDocument();

    act(() => {
      window.history.pushState(null, '', `/results/${low.id}`);
    });
    expect(await screen.findByText(low.sampleId, { exact: false })).toBeInTheDocument();
    expect(screen.queryByRole('textbox', { name: 'Value in g/dL' })).not.toBeInTheDocument();
  });

  it("says a sensitive test's results are for those allowed to see them, and lets them be opened in an emergency", async () => {
    fakeApi({ ...signedIn(technologistSession), [`GET ${CBC}`]: problem(403, 'PLATFORM_PERMISSION_DENIED') });
    renderApp(`/results/${cbcResult.id}`);

    expect(await screen.findByText(/^This is a sensitive test\./)).toBeInTheDocument();
    expect(screen.queryByText(/lab admin/)).not.toBeInTheDocument();
  });

  it('validates the test at the version seen, and then takes no more values', async () => {
    const validated = { ...normal, version: 4, status: 'validated' as const, validatedAt: '2026-12-14T05:10:00Z' };
    const api = fakeApi({
      ...signedIn(technologistSession),
      [`GET ${CBC}`]: json(normal),
      [`PUT ${CBC}/validation`]: json(validated),
    });
    const { user } = renderApp(`/results/${cbcResult.id}`);

    const card = within(await screen.findByRole('region', { name: 'Complete blood count CBC' }));
    await user.click(card.getByRole('button', { name: 'Validate' }));

    expect(await card.findByText('Test validated.')).toBeInTheDocument();
    expect(card.getByText('Validated', { selector: 'span' })).toBeInTheDocument();
    expect(card.queryByRole('button', { name: /^(Change|Enter|Validate)/ })).not.toBeInTheDocument();
    expect(api.sentTo(`PUT ${CBC}/validation`)[0]?.headers.get('If-Match')).toBe('"3"');
  });

  it('says when a validated test was read against a sex or age since corrected [REQ-RSLT-021]', async () => {
    const stale = {
      ...normal,
      status: 'validated' as const,
      validatedAt: '2026-12-14T05:10:00Z',
      patientCorrected: true,
    };
    fakeApi({ ...signedIn(technologistSession), [`GET ${CBC}`]: json(stale) });
    renderApp(`/results/${cbcResult.id}`);

    const card = within(await screen.findByRole('region', { name: 'Complete blood count CBC' }));
    expect(
      card.getByText(/^The patient's sex, birth date or pregnancy was corrected after this test was validated\./),
    ).toBeInTheDocument();
  });

  it("shows the trimester a pregnant patient's values are read by, and warns when nobody recorded the weeks [REQ-RSLT-026]", async () => {
    fakeApi({ ...signedIn(technologistSession), [`GET ${CBC}`]: json({ ...normal, patientPregnancy: 'second' }) });
    const { unmount } = renderApp(`/results/${cbcResult.id}`);
    expect(await screen.findByText('Second trimester')).toBeInTheDocument();
    expect(screen.queryByText(/the weeks are not recorded/)).not.toBeInTheDocument();
    unmount();

    fakeApi({ ...signedIn(technologistSession), [`GET ${CBC}`]: json({ ...normal, patientPregnancy: 'unknown' }) });
    renderApp(`/results/${cbcResult.id}`);
    expect(await screen.findByText('Yes, weeks not recorded')).toBeInTheDocument();
    expect(screen.getByText(/^The patient is pregnant, but the weeks are not recorded\./)).toBeInTheDocument();
  });

  it('shows the bench why a validated test came back [REQ-RSLT-020]', async () => {
    const reopened = {
      ...normal,
      reopened: {
        reason: 'Haemoglobin was typed for the wrong sample',
        reopenedAt: '2026-12-14T05:20:00Z',
        reopenedBy: '5d6e7f80-91a2-4b3c-8d4e-5f60718293a4',
      },
    };
    fakeApi({ ...signedIn(technologistSession), [`GET ${CBC}`]: json(reopened) });
    renderApp(`/results/${cbcResult.id}`);

    const card = within(await screen.findByRole('region', { name: 'Complete blood count CBC' }));
    expect(
      card.getByText(/^Sent back to the bench on .*: Haemoglobin was typed for the wrong sample$/),
    ).toBeInTheDocument();
    expect(card.getByRole('button', { name: 'Validate' })).toBeInTheDocument();
  });

  it('marks a test held by a failed QC run, leaves it out of validating together, and offers no validation (ADR-083)', async () => {
    const held = { ...normal, qcHeld: true };
    fakeApi({
      ...signedIn(technologistSession),
      [`GET ${TEST_RESULTS_PATH}`]: json({ items: [resultSummaryOf(held)] }),
      [`GET ${CBC}`]: json(held),
    });
    const { user } = renderApp('/results');

    const row = within(await screen.findByRole('row', { name: /^0000000013 / }));
    expect(row.getByText('QC hold')).toBeInTheDocument();
    expect(row.queryByRole('checkbox')).not.toBeInTheDocument();

    await user.click(row.getByRole('link', { name: 'Complete blood count' }));
    const card = within(await screen.findByRole('region', { name: 'Complete blood count CBC' }));
    expect(
      card.getByText(
        "QC of this test failed on the analyzer that measured it, so it can't be validated until the QC violation is resolved.",
      ),
    ).toBeInTheDocument();
    expect(card.getByRole('link', { name: 'Open quality control' })).toHaveAttribute('href', '/qc');
    expect(card.getByRole('button', { name: 'Validate' })).toBeDisabled();
  });

  it("says why a value in another unit can't be validated", async () => {
    const sent = {
      ...enteredValue('7.50', 'unit-mismatch'),
      source: 'analyzer' as const,
      analyzerId: haematologyAnalyzer.id,
      analyzerUnits: '10^3/uL',
      analyzerFlags: 'N',
    };
    const mismatched = {
      ...normal,
      flagged: 1,
      reviewNeeded: true,
      results: [
        withValues(haemoglobinResult, enteredValue('13.0', 'normal', HB_RANGE)),
        withValues(leucocyteResult, sent),
      ],
    };
    fakeApi({
      ...signedIn(technologistSession),
      [`GET ${CBC}`]: json(mismatched),
      [`PUT ${CBC}/validation`]: problem(422, 'RESULTS_UNIT_MISMATCH'),
    });
    const { user } = renderApp(`/results/${cbcResult.id}`);

    const card = within(await screen.findByRole('region', { name: 'Complete blood count CBC' }));
    expect(
      card.getByRole('row', {
        name: /^Total leucocyte count TLC 7\.50 10³\/µL — Other unit Analyzer ?Sent in 10\^3\/uL/,
      }),
    ).toBeInTheDocument();
    await user.click(card.getByRole('button', { name: 'Validate' }));

    expect(await card.findByRole('alert')).toHaveTextContent(/unit/i);
  });
});

describe('manual tests (ADR-067)', () => {
  /** An invented rapid card and its reader's notes: no clinical content. */
  const cardResult: ParameterResult = {
    code: 'CARD',
    name: 'Card result',
    answers: [
      { label: 'Positive', abnormal: true },
      { label: 'Negative', abnormal: false },
    ],
    revisions: [],
  };
  const notesResult: ParameterResult = { code: 'NOTES', name: 'Findings', narrative: true, revisions: [] };
  const rapid: TestResultDetails = {
    ...cbcResult,
    testCode: 'CARD',
    testName: 'Rapid card',
    results: [cardResult, notesResult],
  };
  const RAPID = `${TEST_RESULTS_PATH}/${rapid.id}`;

  it('enters an answer from the list, flagged as the pathologist marked it, and a narrative over several lines', async () => {
    const positive = enteredValue('Positive', 'abnormal');
    const afterCard = { ...rapid, version: 2, values: 1, results: [withValues(cardResult, positive), notesResult] };
    const notes = { ...enteredValue('Line one\nLine two', 'normal'), flag: undefined };
    const api = fakeApi({
      ...signedIn(technologistSession),
      [`GET ${RAPID}`]: json(rapid),
      [`PUT ${RAPID}/parameters/CARD`]: [
        problem(400, 'RESULTS_VALUE_INVALID', [{ field: 'value', code: 'Answer' }]),
        json(afterCard),
      ],
      [`PUT ${RAPID}/parameters/NOTES`]: json({
        ...afterCard,
        version: 3,
        values: 2,
        results: [withValues(cardResult, positive), withValues(notesResult, notes)],
      }),
    });
    const { user } = renderApp(`/results/${rapid.id}`);

    const card = within(await screen.findByRole('region', { name: 'Rapid card CARD' }));
    await user.click(card.getByRole('button', { name: 'Enter Card result' }));
    const answer = card.getByRole('combobox', { name: 'Answer' });
    expect(answer).toHaveFocus();
    await user.selectOptions(answer, 'Positive');
    await user.click(card.getByRole('button', { name: 'Save the value' }));
    expect(await card.findByText("Choose one of the test's answers.")).toBeInTheDocument();
    await user.click(card.getByRole('button', { name: 'Save the value' }));
    expect(await card.findByRole('row', { name: /^Card result CARD Positive — — Abnormal/ })).toBeInTheDocument();
    expect(api.sentTo(`PUT ${RAPID}/parameters/CARD`)[1]?.body).toEqual({ value: 'Positive' });

    await user.click(card.getByRole('button', { name: 'Enter Findings' }));
    const box = card.getByRole('textbox', { name: 'Value' });
    expect(box).toHaveFocus();
    await user.type(box, 'Line one{Enter}Line two');
    await user.click(card.getByRole('button', { name: 'Save the value' }));
    expect(await card.findByText('Findings recorded.')).toBeInTheDocument();
    expect(api.sentTo(`PUT ${RAPID}/parameters/NOTES`)[0]?.body).toEqual({ value: 'Line one\nLine two' });
  });
});
