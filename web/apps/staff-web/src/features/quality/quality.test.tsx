import { screen, within } from '@testing-library/react';
import { fakeApi, json, problem } from '../../test/fake-api';
import {
  ANALYZERS_PATH,
  analyzerDetails,
  adminSession,
  haematologyAnalyzer,
  hbTarget,
  hgbMapping,
  LEVEY_JENNINGS_PATH,
  leveyJenningsOf,
  pathologistSession,
  QC_CONTROL_IDS_PATH,
  QC_REQUIREMENT_PATH,
  QC_MATERIALS_PATH,
  QC_READINGS_PATH,
  QC_RULE_SETS_PATH,
  QC_RUNS_PATH,
  QC_TARGETS_PATH,
  QC_VIOLATIONS_PATH,
  qcLevel1,
  qcResultsAtRisk,
  qcRunOf,
  qcViolation,
  signedIn,
  technologistSession,
} from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;
const VIOLATION = qcViolation();
const RESOLUTION = `POST ${QC_VIOLATIONS_PATH}/${VIOLATION.id}/resolution`;
const ACTION = `POST ${QC_VIOLATIONS_PATH}/${VIOLATION.id}/corrective-action`;
const TESTS_PATH = '/api/v1/catalog/tests';

/** The QC page's reads: [open] violations, the one current target, and an empty chart. */
function qcPage(open: unknown[] = []) {
  return {
    [`GET ${QC_VIOLATIONS_PATH}`]: json({ items: open }),
    [`GET ${QC_VIOLATIONS_PATH}/${VIOLATION.id}/results-at-risk`]: json(qcResultsAtRisk([])),
    [`GET ${QC_READINGS_PATH}`]: json({ items: [] }),
    [`GET ${QC_TARGETS_PATH}`]: json({ items: [hbTarget] }),
    [`GET ${LEVEY_JENNINGS_PATH}`]: json(leveyJenningsOf([])),
  };
}

