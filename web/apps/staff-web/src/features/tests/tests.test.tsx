import type { Test } from '@labos/api-client/catalog';
import { screen, within } from '@testing-library/react';
import type { UserEvent } from '@testing-library/user-event';
import { fakeApi, json, problem, type SentRequest } from '../../test/fake-api';
import {
  adminSession,
  approvedCbc,
  bloodGroup,
  cbcTest,
  deskSession,
  draftCbc,
  haemoglobin,
  pathologistSession,
  signedIn,
  TESTS_PATH,
  testSummaryOf,
} from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const CBC = cbcTest();
const TEST = `GET ${TESTS_PATH}/${CBC.id}`;
const CREATE = `POST ${TESTS_PATH}`;
const SAVE = `PUT ${TESTS_PATH}/${CBC.id}/draft`;
const REVIEW = `PUT ${TESTS_PATH}/${CBC.id}/draft/review`;
const SEARCH = 'GET /api/v1/catalog/base-tests';
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;

/** A test just added: its first version is a draft, and none is active. */
const newCbc: Test = {
  id: CBC.id,
  code: 'CBC',
  version: 1,
  draft: { ...draftCbc, number: 1 },
  versions: [{ number: 1, status: 'draft' }],
};

function group(name: string) {
  return within(screen.getByRole('group', { name }));
}

/** Fills in a CBC with haemoglobin, picked from the base catalogue, and one range for women. */
async function fillCbc(user: UserEvent) {
  await user.type(await screen.findByLabelText(/^Test code/), 'cbc');
  await user.type(screen.getByLabelText(/^Name/, { selector: 'input[name="name"]' }), 'Complete blood count');
  await user.selectOptions(screen.getByLabelText(/^Department/), 'Haematology');
  await user.selectOptions(screen.getByLabelText(/^Tube/), 'EDTA (lavender top)');
  await user.type(screen.getByLabelText(/^Routine turnaround/), '6');
  await user.type(screen.getByLabelText(/^Urgent turnaround/), '2');

  await user.click(group('Parameter 1').getByRole('button', { name: 'Choose base test: Parameter 1' }));
  await user.type(screen.getByLabelText('Search the base catalogue for Parameter 1'), 'haem');
  await user.click(await screen.findByRole('button', { name: 'Use Haemoglobin for Parameter 1' }));
  const parameter = group('Parameter 1');
  expect(parameter.getByLabelText(/^Code/)).toHaveValue('HB');
  expect(parameter.getByLabelText(/^Name/)).toHaveValue('Haemoglobin');
  await user.type(parameter.getByLabelText(/^Decimals/), '1');
  await user.click(parameter.getByRole('button', { name: 'Add range' }));

  const range = group('Range 1');
  await user.selectOptions(range.getByLabelText('Sex'), 'Female');
  await user.clear(range.getByLabelText('Age from'));
  await user.type(range.getByLabelText('Age from'), '18');
  await user.type(range.getByLabelText('Low'), '12');
  await user.type(range.getByLabelText('High'), '15.5');
  await user.type(range.getByLabelText(/^Source/), 'Placeholder source');
}

