import { screen, within } from '@testing-library/react';
import { fakeApi, json } from '../../test/fake-api';
import { ADVANCES_PATH, BILLS_PATH, cbcBill, deskSession, REFUNDS_PATH, signedIn } from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const DUES = '/api/v1/billing/dues';
const SHARED = '/api/v1/billing/shared-payments';
const other = {
  billId: 'c2d3e4f5-a6b7-4c8d-9e0f-1a2b3c4d5e6f',
  number: 'MAIN/2627/000002',
  issuedAt: cbcBill.issuedAt,
  site: cbcBill.site,
  patient: cbcBill.patient,
  totalPaise: 15050,
  duePaise: 15050,
};

describe('one payment for several bills', () => {
  it("[REQ-BILL-026] is split over a couple's bills, found by their numbers", async () => {
    const api = fakeApi({
      ...signedIn(deskSession),
      [`GET ${BILLS_PATH}/${cbcBill.id}`]: json(cbcBill),
      [`GET ${ADVANCES_PATH}`]: json({ items: [], leftPaise: 0 }),
      [`GET ${REFUNDS_PATH}`]: json({ items: [] }),
      [`GET ${DUES}`]: [
        json({ items: [], count: 0, totalDuePaise: 0 }),
        json({ items: [other], count: 1, totalDuePaise: 15050 }),
      ],
      [`POST ${SHARED}`]: json(
        {
          id: 'd3e4f5a6-b7c8-4d9e-8f0a-1b2c3d4e5f60',
          payerName: cbcBill.patient.fullName,
          method: 'upi',
          reference: '412345678901',
          datedOn: '2026-12-14',
          moneyPaise: 60050,
          taxPaise: 0,
          status: 'recorded',
          lines: [],
          recordedAt: cbcBill.issuedAt,
          version: 1,
        },
        201,
      ),
    });
    const { user } = renderApp(`/bills/${cbcBill.id}`);
    await user.click(await screen.findByRole('link', { name: 'One payment for several bills' }));

    const form = within(await screen.findByRole('form', { name: 'One payment for several bills' }));
    const number = form.getByRole('textbox', { name: 'Add a bill by its number' });
    await user.type(number, 'main/2627/000009');
    await user.click(form.getByRole('button', { name: 'Add' }));
    expect(await form.findByText('No other bill with this number is due.')).toBeInTheDocument();
    await user.clear(number);
    await user.type(number, 'main/2627/000002{Enter}');
    expect(await form.findByText('₹600.50 in all')).toBeInTheDocument();
    expect(api.sentTo(`GET ${DUES}`).at(-1)?.query.get('number')).toBe('MAIN/2627/000002');

    await user.type(form.getByRole('textbox', { name: 'UPI reference' }), '412345678901');
    await user.click(form.getByRole('button', { name: 'Record payment' }));

    expect(await screen.findByRole('heading', { name: 'Bill of Supply' })).toBeInTheDocument();
    expect(api.sentTo(`POST ${SHARED}`)[0]?.body).toEqual({
      payerName: cbcBill.patient.fullName,
      method: 'upi',
      reference: '412345678901',
      lines: [
        { billId: cbcBill.id, amountPaise: cbcBill.duePaise },
        { billId: other.billId, amountPaise: 15050 },
      ],
    });
  });
});
