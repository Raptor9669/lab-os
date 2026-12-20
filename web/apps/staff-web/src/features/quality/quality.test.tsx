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
  QC_MATERIALS_PATH,
  QC_RULE_SETS_PATH,
  QC_RUNS_PATH,
  QC_TARGETS_PATH,
  QC_VIOLATIONS_PATH,
  qcLevel1,
  qcRunOf,
  qcViolation,
  signedIn,
  technologistSession,
} from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;
const VIOLATION = qcViolation();
const RESOLUTION = `POST ${QC_VIOLATIONS_PATH}/${VIOLATION.id}/resolution`;
const TESTS_PATH = '/api/v1/catalog/tests';

/** The QC page's reads: [open] violations, the one current target, and an empty chart. */
function qcPage(open: unknown[] = []) {
  return {
    [`GET ${QC_VIOLATIONS_PATH}`]: json({ items: open }),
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

  it('resolves a violation with the corrective action, as the version seen, and shows why the server refused', async () => {
    const api = fakeApi({
      ...signedIn(pathologistSession),
      ...qcPage([VIOLATION]),
      [RESOLUTION]: [
        problem(422, 'QUALITY_PASSING_RUN_MISSING'),
        json({ ...VIOLATION, resolvedAt: '2026-12-15T04:00:00Z', correctiveAction: 'Recalibrated', version: 2 }),
      ],
    });
    const { user } = renderApp('/qc');

    const form = within(await screen.findByRole('form', { name: 'Corrective action' }));
    await user.click(form.getByRole('button', { name: 'Resolve' }));
    expect(form.getByText('Describe the corrective action.')).toBeInTheDocument();
    expect(api.sentTo(RESOLUTION)).toHaveLength(0);

    await user.type(form.getByRole('textbox', { name: /^Corrective action/ }), 'Recalibrated');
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
    expect(sent[1]?.headers.get('If-Match')).toBe('"1"');
    expect(sent[1]?.body).toEqual({ correctiveAction: 'Recalibrated' });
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
      [`GET ${QC_TARGETS_PATH}`]: json({ items: [hbTarget] }),
      [`GET ${ANALYZERS_PATH}`]: json({ items: [haematologyAnalyzer] }),
      [`GET ${ANALYZERS_PATH}/${haematologyAnalyzer.id}`]: json(
        analyzerDetails(haematologyAnalyzer, [{ ...hgbMapping, status: 'approved' }]),
      ),
      [`GET ${TESTS_PATH}`]: json({ items: [{ id: hgbMapping.testId, code: 'CBC', name: 'Complete blood count' }] }),
      [`GET ${QC_RULE_SETS_PATH}/${hgbMapping.testId}`]: json(rules),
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
