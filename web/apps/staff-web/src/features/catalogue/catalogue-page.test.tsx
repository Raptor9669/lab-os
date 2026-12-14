import { screen, waitFor, within } from '@testing-library/react';
import type { UserEvent } from '@testing-library/user-event';
import { fakeApi, json, problem } from '../../test/fake-api';
import {
  adminSession,
  deskSession,
  fastingGlucose,
  lisEntitlements,
  MAPPINGS_PATH,
  mappingPage,
  pathologistSession,
  randomGlucose,
  signedIn,
  suggestedMapping,
  unmappedTest,
} from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const LIST = `GET ${MAPPINGS_PATH}`;
const IMPORT = 'POST /api/v1/catalog/test-list-imports';
const SEARCH = 'GET /api/v1/catalog/base-tests';
const REVIEW = `PUT ${MAPPINGS_PATH}/${suggestedMapping.id}/review`;
const PROPOSE = `PUT ${MAPPINGS_PATH}/${unmappedTest.id}/proposal`;
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;
const TEST_LIST = 'code,name\nFBS01,Glucose fasting\nSUG02,Sugar (PP)\n';

async function chooseFile(user: UserEvent, contents: string) {
  const input = await screen.findByLabelText('Test list (CSV)');
  await user.upload(input, new File([contents], 'tests.csv', { type: 'text/csv' }));
}

async function rowOf(labCode: string) {
  return within(await screen.findByRole('row', { name: (name) => name.includes(labCode) }));
}

describe('importing a test list', () => {
  it('sends the file once and shows what it added', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [LIST]: [json(mappingPage([])), json(mappingPage([unmappedTest], { unmapped: 1, proposed: 1 }))],
      [IMPORT]: json({ added: 2, renamed: 0, unchanged: 0, suggested: 1 }),
    });

    const { user } = renderApp('/catalogue');
    expect(await screen.findByText('No tests yet. Import your test list to start.')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Test catalogue' })).toHaveAttribute('aria-current', 'page');
    await chooseFile(user, TEST_LIST);
    await user.click(screen.getByRole('button', { name: 'Import' }));

    expect(
      await screen.findByText(
        'Imported: 2 new, 0 renamed, 0 unchanged. A base test was suggested for 1 from an exact name match.',
      ),
    ).toBeInTheDocument();
    expect(await screen.findByText('Sugar (PP)')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'To map 1' })).toHaveAttribute('aria-pressed', 'true');
    const [sent] = api.sentTo(IMPORT);
    expect(api.sentTo(IMPORT)).toHaveLength(1);
    expect(sent?.headers.get('Idempotency-Key')).toMatch(UUID);
    expect(sent?.body).toEqual({ csv: TEST_LIST });
    expect(api.unexpected).toEqual([]);
  });

  it('loads the list again when the import finishes before the first load does', async () => {
    let finishFirstLoad: (response: Response) => void = () => undefined;
    const firstLoad = new Promise<Response>((resolve) => {
      finishFirstLoad = resolve;
    });
    const api = fakeApi({
      ...signedIn(adminSession),
      [LIST]: [() => firstLoad, json(mappingPage([unmappedTest], { unmapped: 1 }))],
      [IMPORT]: json({ added: 1, renamed: 0, unchanged: 0, suggested: 0 }),
    });

    const { user } = renderApp('/catalogue');
    await chooseFile(user, TEST_LIST);
    await user.click(screen.getByRole('button', { name: 'Import' }));
    expect(await screen.findByText(/^Imported: 1 new/)).toBeInTheDocument();
    // The first load read the list before the import committed.
    finishFirstLoad(json(mappingPage([])));

    expect(await screen.findByText(unmappedTest.labName)).toBeInTheDocument();
    expect(api.sentTo(LIST)).toHaveLength(2);
  });

  it('lists what to fix when the server refuses the file', async () => {
    fakeApi({
      ...signedIn(adminSession),
      [LIST]: json(mappingPage([])),
      [IMPORT]: problem(400, 'CATALOG_TEST_LIST_INVALID', [
        { field: 'rows[3].code', code: 'Size' },
        { field: 'rows[5].code', code: 'Duplicate' },
        { field: 'name', code: 'Required' },
      ]),
    });

    const { user } = renderApp('/catalogue');
    await chooseFile(user, TEST_LIST);
    await user.click(screen.getByRole('button', { name: 'Import' }));

    expect(
      await screen.findByText('Some rows of the test list need fixing. Nothing was imported.'),
    ).toBeInTheDocument();
    expect(screen.getByText('Row 3: give a code of up to 64 characters.')).toBeInTheDocument();
    expect(screen.getByText('Row 5: this code is already in an earlier row.')).toBeInTheDocument();
    expect(screen.getByText('The header row needs a column named name.')).toBeInTheDocument();
  });

  it("won't send a file larger than the server takes", async () => {
    const api = fakeApi({ ...signedIn(adminSession), [LIST]: json(mappingPage([])) });

    const { user } = renderApp('/catalogue');
    await chooseFile(user, 'x'.repeat(1_000_001));

    expect(screen.getByText('The file is too large. Keep it under 1 MB.')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Import' })).toBeDisabled();
    expect(api.sentTo(IMPORT)).toEqual([]);
  });
});

