import type { Visit } from '@labos/api-client/orders';
import type { Quote } from '@labos/api-client/pricing';
import { screen, within } from '@testing-library/react';
import { fakeApi, json, problem } from '../../test/fake-api';
import {
  adminSession,
  BILLS_PATH,
  cbcRate,
  cbcVisit,
  DISCOUNTS_PATH,
  mainSite,
  patient,
  patientRecord,
  prescriptionsPath,
  ORDERABLE_PANELS_PATH,
  RATE_CARDS_PATH,
  RATES_PATH,
  signedIn,
  SITES_PATH,
  SPECIMENS_PATH,
  VISITS_PATH,
} from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const CREATE = `POST ${VISITS_PATH}`;
const AWAITING = '/api/v1/orders/back-entries';
const REVIEW = `${VISITS_PATH}/${cbcVisit.id}/back-entry/review`;
const cbcPrice = cbcRate.current?.amountPaise ?? 0;
const cbcQuote: Quote = {
  lines: [
    { testId: cbcRate.testId, code: cbcRate.code, name: cbcRate.name, amountPaise: cbcPrice, atWalkInRate: false },
  ],
  packages: [],
  totalPaise: cbcPrice,
  pricedAt: '2026-12-14T04:30:00Z',
};
const backEntered: Visit = {
  ...cbcVisit,
  backEntry: {
    occurredAt: '2026-12-14T03:30:00Z',
    paperReference: 'DT-0042',
    recordedAt: '2026-12-14T09:00:00Z',
    recordedBy: 'Admin Tester',
    reviewed: false,
  },
};

describe('a visit done on paper during an outage', () => {
  it('is back-entered with when it happened and its paper bill number', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      ...patientRecord(),
      [`GET ${SITES_PATH}`]: json({ items: [mainSite] }),
      [`GET ${RATES_PATH}`]: json({ items: [cbcRate], packages: [] }),
      [`GET ${RATE_CARDS_PATH}`]: json({ items: [] }),
      [`GET ${ORDERABLE_PANELS_PATH}`]: json({ items: [] }),
      'GET /api/v1/pricing/quote': json(cbcQuote),
      [CREATE]: [
        problem(400, 'ORDERS_VISIT_INVALID', [{ field: 'backEntry.occurredAt', code: 'Range' }]),
        problem(400, 'ORDERS_VISIT_INVALID', [{ field: 'backEntry.paperReference', code: 'Used' }]),
        json(backEntered, 201),
      ],
      [`GET ${VISITS_PATH}/${cbcVisit.id}`]: json(backEntered),
      [`GET ${prescriptionsPath(cbcVisit.id)}`]: json({ items: [], maxFiles: 5 }),
      [`GET ${BILLS_PATH}`]: json({ items: [] }),
      [`GET ${DISCOUNTS_PATH}`]: json({ items: [] }),
      [`GET ${SPECIMENS_PATH}`]: json({ items: [] }),
    });
    const { user } = renderApp(`/patients/${patient.id}/visits/new`);

    await user.type(await screen.findByRole('searchbox', { name: 'Find a test, panel or package' }), 'cbc{Enter}');
    await user.click(screen.getByRole('checkbox', { name: /done on paper/ }));
    const occurred = screen.getByRole('textbox', { name: /When the visit happened/ });
    await user.clear(occurred);
    await user.type(occurred, 'yesterday');
    await user.click(screen.getByRole('button', { name: 'Make visit' }));
    expect(await screen.findByText('Enter the date and time as DD-MM-YYYY HH:MM.')).toBeInTheDocument();
    expect(api.sentTo(CREATE)).toHaveLength(0);

    await user.clear(occurred);
    await user.type(occurred, '01-12-2026 09:00');
    await user.type(screen.getByRole('textbox', { name: /Paper bill number/ }), ' DT-0042 ');
    await user.click(screen.getByRole('button', { name: 'Make visit' }));
    expect(await screen.findByText('Enter a time within the last 7 days, and not in the future.')).toBeInTheDocument();

    await user.clear(occurred);
    await user.type(occurred, '14-12-2026 09:00');
    await user.click(screen.getByRole('button', { name: 'Make visit' }));
    // [REQ-ORDR-017] A paper form already entered at the site isn't entered again.
    expect(
      await screen.findByText(/A visit was already entered from the paper form with this number/),
    ).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Make visit' }));
    expect(await screen.findByText('Done on paper at 14-12-2026 09:00 AM')).toBeInTheDocument();
    expect(screen.getByText('Awaiting review')).toBeInTheDocument();
    expect(api.sentTo(CREATE)[2]?.body).toMatchObject({
      testIds: [cbcRate.testId],
      backEntry: { occurredAt: '2026-12-14T09:00:00+05:30', paperReference: 'DT-0042' },
    });
  });

  it('waits for the lab admin, who marks it reviewed with a note', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${AWAITING}`]: [json({ items: [backEntered] }), json({ items: [] })],
      [`PUT ${REVIEW}`]: json({ ...backEntered, backEntry: { ...backEntered.backEntry, reviewed: true } }),
    });
    const { user } = renderApp('/back-entries');

    const row = within(await screen.findByRole('row', { name: new RegExp(cbcVisit.number) }));
    expect(row.getByText('DT-0042')).toBeInTheDocument();
    expect(row.getByText('14-12-2026 02:30 PM by Admin Tester')).toBeInTheDocument();
    await user.type(row.getByRole('textbox', { name: `Review note for ${cbcVisit.number}` }), 'Matches the form');
    await user.click(row.getByRole('button', { name: `Mark reviewed: ${cbcVisit.number}` }));

    expect(await screen.findByText(`${cbcVisit.number} is marked reviewed.`)).toBeInTheDocument();
    expect(await screen.findByText('No back-entered visit is waiting for review.')).toBeInTheDocument();
    expect(api.sentTo(`PUT ${REVIEW}`)[0]?.body).toEqual({ note: 'Matches the form' });
  });
});