describe('the quality control page', () => {
  it("is in the bench's navigation, and shows each open violation with the run that raised it", async () => {
    fakeApi({ ...signedIn(technologistSession), ...qcPage([VIOLATION]) });
    const { user } = renderApp('/');

    await user.click(await screen.findByRole('link', { name: 'QC' }));

    const violation = within(await screen.findByRole('region', { name: 'Complete blood count on Haematology 1' }));
    expect(violation.getByText('Raised 15-12-2026 09:01 AM, failing 1-3s.')).toBeInTheDocument();
    const row = within(violation.getByRole('row', { name: /^Haemoglobin / }));
    expect(row.getByText('14 g/dL')).toBeInTheDocument();
    expect(row.getByText('+5.00')).toBeInTheDocument();
    expect(row.getByText('1-2s, 1-3s')).toBeInTheDocument();
    // A technologist records runs, but resolving is for a signatory or the quality manager.
    expect(violation.queryByRole('form', { name: 'Corrective action' })).not.toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'QC set-up' })).not.toBeInTheDocument();
  });

  it('records a run once, sending only the values entered, and says when it is rejected', async () => {
    const api = fakeApi({
      ...signedIn(technologistSession),
      ...qcPage(),
      [`POST ${QC_RUNS_PATH}`]: json(qcRunOf(14, 5, ['1-2s', '1-3s']), 201),
    });
    const { user } = renderApp('/qc');

    const form = within(await screen.findByRole('form', { name: 'Record a run' }));
    await user.click(form.getByRole('button', { name: 'Record the run' }));
    expect(form.getByText('Enter at least one value.')).toBeInTheDocument();
    const value = form.getByRole('textbox', { name: /^Haemoglobin, Haematology control, lot LOT-1, level 1/ });
    await user.type(value, '14,0');
    await user.click(form.getByRole('button', { name: 'Record the run' }));
    expect(form.getByText('Enter a number.')).toBeInTheDocument();
    expect(api.sentTo(`POST ${QC_RUNS_PATH}`)).toHaveLength(0);

    await user.clear(value);
    await user.type(value, '14.0');
    const runAt = form.getByRole('textbox', { name: /^Run at/ });
    await user.clear(runAt);
    await user.type(runAt, '15-12-2026 09:00');
    await user.click(form.getByRole('button', { name: 'Record the run' }));

    expect(
      await form.findByText(
        'Run rejected: 1-2s, 1-3s. Results of the test from the analyzer are held until the violation is resolved.',
      ),
    ).toBeInTheDocument();
    const [sent] = api.sentTo(`POST ${QC_RUNS_PATH}`);
    expect(sent?.headers.get('Idempotency-Key')).toMatch(UUID);
    expect(sent?.body).toEqual({
      analyzerId: haematologyAnalyzer.id,
      testId: hgbMapping.testId,
      runAt: '2026-12-15T09:00:00+05:30',
      readings: [{ materialId: qcLevel1.id, parameterCode: 'HB', value: 14 }],
    });
  });

  it('records the corrective action once, as the version seen, and whether the rules count afresh from it', async () => {
    const acted = {
      ...VIOLATION,
      correctiveAction: 'Recalibrated.',
      actionRecordedAt: '2026-12-15T04:00:00Z',
      countsAfresh: true,
      version: 2,
    };
    const api = fakeApi({
      ...signedIn(pathologistSession),
      ...qcPage([VIOLATION]),
      [`GET ${QC_VIOLATIONS_PATH}`]: [json({ items: [VIOLATION] }), json({ items: [acted] })],
      [ACTION]: json(acted),
    });
    const { user } = renderApp('/qc');

    const form = within(await screen.findByRole('form', { name: 'Corrective action' }));
    await user.click(form.getByRole('button', { name: 'Record the action' }));
    expect(form.getByText('Describe the corrective action.')).toBeInTheDocument();
    expect(api.sentTo(ACTION)).toHaveLength(0);

    await user.type(form.getByRole('textbox', { name: /^Corrective action/ }), 'Recalibrated.');
    await user.click(form.getByRole('checkbox', { name: /^This changed what the analyzer measures/ }));
    await user.click(form.getByRole('button', { name: 'Record the action' }));

    expect(
      await screen.findByText('Done, 15-12-2026 09:30 AM: Recalibrated. The QC rules count runs from then on.'),
    ).toBeInTheDocument();
    const [sent] = api.sentTo(ACTION);
    expect(sent?.headers.get('If-Match')).toBe('"1"');
    expect(sent?.body).toEqual({ correctiveAction: 'Recalibrated.', countsAfresh: true });
    expect(screen.queryByRole('form', { name: 'Corrective action' })).not.toBeInTheDocument();
  });

  it('lists the results at risk, and resolves a violation only with what their review found', async () => {
    const acted = {
      ...VIOLATION,
      correctiveAction: 'Recalibrated.',
      actionRecordedAt: '2026-12-15T04:00:00Z',
      version: 2,
    };
    const api = fakeApi({
      ...signedIn(pathologistSession),
      ...qcPage([acted]),
      [`GET ${QC_VIOLATIONS_PATH}/${VIOLATION.id}/results-at-risk`]: json(
        qcResultsAtRisk([
          {
            testResultId: 'r1',
            sampleId: '0000000017',
            parameterCodes: ['HB'],
            measuredAt: '2026-12-14T06:00:00Z',
            validatedAt: '2026-12-14T07:00:00Z',
          },
          { testResultId: 'r2', sampleId: '0000000025', parameterCodes: ['HB'], measuredAt: '2026-12-15T03:40:00Z' },
        ]),
      ),
      [RESOLUTION]: [
        problem(422, 'QUALITY_PASSING_RUN_MISSING'),
        json({ ...acted, resolvedAt: '2026-12-15T05:00:00Z', version: 3 }),
      ],
    });
    const { user } = renderApp('/qc');

    const risk = within(await screen.findByRole('table', { name: 'Results at risk' }));
    expect(risk.getByRole('link', { name: '0000000017' })).toHaveAttribute('href', '/results/r1');
    expect(risk.getByRole('row', { name: /^0000000017 .* Validated 14-12-2026 12:30 PM$/ })).toBeInTheDocument();
    expect(risk.getByRole('row', { name: /^0000000025 .* Held by QC$/ })).toBeInTheDocument();

    const form = within(screen.getByRole('form', { name: 'Resolve the violation' }));
    await user.click(form.getByRole('button', { name: 'Resolve' }));
    expect(form.getByText('Say what the review of the validated results found.')).toBeInTheDocument();
    expect(api.sentTo(RESOLUTION)).toHaveLength(0);

    await user.type(form.getByRole('textbox', { name: /^Review of the results at risk/ }), 'Measured again: the same');
    await user.click(form.getByRole('button', { name: 'Resolve' }));
    expect(
      await form.findByText(
        'Run QC again for the parameters and levels that failed, and pass the rejection rules, before resolving the violation.',
      ),
    ).toBeInTheDocument();
    await user.click(form.getByRole('button', { name: 'Resolve' }));
    expect(
      await screen.findByText(
        'Violation resolved: results of Complete blood count from Haematology 1 can be validated again.',
      ),
    ).toBeInTheDocument();
    const sent = api.sentTo(RESOLUTION);
    expect(sent).toHaveLength(2);
    expect(sent[1]?.headers.get('If-Match')).toBe('"2"');
    expect(sent[1]?.body).toEqual({ resultsReview: 'Measured again: the same' });
  });

  it('charts a material in SDs from its target, lists the values, and takes a period of 93 days at most', async () => {
    const api = fakeApi({
      ...signedIn(technologistSession),
      ...qcPage(),
      [`GET ${LEVEY_JENNINGS_PATH}`]: json(
        leveyJenningsOf([
          { runId: 'r1', runAt: '2026-12-14T03:30:00Z', value: 13.1, mean: 13, sd: 0.2, z: 0.5, rules: [] },
          {
            runId: 'r2',
            runAt: '2026-12-15T03:30:00Z',
            value: 13.7,
            mean: 13,
            sd: 0.2,
            z: 3.5,
            rules: ['1-2s', '1-3s'],
          },
        ]),
      ),
    });
    const { user } = renderApp('/qc');

    expect(
      await screen.findByRole('img', {
        name: 'Haemoglobin of Complete blood count on Haematology 1, Haematology control, lot LOT-1, level 1, from 16-11-2026 to 15-12-2026',
      }),
    ).toBeInTheDocument();
    const values = within(screen.getByRole('table', { name: 'The values plotted' }));
    expect(values.getAllByRole('row')).toHaveLength(3);
    expect(values.getByText('+3.50')).toBeInTheDocument();
    const [asked] = api.sentTo(`GET ${LEVEY_JENNINGS_PATH}`);
    expect(Object.fromEntries(asked?.query ?? [])).toMatchObject({
      analyzerId: haematologyAnalyzer.id,
      testId: hgbMapping.testId,
      parameterCode: 'HB',
      materialId: qcLevel1.id,
    });

    const period = within(screen.getByRole('form', { name: 'Period' }));
    await user.clear(period.getByRole('textbox', { name: /^From/ }));
    await user.type(period.getByRole('textbox', { name: /^From/ }), '01-09-2026');
    await user.clear(period.getByRole('textbox', { name: /^Until/ }));
    await user.type(period.getByRole('textbox', { name: /^Until/ }), '15-12-2026');
    await user.click(period.getByRole('button', { name: 'Show' }));
    expect(period.getByText('Choose a period of 93 days or fewer.')).toBeInTheDocument();
  });

  it("[REQ-QUAL-014] lists the control values that couldn't be recorded with what each needs, records them once set up, and dismisses one", async () => {
    const waiting = {
      id: '6e7f8a9b-0c1d-4e2f-9a3b-5c6d7e8f9a0b',
      analyzer: hbTarget.analyzer,
      receivedAt: '2026-12-15T03:30:00Z',
      sampleId: 'QC-L2',
      code: 'HGB',
      value: '15.0',
      units: 'g/dL',
      status: 'waiting',
      waitingFor: 'control',
    };
    const dismissal = `POST ${QC_READINGS_PATH}/${waiting.id}/dismissal`;
    const api = fakeApi({
      ...signedIn(technologistSession),
      ...qcPage(),
      [`GET ${QC_READINGS_PATH}`]: [json({ items: [waiting] }), json({ items: [waiting] }), json({ items: [] })],
      [`POST ${QC_READINGS_PATH}/rereading`]: json({ recorded: 0, waiting: 1 }),
      [dismissal]: json({ ...waiting, status: 'dismissed' }),
    });
    const { user } = renderApp('/qc');

    const analyzer = within(await screen.findByRole('region', { name: haematologyAnalyzer.name }));
    expect(analyzer.getByText('Say which material this sample ID is, in QC set-up.')).toBeInTheDocument();
    await user.click(
      analyzer.getByRole('button', { name: `Record now: waiting values of ${haematologyAnalyzer.name}` }),
    );
    expect(
      await screen.findByText(`${haematologyAnalyzer.name}: values recorded 0, still waiting 1.`),
    ).toBeInTheDocument();
    expect(api.sentTo(`POST ${QC_READINGS_PATH}/rereading`)[0]?.body).toEqual({ analyzerId: haematologyAnalyzer.id });

    await user.click(await screen.findByRole('button', { name: 'Dismiss HGB of QC-L2' }));
    const form = within(screen.getByRole('form', { name: 'Dismiss HGB of QC-L2' }));
    await user.click(form.getByRole('button', { name: 'Dismiss' }));
    expect(form.getByText('Say why it is not recorded.')).toBeInTheDocument();
    await user.type(form.getByRole('textbox', { name: /^Reason/ }), 'Run by the service engineer');
    await user.click(form.getByRole('button', { name: 'Dismiss' }));
    expect(await screen.findByText('HGB of QC-L2 dismissed.')).toBeInTheDocument();
    expect(api.sentTo(dismissal)[0]?.body).toEqual({ reason: 'Run by the service engineer' });
  });

  it("isn't open to a lab whose plan doesn't include internal QC", async () => {
    fakeApi({ ...signedIn(technologistSession, { features: ['results.results'], limits: [] }), ...qcPage() });
    renderApp('/qc');

    expect(await screen.findByText(/plan doesn't include/i)).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'QC' })).not.toBeInTheDocument();
  });
});