describe('mapping tests', () => {
  it('lets the pathologist approve a proposal, with the version they saw', async () => {
    const api = fakeApi({
      ...signedIn(pathologistSession),
      [LIST]: [json(mappingPage([suggestedMapping], { proposed: 1 })), json(mappingPage([], { approved: 1 }))],
      [REVIEW]: json({ ...suggestedMapping, status: 'approved', version: 2 }),
    });

    const { user } = renderApp('/catalogue');
    const row = await rowOf('FBS01');
    expect(screen.getByRole('button', { name: 'Awaiting approval 1' })).toHaveAttribute('aria-pressed', 'true');
    expect(row.getByText('Suggested from the name')).toBeInTheDocument();
    expect(row.getByText(/LOINC 1558-6 · Plasma specimen/)).toBeInTheDocument();
    await user.click(row.getByRole('button', { name: 'Approve the mapping of Glucose fasting' }));

    expect(await screen.findByText('Glucose fasting: mapping approved.')).toHaveFocus();
    expect(await screen.findByText('Nothing is waiting for approval.')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Approved 1' })).toBeInTheDocument();
    const [sent] = api.sentTo(REVIEW);
    expect(sent?.headers.get('If-Match')).toBe('"1"');
    expect(sent?.body).toEqual({ decision: 'approve' });
    expect(api.unexpected).toEqual([]);
  });

  it('asks the pathologist why before rejecting', async () => {
    const api = fakeApi({
      ...signedIn(pathologistSession),
      [LIST]: json(mappingPage([suggestedMapping], { proposed: 1 })),
      [REVIEW]: json({ ...suggestedMapping, status: 'rejected', reviewNote: 'Fasting not recorded', version: 2 }),
    });

    const { user } = renderApp('/catalogue');
    await user.click(await screen.findByRole('button', { name: 'Reject the mapping of Glucose fasting' }));
    const reason = screen.getByRole('textbox', { name: 'Why reject this mapping?' });
    expect(reason).toHaveFocus();
    await user.click(screen.getByRole('button', { name: 'Reject mapping' }));
    expect(screen.getByText('Give a reason.')).toBeInTheDocument();
    expect(api.sentTo(REVIEW)).toEqual([]);

    await user.type(reason, '  Fasting not recorded ');
    await user.click(screen.getByRole('button', { name: 'Reject mapping' }));

    expect(await screen.findByText('Glucose fasting: mapping rejected.')).toBeInTheDocument();
    expect(api.sentTo(REVIEW)[0]?.body).toEqual({ decision: 'reject', note: 'Fasting not recorded' });
  });

  it('lets an admin propose a base test found by name, or none', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [LIST]: json(mappingPage([unmappedTest], { unmapped: 1 })),
      [SEARCH]: json({ items: [fastingGlucose, randomGlucose] }),
      [PROPOSE]: json({ ...unmappedTest, status: 'proposed', baseTest: randomGlucose, version: 2 }),
    });

    const { user } = renderApp('/catalogue');
    await user.click(await screen.findByRole('button', { name: 'Propose a base test for Sugar (PP)' }));
    const search = screen.getByRole('searchbox', { name: 'Search the base catalogue for Sugar (PP)' });
    expect(search).toHaveFocus();
    expect(screen.queryByRole('button', { name: 'Approve the mapping of Sugar (PP)' })).not.toBeInTheDocument();
    await user.type(search, 'glucose');
    await user.click(await screen.findByRole('button', { name: 'Use Glucose random for Sugar (PP)' }));

    expect(await screen.findByText('Sugar (PP): proposal sent for approval.')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Propose a base test for Sugar (PP)' }));
    await user.click(screen.getByRole('button', { name: 'Not in the base catalogue' }));

    await waitFor(() => {
      expect(api.sentTo(PROPOSE)).toHaveLength(2);
    });
    const [found, none] = api.sentTo(PROPOSE);
    expect(found?.headers.get('If-Match')).toBe('"1"');
    expect(found?.body).toEqual({ baseTestCode: 'GLU-R' });
    expect(none?.body).toEqual({});
    expect(api.unexpected).toEqual([]);
  });

  it('shows a change someone else made, instead of overwriting it', async () => {
    const api = fakeApi({
      ...signedIn(pathologistSession),
      [LIST]: json(mappingPage([suggestedMapping], { proposed: 1 })),
      [REVIEW]: problem(412, 'PLATFORM_STALE_VERSION'),
    });

    const { user } = renderApp('/catalogue');
    await user.click(await screen.findByRole('button', { name: 'Approve the mapping of Glucose fasting' }));

    expect(
      await screen.findByText('Someone changed this after you opened it. Reload to see their changes.'),
    ).toBeInTheDocument();
    await waitFor(() => {
      expect(api.sentTo(LIST)).toHaveLength(2);
    });
  });

  it('shows the mappings to someone who may only look', async () => {
    fakeApi({
      ...signedIn({ ...deskSession, permissions: ['catalog.mapping.view'] }),
      [LIST]: json(mappingPage([suggestedMapping], { proposed: 1 })),
    });

    renderApp('/catalogue');

    expect(await screen.findByText('FBS01')).toBeInTheDocument();
    expect(screen.queryByLabelText('Test list (CSV)')).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Propose a base test for Glucose fasting' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Approve the mapping of Glucose fasting' })).not.toBeInTheDocument();
  });

  it("is left out for a lab whose plan doesn't include it", async () => {
    fakeApi(signedIn(adminSession, { ...lisEntitlements, features: ['identity.patients'] }));

    renderApp('/catalogue');

    expect(
      await screen.findByText("Your lab's plan doesn't include this. Ask your lab admin about upgrading."),
    ).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Test catalogue' })).not.toBeInTheDocument();
  });
});