describe('the list of tests', () => {
  it('shows each test with its active version and any draft', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${TESTS_PATH}`]: json({ items: [testSummaryOf(cbcTest(draftCbc))] }),
    });

    renderApp('/tests');

    expect(await screen.findByRole('link', { name: 'CBC' })).toHaveAttribute('href', `/tests/${CBC.id}`);
    expect(screen.getByRole('link', { name: 'Tests and ranges' })).toHaveAttribute('aria-current', 'page');
    const row = within(screen.getByRole('row', { name: /CBC/ }));
    expect(row.getByText('Complete blood count')).toBeInTheDocument();
    expect(row.getByText('Version 1')).toBeInTheDocument();
    expect(row.getByText('Awaiting approval')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'New test' })).toHaveAttribute('href', '/tests/new');
    expect(api.unexpected).toEqual([]);
  });

  it("isn't for staff without the permission", async () => {
    fakeApi({ ...signedIn(deskSession) });

    renderApp('/tests');

    expect(await screen.findByText("You don't have permission to do this. Ask your lab admin.")).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Tests and ranges' })).not.toBeInTheDocument();
  });
});

describe('adding a test', () => {
  it('sends the version once, with ages in days, and opens the new test', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [SEARCH]: json({ items: [haemoglobin] }),
      [CREATE]: json(newCbc, 201),
    });

    const { user } = renderApp('/tests/new');
    await fillCbc(user);
    await user.click(screen.getByRole('button', { name: 'Save draft' }));

    expect(
      await screen.findByText("CBC added. Its first version waits for the pathologist's approval."),
    ).toBeInTheDocument();
    const [sent] = api.sentTo(CREATE);
    expect(api.sentTo(CREATE)).toHaveLength(1);
    expect(sent?.headers.get('Idempotency-Key')).toMatch(UUID);
    expect(sent?.body).toEqual({
      code: 'CBC',
      version: {
        name: 'Complete blood count',
        department: 'haematology',
        tube: 'edta',
        turnaroundHours: { routine: 6, urgent: 2 },
        sensitive: false,
        parameters: [
          {
            code: 'HB',
            name: 'Haemoglobin',
            baseTest: 'HB',
            decimals: 1,
            ranges: [{ sex: 'female', ageFromDays: 6575, low: 12, high: 15.5, source: 'Placeholder source' }],
          },
        ],
      },
    });
    expect(screen.getByRole('heading', { name: 'Draft: version 1' })).toBeInTheDocument();
    expect(screen.getByText("No version is approved yet, so the test can't be ordered.")).toBeInTheDocument();
  });

  it('marks what the form can check itself, and sends nothing', async () => {
    const api = fakeApi({ ...signedIn(adminSession) });

    const { user } = renderApp('/tests/new');
    await user.click(await screen.findByRole('button', { name: 'Save draft' }));

    expect(
      await screen.findByText('Use up to 16 letters, digits and hyphens, starting with a letter or digit.'),
    ).toBeInTheDocument();
    expect(screen.getByText('Give a whole number of hours, from 1 to 720.')).toBeInTheDocument();
    expect(group('Parameter 1').getByText('Choose the base test this parameter is.')).toBeInTheDocument();
    expect(api.sentTo(CREATE)).toEqual([]);
  });

  it("shows the server's reasons at the fields it names", async () => {
    fakeApi({
      ...signedIn(adminSession),
      [SEARCH]: json({ items: [haemoglobin] }),
      [CREATE]: problem(400, 'CATALOG_TEST_INVALID', [
        { field: 'parameters[0].ranges[0]', code: 'Overlap' },
        { field: 'parameters[0].ranges[0].high', code: 'Decimals' },
      ]),
    });

    const { user } = renderApp('/tests/new');
    await fillCbc(user);
    await user.click(screen.getByRole('button', { name: 'Save draft' }));

    expect(await screen.findByText('Some fields of the test need fixing. Nothing was saved.')).toBeInTheDocument();
    const range = group('Range 1');
    expect(
      range.getByText('This range overlaps another for the same patients. Make the ages or sexes distinct.'),
    ).toBeInTheDocument();
    expect(range.getByText('This has more decimals than the parameter is reported to.')).toBeInTheDocument();
    expect(range.getByLabelText('High')).toHaveAttribute('aria-invalid', 'true');
  });
});

describe('a parameter without a unit (ADR-067)', () => {
  it('is entered from an answer list, each answer marked abnormal or not, or as a narrative', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [SEARCH]: json({ items: [bloodGroup] }),
      [CREATE]: json(newCbc, 201),
    });
    const { user } = renderApp('/tests/new');
    await user.type(await screen.findByLabelText(/^Test code/), 'card');
    await user.type(screen.getByLabelText(/^Name/, { selector: 'input[name="name"]' }), 'Rapid card');
    await user.selectOptions(screen.getByLabelText(/^Department/), 'Haematology');
    await user.selectOptions(screen.getByLabelText(/^Tube/), 'EDTA (lavender top)');
    await user.type(screen.getByLabelText(/^Routine turnaround/), '1');
    await user.click(group('Parameter 1').getByRole('button', { name: 'Choose base test: Parameter 1' }));
    await user.type(screen.getByLabelText('Search the base catalogue for Parameter 1'), 'abo');
    await user.click(await screen.findByRole('button', { name: 'Use ABO blood group for Parameter 1' }));

    const parameter = group('Parameter 1');
    await user.click(parameter.getByRole('radio', { name: 'From an answer list' }));
    await user.type(parameter.getByLabelText(/^Answer 1/), 'Positive');
    await user.click(parameter.getByRole('checkbox', { name: 'Abnormal: answer 1' }));
    await user.type(parameter.getByLabelText(/^Answer 2/), 'positive');
    await user.click(screen.getByRole('button', { name: 'Save draft' }));
    expect(await parameter.findByText('Another answer has this label.')).toBeInTheDocument();
    await user.clear(parameter.getByLabelText(/^Answer 2/));
    await user.type(parameter.getByLabelText(/^Answer 2/), 'Negative');
    await user.click(screen.getByRole('button', { name: 'Save draft' }));

    expect(await screen.findByText(/CBC added/)).toBeInTheDocument();
    expect((api.sentTo(CREATE)[0]?.body as { version: { parameters: unknown[] } }).version.parameters).toEqual([
      {
        code: 'ABO',
        name: 'ABO blood group',
        baseTest: 'ABO',
        ranges: [],
        answers: [
          { label: 'Positive', abnormal: true },
          { label: 'Negative', abnormal: false },
        ],
      },
    ]);
  });
});

describe('reflex rules (ADR-112)', () => {
  const ft4 = { ...testSummaryOf(CBC), id: '6a7b8c9d-0e1f-4a2b-8c3d-4e5f60718293', code: 'FT4', name: 'Free T4' };

  it("name another of the lab's tests, never the test itself, and say when to add it [REQ-CATL-014]", async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [SEARCH]: json({ items: [haemoglobin] }),
      [`GET ${TESTS_PATH}`]: json({ items: [testSummaryOf(CBC), ft4] }),
      [CREATE]: json(newCbc, 201),
    });
    const { user } = renderApp('/tests/new');
    await fillCbc(user);
    await user.click(group('Parameter 1').getByRole('button', { name: 'Add a reflex test' }));
    const rule = group('Reflex test 1');
    await rule.findByRole('option', { name: 'FT4 · Free T4' });
    expect(rule.queryByRole('option', { name: /^CBC/ })).not.toBeInTheDocument();
    await user.selectOptions(rule.getByLabelText(/^Test to add/), 'FT4 · Free T4');
    await user.selectOptions(rule.getByLabelText('When'), 'The value is under or over a limit');
    await user.type(rule.getByLabelText(/^Under/), '9.5');
    await user.type(rule.getByLabelText(/^Source/), 'Placeholder source');
    await user.click(screen.getByRole('button', { name: 'Save draft' }));

    expect(await screen.findByText(/CBC added/)).toBeInTheDocument();
    expect(
      (api.sentTo(CREATE)[0]?.body as { version: { parameters: { reflexes: unknown }[] } }).version.parameters[0]
        ?.reflexes,
    ).toEqual([{ testId: ft4.id, whenAbnormal: false, below: 9.5, source: 'Placeholder source' }]);
  });

  it('offer the units a count can be printed in, and none for another unit [REQ-CATL-016]', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [SEARCH]: json({ items: [{ ...haemoglobin, unit: '10*3/uL', displayUnits: ['lakhs/cumm', 'cells/cumm'] }] }),
      [`GET ${TESTS_PATH}`]: json({ items: [testSummaryOf(CBC)] }),
      [CREATE]: json(newCbc, 201),
    });
    const { user } = renderApp('/tests/new');
    await fillCbc(user);
    const unit = group('Parameter 1').getByLabelText('Unit on the report');
    expect(
      within(unit)
        .getAllByRole('option')
        .map((option) => option.textContent),
    ).toEqual(['10³/µL', 'lakhs/cumm', 'cells/cumm']);
    await user.selectOptions(unit, 'lakhs/cumm');
    await user.click(screen.getByRole('button', { name: 'Save draft' }));

    expect(await screen.findByText(/CBC added/)).toBeInTheDocument();
    expect(api.sentTo(CREATE)[0]?.body).toMatchObject({ version: { parameters: [{ displayUnit: 'lakhs/cumm' }] } });
  });

  it('read with the version they were approved in [REQ-CATL-014]', async () => {
    const reflexes = [
      {
        testId: ft4.id,
        testCode: 'FT4',
        testName: 'Free T4',
        whenAbnormal: false,
        below: 9.5,
        source: 'Placeholder source',
      },
    ];
    fakeApi({
      ...signedIn(adminSession),
      [TEST]: json(CBC),
      [`GET ${TESTS_PATH}/${CBC.id}/versions/1`]: json({
        ...approvedCbc,
        parameters: approvedCbc.parameters.map((parameter) => ({ ...parameter, reflexes })),
      }),
    });
    renderApp(`/tests/${CBC.id}/versions/1`);

    expect(await screen.findByText(/^Reflex test: Free T4 when under 9\.5 g\/dL/)).toBeInTheDocument();
  });
});

describe('retiring a test', () => {
  const RETIRE = `PUT ${TESTS_PATH}/${CBC.id}/retirement`;

  it('asks once, stops it being ordered, and lets the lab do it again [REQ-CATL-020]', async () => {
    const retired: Test = { ...CBC, version: 4, retiredAt: '2026-12-14T06:00:00Z' };
    const api = fakeApi({
      ...signedIn(adminSession),
      [TEST]: json(CBC),
      [RETIRE]: ({ body }: SentRequest) =>
        json((body as { retired: boolean }).retired ? retired : { ...CBC, version: 5 }),
    });
    const { user } = renderApp(`/tests/${CBC.id}`);

    await user.click(await screen.findByRole('button', { name: 'Stop doing this test' }));
    expect(screen.getByText(/^CBC can't be ordered any more/)).toBeInTheDocument();
    expect(api.sentTo(RETIRE)).toEqual([]);
    await user.click(screen.getByRole('button', { name: 'Stop doing it' }));

    expect(await screen.findByText(/^The lab stopped doing this test on/)).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Do this test again' }));
    expect(await screen.findByText('CBC can be ordered again.')).toBeInTheDocument();
    expect(api.sentTo(RETIRE).map((sent) => [sent.headers.get('If-Match'), sent.body])).toEqual([
      ['"2"', { retired: true }],
      ['"4"', { retired: false }],
    ]);
  });
});

describe("the pathologist's review", () => {
  it('approves the draft against the version of the test shown, with a note', async () => {
    const approved: Test = {
      ...CBC,
      version: 4,
      active: { ...draftCbc, status: 'approved', approvedAt: '2026-12-14T06:00:00Z', approvedBy: 'Pathologist Tester' },
      versions: [
        { number: 2, status: 'approved', approvedAt: '2026-12-14T06:00:00Z' },
        { number: 1, status: 'approved', approvedAt: '2026-12-10T05:00:00Z' },
      ],
    };
    const api = fakeApi({ ...signedIn(pathologistSession), [TEST]: json(cbcTest(draftCbc)), [REVIEW]: json(approved) });

    const { user } = renderApp(`/tests/${CBC.id}`);
    const draft = within(await screen.findByRole('region', { name: 'Draft: version 2' }));
    expect(draft.getByText('Female, 18 years and over: 12.0 – 15.5 g/dL')).toBeInTheDocument();
    expect(draft.getByText('Any sex, under 6 months: 9.5 g/dL and above')).toBeInTheDocument();
    expect(draft.getAllByText('Reported as text')).toHaveLength(1);
    await user.click(draft.getByRole('button', { name: 'Approve' }));
    await user.type(draft.getByLabelText(/^Note/), 'Checked against the kit insert');
    await user.click(draft.getByRole('button', { name: 'Approve version 2' }));

    expect(await screen.findByText('Version 2 approved. It is active from now.')).toBeInTheDocument();
    const [sent] = api.sentTo(REVIEW);
    expect(sent?.headers.get('If-Match')).toBe('"3"');
    expect(sent?.body).toEqual({ decision: 'approve', note: 'Checked against the kit insert' });
    expect(screen.queryByRole('region', { name: 'Draft: version 2' })).not.toBeInTheDocument();
  });

  it('asks why it is right that some patients have no range before approving [REQ-CATL-017]', async () => {
    const adultsOnly: Test = cbcTest({
      ...draftCbc,
      parameters: draftCbc.parameters.map((parameter, index) =>
        index === 0 ? { ...parameter, rangeGaps: [{ sex: 'male', ageFromDays: 0, ageToDays: 6575 }] } : parameter,
      ),
    });
    const api = fakeApi({ ...signedIn(pathologistSession), [TEST]: json(adultsOnly), [REVIEW]: json(CBC) });

    const { user } = renderApp(`/tests/${CBC.id}`);
    const draft = within(await screen.findByRole('region', { name: 'Draft: version 2' }));
    expect(draft.getByText('No range for:')).toBeInTheDocument();
    expect(draft.getByText('Male, under 18 years')).toBeInTheDocument();
    await user.click(draft.getByRole('button', { name: 'Approve' }));
    await user.click(draft.getByRole('button', { name: 'Approve version 2' }));
    expect(draft.getByText('Give a reason.')).toBeInTheDocument();
    expect(api.sentTo(REVIEW)).toEqual([]);

    await user.type(draft.getByLabelText(/^Why is it right that some patients have no range/), 'Adults only here');
    await user.click(draft.getByRole('button', { name: 'Approve version 2' }));
    expect(await screen.findByText('Version 2 approved. It is active from now.')).toBeInTheDocument();
    expect(api.sentTo(REVIEW)[0]?.body).toEqual({ decision: 'approve', rangeGapsReason: 'Adults only here' });
  });

  it('rejects only with a reason, which stays with the draft', async () => {
    const rejected = cbcTest({
      ...draftCbc,
      status: 'rejected',
      rejectedAt: '2026-12-14T06:00:00Z',
      rejectedBy: 'Pathologist Tester',
      reviewNote: 'Add the paediatric ranges',
    });
    const api = fakeApi({
      ...signedIn(pathologistSession),
      [TEST]: json(cbcTest(draftCbc)),
      [REVIEW]: json({ ...rejected, version: 4 }),
    });

    const { user } = renderApp(`/tests/${CBC.id}`);
    const draft = within(await screen.findByRole('region', { name: 'Draft: version 2' }));
    await user.click(draft.getByRole('button', { name: 'Reject' }));
    await user.click(draft.getByRole('button', { name: 'Reject draft' }));
    expect(draft.getByText('Give a reason.')).toBeInTheDocument();
    expect(api.sentTo(REVIEW)).toEqual([]);

    await user.type(draft.getByLabelText(/^Why reject this draft/), 'Add the paediatric ranges');
    await user.click(draft.getByRole('button', { name: 'Reject draft' }));

    expect(await screen.findByText('Draft rejected. The reason is shown with it.')).toBeInTheDocument();
    expect(api.sentTo(REVIEW)[0]?.body).toEqual({ decision: 'reject', note: 'Add the paediatric ranges' });
    expect(screen.getByText('Reason: Add the paediatric ranges')).toBeInTheDocument();
    expect(screen.getByText('Save the draft again before it can be approved.')).toBeInTheDocument();
  });

  it('is for the pathologist only', async () => {
    fakeApi({ ...signedIn(adminSession), [TEST]: json(cbcTest(draftCbc)) });

    renderApp(`/tests/${CBC.id}`);

    expect(await screen.findByRole('link', { name: 'Edit draft' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Approve' })).not.toBeInTheDocument();
  });
});

describe('changing a test', () => {
  it('starts a draft from the active version, with ages as they were typed', async () => {
    const api = fakeApi({ ...signedIn(adminSession), [TEST]: json(CBC), [SAVE]: json(cbcTest(draftCbc)) });

    const { user } = renderApp(`/tests/${CBC.id}/draft`);
    expect(await screen.findByRole('heading', { name: 'Change CBC' })).toBeInTheDocument();
    expect(
      screen.getByText(
        'This starts version 2 from the active version. Version 1 stays active until the pathologist approves the change.',
      ),
    ).toBeInTheDocument();
    expect(group('Range 1').getByLabelText('Age from')).toHaveValue('18');
    expect(group('Range 1').getByLabelText(/^Unit/, { selector: `select[name$="fromUnit"]` })).toHaveValue('years');
    expect(group('Range 3').getByLabelText(/^Age under/)).toHaveValue('6');
    expect(group('Range 3').getByLabelText(/^Unit/, { selector: `select[name$="toUnit"]` })).toHaveValue('months');
    const name = screen.getByLabelText(/^Name/, { selector: 'input[name="name"]' });
    await user.clear(name);
    await user.type(name, 'CBC with haemoglobin');
    await user.click(screen.getByRole('button', { name: 'Save draft' }));

    expect(await screen.findByText("Draft saved. It waits for the pathologist's approval.")).toBeInTheDocument();
    const [sent] = api.sentTo(SAVE);
    expect(sent?.headers.get('If-Match')).toBe('"2"');
    const body = sent?.body as { name: string; parameters: { ranges: unknown[] }[] };
    expect(body.name).toBe('CBC with haemoglobin');
    // Every range goes back in days exactly as it came.
    expect(body.parameters[0]?.ranges).toEqual(approvedCbc.parameters[0]?.ranges);
    expect(body.parameters[1]).toEqual({ code: 'ABO', name: 'Blood group', baseTest: 'ABO', ranges: [] });
  });

  it('loads the test again when someone changed it meanwhile', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [TEST]: [json(CBC), json(cbcTest(draftCbc))],
      [SAVE]: problem(412, 'PLATFORM_STALE_VERSION'),
    });

    const { user } = renderApp(`/tests/${CBC.id}/draft`);
    await user.click(await screen.findByRole('button', { name: 'Save draft' }));
    expect(
      await screen.findByText('Someone changed this after you opened it. Reload to see their changes.'),
    ).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Try again' }));

    expect(await screen.findByRole('heading', { name: 'Edit the draft of CBC' })).toBeInTheDocument();
    expect(screen.getByLabelText(/^Name/, { selector: 'input[name="name"]' })).toHaveValue('CBC with haemoglobin');
    expect(api.sentTo(TEST)).toHaveLength(2);
  });
});

describe('one version', () => {
  it('shows a version as it was approved', async () => {
    fakeApi({
      ...signedIn(adminSession),
      [TEST]: json(CBC),
      [`GET ${TESTS_PATH}/${CBC.id}/versions/1`]: json(approvedCbc),
    });

    renderApp(`/tests/${CBC.id}/versions/1`);

    expect(await screen.findByRole('heading', { name: 'CBC · Version 1' })).toBeInTheDocument();
    expect(screen.getByText(/^Approved by Pathologist Tester on /)).toBeInTheDocument();
    expect(screen.getByText('Routine 6 hours, urgent 2 hours')).toBeInTheDocument();
  });
});