describe('QC set-up', () => {
  /** The set-up page's reads, with [rules] chosen for the CBC. */
  function setUpPage(
    rules = { testId: hgbMapping.testId, rules: ['1-3s', '2-2s', 'R-4s', '4-1s', '10x'], chosen: false },
  ) {
    return {
      [`GET ${QC_MATERIALS_PATH}`]: json({ items: [qcLevel1] }),
      [`GET ${QC_CONTROL_IDS_PATH}`]: json({ items: [] }),
      [`GET ${QC_TARGETS_PATH}`]: json({ items: [hbTarget] }),
      [`GET ${ANALYZERS_PATH}`]: json({ items: [haematologyAnalyzer] }),
      [`GET ${ANALYZERS_PATH}/${haematologyAnalyzer.id}`]: json(
        analyzerDetails(haematologyAnalyzer, [{ ...hgbMapping, status: 'approved' }]),
      ),
      [`GET ${TESTS_PATH}`]: json({ items: [{ id: hgbMapping.testId, code: 'CBC', name: 'Complete blood count' }] }),
      [`GET ${QC_RULE_SETS_PATH}/${hgbMapping.testId}`]: json(rules),
      [`GET ${QC_REQUIREMENT_PATH}`]: json({ whenMissing: 'warn', withinHours: 24 }),
    };
  }

  it("is in a signatory's navigation, not the lab admin's", async () => {
    fakeApi({ ...signedIn(pathologistSession), ...setUpPage() });
    const { user } = renderApp('/');
    await user.click(await screen.findByRole('link', { name: 'QC set-up' }));
    expect(await screen.findByRole('heading', { name: 'QC set-up', level: 1 })).toBeInTheDocument();
  });

  it('hides set-up from the lab admin', async () => {
    fakeApi({ ...signedIn(adminSession), ...setUpPage() });
    renderApp('/qc-setup');
    expect(await screen.findByText(/permission/i)).toBeInTheDocument();
  });

  it('adds a control material once, with its expiry checked first', async () => {
    const added = { ...qcLevel1, id: '5d6e7f8a-9b0c-4d1e-8f2a-4b5c6d7e8f9a', level: 2, lot: 'LOT-2' };
    const api = fakeApi({
      ...signedIn(pathologistSession),
      ...setUpPage(),
      [`POST ${QC_MATERIALS_PATH}`]: json(added, 201),
    });
    const { user } = renderApp('/qc-setup');

    const form = within(await screen.findByRole('form', { name: 'Add material' }));
    await user.click(form.getByRole('button', { name: 'Add material' }));
    expect(form.getByText("Enter the material's name.")).toBeInTheDocument();
    expect(form.getByText('Enter a date from today, as DD-MM-YYYY.')).toBeInTheDocument();

    await user.type(form.getByRole('textbox', { name: /^Name/ }), 'Haematology control');
    await user.type(form.getByRole('textbox', { name: /^Lot/ }), 'LOT-2');
    await user.selectOptions(form.getByRole('combobox', { name: /^Level/ }), '2');
    await user.type(form.getByRole('textbox', { name: /^Expires on/ }), '31-03-2099');
    await user.click(form.getByRole('button', { name: 'Add material' }));

    expect(await screen.findByText('Haematology control, lot LOT-2, level 2 added.')).toBeInTheDocument();
    const [sent] = api.sentTo(`POST ${QC_MATERIALS_PATH}`);
    expect(sent?.headers.get('Idempotency-Key')).toMatch(UUID);
    expect(sent?.body).toEqual({ name: 'Haematology control', lot: 'LOT-2', level: 2, expiresOn: '2099-03-31' });
  });

  it('[REQ-QUAL-013] says which material an analyzer calls a control, and stops one', async () => {
    const control = { analyzer: hbTarget.analyzer, sampleId: 'QC-L1', material: qcLevel1 };
    const api = fakeApi({
      ...signedIn(pathologistSession),
      ...setUpPage(),
      [`PUT ${QC_CONTROL_IDS_PATH}`]: [json({ items: [control] }), json({ items: [] })],
    });
    const { user } = renderApp('/qc-setup');

    const form = within(await screen.findByRole('form', { name: 'Set sample ID' }));
    await user.click(form.getByRole('button', { name: 'Set sample ID' }));
    expect(form.getByText('Enter the sample ID.')).toBeInTheDocument();
    await user.type(form.getByRole('textbox', { name: /^Sample ID/ }), 'QC-L1');
    await user.click(form.getByRole('button', { name: 'Set sample ID' }));
    expect(await screen.findByText('QC-L1 saved.')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: `Stop using QC-L1 on ${haematologyAnalyzer.name}` }));
    expect(await screen.findByText('QC-L1 is no longer a control.')).toBeInTheDocument();
    expect(api.sentTo(`PUT ${QC_CONTROL_IDS_PATH}`).map((sent) => sent.body)).toEqual([
      { analyzerId: haematologyAnalyzer.id, sampleId: 'QC-L1', materialId: qcLevel1.id },
      { analyzerId: haematologyAnalyzer.id, sampleId: 'QC-L1' },
    ]);
  });

  it('sets a target for a parameter the analyzer measures by an approved mapping, saying how it was worked out', async () => {
    const api = fakeApi({
      ...signedIn(pathologistSession),
      ...setUpPage(),
      [`POST ${QC_TARGETS_PATH}`]: json(hbTarget, 201),
    });
    const { user } = renderApp('/qc-setup');

    const form = within(await screen.findByRole('form', { name: 'Set target' }));
    expect(await form.findByRole('option', { name: 'CBC: HB' })).toBeInTheDocument();
    await user.type(form.getByRole('textbox', { name: /^Mean/ }), '13.0');
    await user.type(form.getByRole('textbox', { name: /^SD/ }), '0');
    await user.click(form.getByRole('button', { name: 'Set target' }));
    expect(form.getByText('Enter a number above 0.')).toBeInTheDocument();
    expect(form.getByText('Say how the mean and SD were worked out.')).toBeInTheDocument();

    await user.clear(form.getByRole('textbox', { name: /^SD/ }));
    await user.type(form.getByRole('textbox', { name: /^SD/ }), '0.2');
    await user.type(form.getByRole('textbox', { name: /^How it was worked out/ }), '20 runs from 1 to 20 December');
    await user.click(form.getByRole('button', { name: 'Set target' }));

    expect(await screen.findByText('Target set.')).toBeInTheDocument();
    expect(api.sentTo(`POST ${QC_TARGETS_PATH}`)[0]?.body).toEqual({
      analyzerId: haematologyAnalyzer.id,
      testId: hgbMapping.testId,
      parameterCode: 'HB',
      materialId: qcLevel1.id,
      mean: 13,
      sd: 0.2,
      source: '20 runs from 1 to 20 December',
    });
  });

  it('chooses what happens to results without QC, over 1 to 168 hours [REQ-QUAL-017]', async () => {
    const api = fakeApi({
      ...signedIn(pathologistSession),
      ...setUpPage(),
      [`PUT ${QC_REQUIREMENT_PATH}`]: json({ whenMissing: 'hold', withinHours: 12 }),
    });
    const { user } = renderApp('/qc-setup');

    const form = within(await screen.findByRole('form', { name: 'Results without QC' }));
    expect(form.getByRole('radio', { name: 'Warn the bench' })).toBeChecked();
    await user.click(form.getByRole('radio', { name: 'Hold the results' }));
    const hours = form.getByRole('textbox', { name: 'QC counts for this many hours' });
    await user.clear(hours);
    await user.type(hours, '169');
    await user.click(form.getByRole('button', { name: 'Save' }));
    expect(form.getByText('Give a whole number from 1 to 168.')).toBeInTheDocument();
    await user.clear(hours);
    await user.type(hours, '12');
    await user.click(form.getByRole('button', { name: 'Save' }));

    expect(await form.findByText('Saved.')).toBeInTheDocument();
    expect(api.sentTo(`PUT ${QC_REQUIREMENT_PATH}`).map((sent) => sent.body)).toEqual([
      { whenMissing: 'hold', withinHours: 12 },
    ]);
  });

  it('saves the rejection rules a test uses, at least one', async () => {
    const api = fakeApi({
      ...signedIn(pathologistSession),
      ...setUpPage(),
      [`PUT ${QC_RULE_SETS_PATH}/${hgbMapping.testId}`]: json({
        testId: hgbMapping.testId,
        rules: ['1-3s', '2-2s'],
        chosen: true,
      }),
    });
    const { user } = renderApp('/qc-setup');

    const form = within(await screen.findByRole('form', { name: 'Rules each test uses' }));
    expect(form.getByText('Uses every rejection rule: none chosen yet.')).toBeInTheDocument();
    for (const rule of [/^1-3s/, /^2-2s/, /^R-4s/, /^4-1s/, /^10x/])
      await user.click(form.getByRole('checkbox', { name: rule }));
    await user.click(form.getByRole('button', { name: 'Save rules' }));
    expect(form.getByText('Choose at least one rule.')).toBeInTheDocument();

    await user.click(form.getByRole('checkbox', { name: /^2-2s/ }));
    await user.click(form.getByRole('checkbox', { name: /^1-3s/ }));
    await user.click(form.getByRole('button', { name: 'Save rules' }));

    expect(await form.findByText('Rules saved for Complete blood count.')).toBeInTheDocument();
    expect(api.sentTo(`PUT ${QC_RULE_SETS_PATH}/${hgbMapping.testId}`)[0]?.body).toEqual({ rules: ['1-3s', '2-2s'] });
  });
});
