import { screen } from '@testing-library/react';
import { fakeApi, json } from '../../test/fake-api';
import { BILLS_PATH, cbcBill, deskSession, REFUNDS_PATH, signedIn } from '../../test/fixtures';
import { renderApp } from '../../test/render-app';
import { paymentStanding } from './payment-receipt';

const cash = {
  id: 'c1000000-0000-4000-8000-000000000001',
  method: 'cash' as const,
  amountPaise: 20000,
  receivedAt: '2026-12-14T04:40:00Z',
  receivedBy: 'Desk Tester',
};
const upi = {
  id: 'c1000000-0000-4000-8000-000000000002',
  method: 'upi' as const,
  amountPaise: 25000,
  reference: 'UPI123456',
  receivedAt: '2026-12-14T05:00:00Z',
  receivedBy: 'Desk Tester',
};
// Listed newest first, as a bill may list them: a receipt counts them in the order received.
const paid = { ...cbcBill, payments: [upi, cash], paidPaise: 45000, duePaise: 0 };

describe('a payment receipt', () => {
  it('counts what was paid and due once each payment was taken', () => {
    expect(paymentStanding(paid, cash.id)).toMatchObject({ paidPaise: 20000, duePaise: 25000 });
    expect(paymentStanding(paid, upi.id)).toMatchObject({ paidPaise: 45000, duePaise: 0 });
    expect(paymentStanding(paid, 'missing')).toBeUndefined();
  });

  it('opens from the bill, and shows the payment with what was still due', async () => {
    fakeApi({
      ...signedIn(deskSession),
      [`GET ${BILLS_PATH}/${cbcBill.id}`]: json(paid),
      [`GET ${REFUNDS_PATH}`]: json({ items: [] }),
    });
    const { user } = renderApp(`/bills/${cbcBill.id}`);

    await user.click(await screen.findByRole('link', { name: /^Receipt for ₹200 received/ }));
    expect(await screen.findByRole('heading', { level: 1, name: 'Payment receipt' })).toBeInTheDocument();
    expect(screen.getByText(cbcBill.number)).toBeInTheDocument();
    expect(screen.getByText('₹200 of ₹450')).toBeInTheDocument();
    expect(screen.getByText('(₹250 still due)')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Print receipt' })).toBeInTheDocument();
  });

  it('says a payer deducted tax, which the lab never received', async () => {
    const tax = { ...cash, method: 'tax-deducted' as const, amountPaise: 4500 };
    const bill = { ...cbcBill, payments: [tax], paidPaise: 4500, duePaise: 40500 };
    fakeApi({ ...signedIn(deskSession), [`GET ${BILLS_PATH}/${cbcBill.id}`]: json(bill) });

    renderApp(`/bills/${cbcBill.id}/payments/${tax.id}`);

    expect(await screen.findByText(/Acknowledges the tax the payer deducted/)).toBeInTheDocument();
  });

  it('says so for a payment the bill does not have', async () => {
    fakeApi({ ...signedIn(deskSession), [`GET ${BILLS_PATH}/${cbcBill.id}`]: json(paid) });
    renderApp(`/bills/${cbcBill.id}/payments/c1000000-0000-4000-8000-000000000009`);
    expect(await screen.findByText('This bill has no such payment.')).toBeInTheDocument();
  });
});
