import type { Panel, TestSummary } from '@labos/api-client/catalog';
import { screen, within } from '@testing-library/react';
import { fakeApi, json, problem } from '../../test/fake-api';
import { aboRate, adminSession, cbcRate, deskSession, signedIn, TESTS_PATH } from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const PANELS_PATH = '/api/v1/catalog/panels';
const CREATE = `POST ${PANELS_PATH}`;
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;

/** An invented panel of the CBC and the blood group (ADR-113). */
const bloodPanel: Panel = {
  id: '6f7a8b9c-0d1e-4f2a-8b3c-4d5e6f7a8b9c',
  code: 'BLD',
  name: 'Fixture blood panel',
  status: 'active',
  tests: [
    { testId: cbcRate.testId, code: 'CBC', name: 'Complete blood count' },
    { testId: aboRate.testId, code: 'ABO', name: 'Blood group' },
  ],
  orderable: true,
  version: 0,
};

const labTests: TestSummary[] = [
  { id: cbcRate.testId, code: 'CBC', name: 'Complete blood count', activeVersion: 1 },
  { id: aboRate.testId, code: 'ABO', name: 'Blood group', activeVersion: 2 },
  {
    id: '7a8b9c0d-1e2f-4a3b-8c4d-5e6f7a8b9c0d',
    code: 'ESR',
    name: 'Erythrocyte sedimentation rate',
    draftStatus: 'draft',
  },
];

describe('the panels', () => {
  it('lists each panel with its tests, and offers the admin a new one [REQ-CATL-015]', async () => {
    fakeApi({
      ...signedIn(adminSession),
      [`GET ${PANELS_PATH}`]: json({
        items: [bloodPanel, { ...bloodPanel, id: 'x', code: 'OLD', status: 'retired' }],
      }),
    });

    renderApp('/panels');

    const row = within(await screen.findByRole('row', { name: /BLD Fixture blood panel/ }));
    expect(row.getByText('CBC, ABO')).toBeInTheDocument();
    expect(row.getByText('In use')).toBeInTheDocument();
    expect(within(screen.getByRole('row', { name: /OLD/ })).getByText('Retired')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'New panel' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Panels' })).toHaveAttribute('aria-current', 'page');
  });

  it("aren't shown to staff who can't see the lab's tests [REQ-CATL-015]", async () => {
    fakeApi({ ...signedIn(deskSession) });
    renderApp('/');

    await screen.findByRole('link', { name: 'Patients' });
    expect(screen.queryByRole('link', { name: 'Panels' })).not.toBeInTheDocument();
  });
});

describe('making a panel', () => {
  it('takes approved tests only, asks for at least 2, and makes it once [REQ-CATL-015]', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${TESTS_PATH}`]: json({ items: labTests }),
      [CREATE]: json(bloodPanel, 201),
      [`GET ${PANELS_PATH}/${bloodPanel.id}`]: json(bloodPanel),
    });
    const { user } = renderApp('/panels/new');

    await user.type(await screen.findByLabelText(/^Code/), 'bld');
    await user.type(screen.getByLabelText(/^Heading on the report/), 'Fixture blood panel');
    const finder = screen.getByRole('searchbox', { name: 'Add a test' });
    await user.type(finder, 'ESR');
    expect(screen.queryByRole('button', { name: 'Add ESR' })).not.toBeInTheDocument();
    await user.clear(finder);
    await user.type(finder, 'CBC{Enter}');
    await user.click(screen.getByRole('button', { name: 'Make panel' }));
    expect(screen.getByText('Choose 2 to 30 tests.')).toBeInTheDocument();
    expect(api.sentTo(CREATE)).toEqual([]);

    await user.type(finder, 'blood gr');
    await user.click(screen.getByRole('button', { name: 'Add ABO' }));
    expect(screen.getByRole('heading', { name: '2 tests' })).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Make panel' }));

    expect(await screen.findByText('BLD is made. The desk can now choose it on a new visit.')).toBeInTheDocument();
    const [sent] = api.sentTo(CREATE);
    expect(sent?.headers.get('Idempotency-Key')).toMatch(UUID);
    expect(sent?.body).toEqual({ code: 'bld', name: 'Fixture blood panel', testIds: [cbcRate.testId, aboRate.testId] });
    expect(screen.getByRole('cell', { name: 'Blood group' })).toBeInTheDocument();
  });

  it('shows a code already in use at its field [REQ-CATL-015]', async () => {
    fakeApi({
      ...signedIn(adminSession),
      [`GET ${TESTS_PATH}`]: json({ items: labTests }),
      [CREATE]: problem(400, 'CATALOG_PANEL_INVALID', [{ field: 'code', code: 'Taken' }]),
    });
    const { user } = renderApp('/panels/new');

    await user.type(await screen.findByLabelText(/^Code/), 'BLD');
    await user.type(screen.getByLabelText(/^Heading on the report/), 'Again');
    const finder = screen.getByRole('searchbox', { name: 'Add a test' });
    await user.type(finder, 'CBC{Enter}');
    await user.type(finder, 'ABO{Enter}');
    await user.click(screen.getByRole('button', { name: 'Make panel' }));

    expect(await screen.findByText('Another panel already has this code.')).toBeInTheDocument();
  });
});

describe('a panel', () => {
  it('is changed and retired at its version [REQ-CATL-015]', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${PANELS_PATH}/${bloodPanel.id}`]: json(bloodPanel),
      [`GET ${TESTS_PATH}`]: json({ items: labTests }),
      [`PUT ${PANELS_PATH}/${bloodPanel.id}`]: json({
        ...bloodPanel,
        status: 'retired',
        orderable: false,
        version: 1,
      }),
    });
    const { user } = renderApp(`/panels/${bloodPanel.id}`);

    await user.click(await screen.findByRole('button', { name: 'Change panel' }));
    await user.click(screen.getByRole('button', { name: 'Remove ABO' }));
    await user.type(screen.getByRole('searchbox', { name: 'Add a test' }), 'ABO{Enter}');
    await user.click(screen.getByRole('radio', { name: 'Retired: no new visits can order it' }));
    await user.click(screen.getByRole('button', { name: 'Save panel' }));

    expect(await screen.findByText('BLD saved.')).toBeInTheDocument();
    expect(screen.getByText('Retired')).toBeInTheDocument();
    const [sent] = api.sentTo(`PUT ${PANELS_PATH}/${bloodPanel.id}`);
    expect(sent?.headers.get('If-Match')).toBe('"0"');
    expect(sent?.body).toEqual({
      name: 'Fixture blood panel',
      testIds: [cbcRate.testId, aboRate.testId],
      status: 'retired',
    });
  });
});
