import { screen, within } from '@testing-library/react';
import { fakeApi, json } from '../../test/fake-api';
import { cbcBill, deskSession, mainSite, signedIn, SITES_PATH } from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

describe('the visits not billed yet', () => {
  it('[REQ-BILL-027] are listed with who pays and what is on no bill, and lead to the visit', async () => {
    const api = fakeApi({
      ...signedIn(deskSession),
      [`GET ${SITES_PATH}`]: json({ items: [mainSite] }),
      'GET /api/v1/billing/unbilled-visits': json({
        items: [
          {
            visitId: cbcBill.visit.id,
            number: cbcBill.visit.number,
            patient: cbcBill.patient,
            rateCard: 'Fixture Company',
            tests: ['Complete blood count'],
            unbilledPaise: 40000,
          },
        ],
      }),
    });
    renderApp('/unbilled-visits');

    const row = within(await screen.findByRole('row', { name: new RegExp(cbcBill.visit.number) }));
    expect(row.getByText('Fixture Company')).toBeInTheDocument();
    expect(row.getByText('Complete blood count')).toBeInTheDocument();
    expect(row.getByText('₹400')).toBeInTheDocument();
    expect(row.getByRole('link')).toHaveAttribute('href', `/visits/${cbcBill.visit.id}`);
    expect(api.sentTo('GET /api/v1/billing/unbilled-visits')[0]?.query.get('siteId')).toBe(mainSite.id);
  });
});
