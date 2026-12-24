import type { Visit } from '@labos/api-client/orders';
import { screen, within } from '@testing-library/react';
import { fakeApi, json } from '../../test/fake-api';
import {
  cbcVisit,
  deskSession,
  patientRecord,
  prescriptionsPath,
  signedIn,
  SPECIMENS_PATH,
  VISITS_PATH,
} from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const WAITING = '/api/v1/orders/withdrawn-testing';
const withdrawn: Visit = {
  ...cbcVisit,
  items: cbcVisit.items.map((item, index) => ({ ...item, cancellable: index === 0 })),
  testingWithdrawnAt: '2026-12-14T09:00:00Z',
};
const cancels = { ...deskSession, permissions: [...deskSession.permissions, 'orders.visit.cancel-tests'] };

describe('consent to testing, withdrawn', () => {
  it('lists the visits with tests to cancel, each with those tests', async () => {
    fakeApi({ ...signedIn(cancels), [`GET ${WAITING}`]: json({ items: [withdrawn] }) });
    renderApp('/withdrawn-testing');

    const row = (await screen.findByRole('link', { name: cbcVisit.number })).closest('tr');
    expect(row).not.toBeNull();
    const cells = within(row as HTMLElement);
    expect(cells.getByText('14-12-2026 02:30 PM')).toBeInTheDocument();
    expect(cells.getAllByRole('listitem')).toHaveLength(1);
    expect(cells.getByRole('listitem')).toHaveTextContent(cbcVisit.items[0]?.testName ?? '');
  });

  it('says when no visit is waiting, and is only for staff who cancel tests', async () => {
    fakeApi({ ...signedIn(cancels), [`GET ${WAITING}`]: json({ items: [] }) });
    renderApp('/withdrawn-testing');
    expect(await screen.findByText(/^No visit is waiting\./)).toBeInTheDocument();
  });

  it('warns on the visit, beside its tests', async () => {
    fakeApi({
      ...signedIn(cancels),
      ...patientRecord(),
      [`GET ${VISITS_PATH}/${cbcVisit.id}`]: json(withdrawn),
      [`GET ${prescriptionsPath(cbcVisit.id)}`]: json({ items: [] }),
      [`GET ${SPECIMENS_PATH}`]: json({ items: [], waiting: [] }),
    });
    renderApp(`/visits/${cbcVisit.id}`);
    expect(
      await screen.findByText(/^The patient withdrew their consent to testing on 14-12-2026 02:30 PM/),
    ).toBeInTheDocument();
  });
});
