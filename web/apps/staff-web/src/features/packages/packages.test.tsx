import type { Package, TestSummary } from '@labos/api-client/catalog';
import { screen, within } from '@testing-library/react';
import { fakeApi, json, problem } from '../../test/fake-api';
import { aboRate, adminSession, cbcRate, deskSession, signedIn, TESTS_PATH } from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const PACKAGES_PATH = '/api/v1/catalog/packages';
const CREATE = `POST ${PACKAGES_PATH}`;
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;

/** An invented health check of the CBC and the blood group (ADR-052). */
const healthCheck: Package = {
  id: '6f7a8b9c-0d1e-4f2a-8b3c-4d5e6f7a8b9c',
  code: 'HC',
  name: 'Fixture health check',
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

describe('the packages', () => {
  it('lists each package with its tests, and offers the admin a new one', async () => {
    fakeApi({
      ...signedIn(adminSession),
      [`GET ${PACKAGES_PATH}`]: json({
        items: [healthCheck, { ...healthCheck, id: 'x', code: 'OLD', status: 'retired' }],
      }),
    });

    renderApp('/packages');

    const row = within(await screen.findByRole('row', { name: /HC Fixture health check/ }));
    expect(row.getByText('CBC, ABO')).toBeInTheDocument();
    expect(row.getByText('In use')).toBeInTheDocument();
    expect(within(screen.getByRole('row', { name: /OLD/ })).getByText('Retired')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'New package' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Packages' })).toHaveAttribute('aria-current', 'page');
  });

  it("aren't shown to staff who can't see the lab's tests", async () => {
    fakeApi({ ...signedIn(deskSession) });
    renderApp('/');

    await screen.findByRole('link', { name: 'Patients' });
    expect(screen.queryByRole('link', { name: 'Packages' })).not.toBeInTheDocument();
  });
});

describe('making a package', () => {
  it('takes approved tests only, asks for at least 2, and makes it once', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${TESTS_PATH}`]: json({ items: labTests }),
      [CREATE]: json(healthCheck, 201),
      [`GET ${PACKAGES_PATH}/${healthCheck.id}`]: json(healthCheck),
    });
    const { user } = renderApp('/packages/new');

    await user.type(await screen.findByLabelText(/^Code/), 'hc');
    await user.type(screen.getByLabelText(/^Name/), 'Fixture health check');
    const finder = screen.getByRole('searchbox', { name: 'Add a test' });
    await user.type(finder, 'ESR');
    expect(screen.queryByRole('button', { name: 'Add ESR' })).not.toBeInTheDocument();
    await user.clear(finder);
    await user.type(finder, 'CBC{Enter}');
    await user.click(screen.getByRole('button', { name: 'Make package' }));
    expect(screen.getByText('Choose 2 to 30 tests.')).toBeInTheDocument();
    expect(api.sentTo(CREATE)).toEqual([]);

    await user.type(finder, 'blood gr');
    await user.click(screen.getByRole('button', { name: 'Add ABO' }));
    expect(screen.getByRole('heading', { name: '2 tests' })).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Make package' }));

    expect(await screen.findByText('HC is made. Set its price on each rate card under Rates.')).toBeInTheDocument();
    const [sent] = api.sentTo(CREATE);
    expect(sent?.headers.get('Idempotency-Key')).toMatch(UUID);
    expect(sent?.body).toEqual({ code: 'hc', name: 'Fixture health check', testIds: [cbcRate.testId, aboRate.testId] });
    expect(screen.getByRole('cell', { name: 'Blood group' })).toBeInTheDocument();
  });

  it('shows a code already in use at its field', async () => {
    fakeApi({
      ...signedIn(adminSession),
      [`GET ${TESTS_PATH}`]: json({ items: labTests }),
      [CREATE]: problem(400, 'CATALOG_PACKAGE_INVALID', [{ field: 'code', code: 'Taken' }]),
    });
    const { user } = renderApp('/packages/new');

    await user.type(await screen.findByLabelText(/^Code/), 'HC');
    await user.type(screen.getByLabelText(/^Name/), 'Again');
    const finder = screen.getByRole('searchbox', { name: 'Add a test' });
    await user.type(finder, 'CBC{Enter}');
    await user.type(finder, 'ABO{Enter}');
    await user.click(screen.getByRole('button', { name: 'Make package' }));

    expect(await screen.findByText('Another package already has this code.')).toBeInTheDocument();
  });
});

describe('a package', () => {
  it('is changed and retired at its version', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${PACKAGES_PATH}/${healthCheck.id}`]: json(healthCheck),
      [`GET ${TESTS_PATH}`]: json({ items: labTests }),
      [`PUT ${PACKAGES_PATH}/${healthCheck.id}`]: json({
        ...healthCheck,
        status: 'retired',
        orderable: false,
        version: 1,
      }),
    });
    const { user } = renderApp(`/packages/${healthCheck.id}`);

    await user.click(await screen.findByRole('button', { name: 'Change package' }));
    await user.click(screen.getByRole('button', { name: 'Remove ABO' }));
    await user.type(screen.getByRole('searchbox', { name: 'Add a test' }), 'ABO{Enter}');
    await user.click(screen.getByRole('radio', { name: 'Retired: no new visits can order it' }));
    await user.click(screen.getByRole('button', { name: 'Save package' }));

    expect(await screen.findByText('HC saved.')).toBeInTheDocument();
    expect(screen.getByText('Retired')).toBeInTheDocument();
    const [sent] = api.sentTo(`PUT ${PACKAGES_PATH}/${healthCheck.id}`);
    expect(sent?.headers.get('If-Match')).toBe('"0"');
    expect(sent?.body).toEqual({
      name: 'Fixture health check',
      testIds: [cbcRate.testId, aboRate.testId],
      status: 'retired',
    });
  });
});
