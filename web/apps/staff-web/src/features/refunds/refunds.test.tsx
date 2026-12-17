import { screen, within } from '@testing-library/react';
import { fakeApi, json, problem } from '../../test/fake-api';
import {
  adminSession,
  ADVANCES_PATH,
  BILLS_PATH,
  cashAdvance,
  cbcBill,
  deskSession,
  issuedCancellation,
  pendingCancellation,
  REFUNDS_PATH,
  signedIn,
} from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const BILL = `/bills/${cbcBill.id}`;
const PENDING = '/api/v1/billing/pending-refunds';
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;
const partPaid = { ...cbcBill, paidPaise: 10000, duePaise: 35000 };
const paidInFull = { ...cbcBill, paidPaise: 45000, duePaise: 0 };

describe("a bill's cancellation", () => {
  it('is asked for with a reason, giving back what was paid, and waits; the bill takes no payment meanwhile', async () => {
    const api = fakeApi({
      ...signedIn(deskSession),
      [`GET ${BILLS_PATH}/${cbcBill.id}`]: json(partPaid),
      [`GET ${ADVANCES_PATH}`]: json({ items: [], leftPaise: 0 }),
      [`GET ${REFUNDS_PATH}`]: [json({ items: [] }), json({ items: [pendingCancellation] })],
      [`POST ${REFUNDS_PATH}`]: json(pendingCancellation, 201),
    });
    const { user } = renderApp(BILL);

    const refunds = within(await screen.findByRole('region', { name: 'Refunds' }));
    expect(await screen.findByRole('region', { name: 'Take payment' })).toBeInTheDocument();
    expect(refunds.queryByRole('button', { name: 'Give money back' })).not.toBeInTheDocument();
    await user.click(refunds.getByRole('button', { name: 'Cancel bill' }));
    const form = within(refunds.getByRole('form', { name: `Cancel bill ${cbcBill.number}` }));
    expect(form.getByText('Everything paid on it, ₹100, is given back.')).toBeInTheDocument();
    await user.click(form.getByRole('button', { name: 'Ask to cancel' }));
    expect(form.getByRole('textbox', { name: 'Reason' })).toHaveFocus();
    expect(api.sentTo(`POST ${REFUNDS_PATH}`)).toHaveLength(0);

    await user.type(form.getByRole('textbox', { name: 'Reason' }), 'Visit called off');
    await user.click(form.getByRole('button', { name: 'Ask to cancel' }));

    expect(await refunds.findByText('Sent for approval. Someone who approves refunds issues it.')).toBeInTheDocument();
    const sent = api.sentTo(`POST ${REFUNDS_PATH}`);
    expect(sent[0]?.body).toEqual({ billId: cbcBill.id, cancelBill: true, method: 'cash', reason: 'Visit called off' });
    expect(sent[0]?.headers.get('Idempotency-Key')).toMatch(UUID);
    expect(await refunds.findByText('Waiting for approval')).toBeInTheDocument();
    expect(refunds.getByRole('button', { name: 'Withdraw' })).toBeInTheDocument();
    expect(refunds.queryByRole('button', { name: 'Cancel bill' })).not.toBeInTheDocument();
    expect(screen.queryByRole('region', { name: 'Take payment' })).not.toBeInTheDocument();
  });

  it('shows the bill cancelled, with what was refunded and its receipt', async () => {
    fakeApi({
      ...signedIn(deskSession),
      [`GET ${BILLS_PATH}/${cbcBill.id}`]: json({
        ...partPaid,
        status: 'cancelled',
        refundedPaise: 10000,
        duePaise: 0,
      }),
      [`GET ${REFUNDS_PATH}`]: json({ items: [issuedCancellation] }),
    });
    renderApp(BILL);

    expect(await screen.findAllByText('Cancelled')).not.toHaveLength(0);
    expect(screen.getByRole('row', { name: 'Refunded ₹100' })).toBeInTheDocument();
    expect(screen.getByRole('row', { name: 'Due ₹0' })).toBeInTheDocument();
    expect(screen.queryByRole('region', { name: 'Take payment' })).not.toBeInTheDocument();
    const refunds = within(await screen.findByRole('region', { name: 'Refunds' }));
    expect(refunds.getByRole('link', { name: 'MAIN/2627/R00001' })).toHaveAttribute(
      'href',
      `/refunds/${issuedCancellation.id}`,
    );
    expect(refunds.queryByRole('button', { name: 'Cancel bill' })).not.toBeInTheDocument();
  });
});

describe('money given back on a bill paid in full', () => {
  it('is issued at once by an approver, up to what was paid', async () => {
    const issued = {
      ...pendingCancellation,
      cancelsBill: false,
      amountPaise: 5000,
      method: 'upi' as const,
      reason: 'Test not done',
      status: 'issued' as const,
      number: 'MAIN/2627/R00002',
    };
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${BILLS_PATH}/${cbcBill.id}`]: json(paidInFull),
      [`GET ${REFUNDS_PATH}`]: json({ items: [] }),
      [`POST ${REFUNDS_PATH}`]: json(issued, 201),
    });
    const { user } = renderApp(BILL);

    const refunds = within(await screen.findByRole('region', { name: 'Refunds' }));
    await user.click(await refunds.findByRole('button', { name: 'Give money back' }));
    const form = within(refunds.getByRole('form', { name: `Give money back on bill ${cbcBill.number}` }));
    await user.type(form.getByRole('textbox', { name: 'Amount (₹)' }), '450.01');
    await user.click(form.getByRole('radio', { name: 'UPI' }));
    await user.type(form.getByRole('textbox', { name: 'Reason' }), 'Test not done');
    await user.click(form.getByRole('button', { name: 'Ask for refund' }));
    expect(form.getByRole('textbox', { name: 'Amount (₹)' })).toHaveAccessibleDescription(
      'At most ₹450. That is more than can be given back.',
    );

    await user.clear(form.getByRole('textbox', { name: 'Amount (₹)' }));
    await user.type(form.getByRole('textbox', { name: 'Amount (₹)' }), '50');
    await user.click(form.getByRole('button', { name: 'Ask for refund' }));

    expect(await refunds.findByText('Refund MAIN/2627/R00002 of ₹50 issued.')).toBeInTheDocument();
    expect(api.sentTo(`POST ${REFUNDS_PATH}`)[0]?.body).toEqual({
      billId: cbcBill.id,
      amountPaise: 5000,
      method: 'upi',
      reason: 'Test not done',
    });
  });

  it('places an amount the server finds too much at its field', async () => {
    fakeApi({
      ...signedIn(adminSession),
      [`GET ${BILLS_PATH}/${cbcBill.id}`]: json(paidInFull),
      [`GET ${REFUNDS_PATH}`]: json({ items: [] }),
      [`POST ${REFUNDS_PATH}`]: problem(400, 'BILLING_REFUND_INVALID', [
        { field: 'amountPaise', code: 'MoreThanRefundable' },
      ]),
    });
    const { user } = renderApp(BILL);

    const refunds = within(await screen.findByRole('region', { name: 'Refunds' }));
    await user.click(await refunds.findByRole('button', { name: 'Give money back' }));
    await user.type(refunds.getByRole('textbox', { name: 'Amount (₹)' }), '100');
    await user.type(refunds.getByRole('textbox', { name: 'Reason' }), 'Test not done');
    await user.click(refunds.getByRole('button', { name: 'Ask for refund' }));

    expect(await refunds.findByText('That is more than can be given back.')).toBeInTheDocument();
    expect(refunds.queryByRole('alert')).not.toBeInTheDocument();
  });
});

describe('what is left of an advance', () => {
  it('is given back from its receipt', async () => {
    const api = fakeApi({
      ...signedIn(deskSession),
      [`GET ${ADVANCES_PATH}/${cashAdvance.id}`]: json(cashAdvance),
      [`GET ${REFUNDS_PATH}`]: json({ items: [] }),
      [`POST ${REFUNDS_PATH}`]: json(
        {
          ...pendingCancellation,
          bill: undefined,
          advance: { id: cashAdvance.id, number: cashAdvance.number },
          cancelsBill: false,
          amountPaise: 30000,
        },
        201,
      ),
    });
    const { user } = renderApp(`/advances/${cashAdvance.id}`);

    const refunds = within(await screen.findByRole('region', { name: 'Refunds' }));
    await user.click(refunds.getByRole('button', { name: 'Give back what is left' }));
    const form = within(refunds.getByRole('form', { name: `Give back what is left of advance ${cashAdvance.number}` }));
    expect(form.getByRole('textbox', { name: 'Amount (₹)' })).toHaveAccessibleDescription('At most ₹300.');
    await user.type(form.getByRole('textbox', { name: 'Amount (₹)' }), '300');
    await user.type(form.getByRole('textbox', { name: 'Reason' }), 'Leaving the city');
    await user.click(form.getByRole('button', { name: 'Ask for refund' }));

    expect(await refunds.findByText('Sent for approval. Someone who approves refunds issues it.')).toBeInTheDocument();
    expect(api.sentTo(`POST ${REFUNDS_PATH}`)[0]?.body).toEqual({
      advanceId: cashAdvance.id,
      amountPaise: 30000,
      method: 'cash',
      reason: 'Leaving the city',
    });
  });
});

describe('the refunds to approve', () => {
  it('are issued, or refused with a note', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${PENDING}`]: [json({ items: [pendingCancellation] }), json({ items: [] })],
      [`POST ${REFUNDS_PATH}/${pendingCancellation.id}/approval`]: json(issuedCancellation),
    });
    const { user } = renderApp('/refunds');

    const row = await screen.findByRole('row', { name: new RegExp(cbcBill.number) });
    expect(row).toHaveTextContent('Cancellation');
    expect(row).toHaveTextContent('Visit called off');
    expect(within(row).getByRole('link', { name: cbcBill.number })).toHaveAttribute('href', BILL);
    await user.click(within(row).getByRole('button', { name: `Approve refund for ${cbcBill.number}` }));

    expect(await screen.findByText(`Refund for ${cbcBill.number} issued.`)).toBeInTheDocument();
    expect(api.sentTo(`POST ${REFUNDS_PATH}/${pendingCancellation.id}/approval`)[0]?.headers.get('If-Match')).toBe(
      '"1"',
    );
    expect(await screen.findByText('No refunds are waiting.')).toBeInTheDocument();
  });

  it('need a note to refuse', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${PENDING}`]: json({ items: [{ ...pendingCancellation, approvable: false }] }),
      [`POST ${REFUNDS_PATH}/${pendingCancellation.id}/refusal`]: json({
        ...pendingCancellation,
        status: 'refused',
        note: 'Take it as credit',
      }),
    });
    const { user } = renderApp('/refunds');

    const row = await screen.findByRole('row', { name: new RegExp(cbcBill.number) });
    expect(within(row).getByText('You asked for it')).toBeInTheDocument();
    await user.click(within(row).getByRole('button', { name: `Refuse refund for ${cbcBill.number}` }));
    const form = within(screen.getByRole('form', { name: `Refuse refund for ${cbcBill.number}` }));
    await user.click(form.getByRole('button', { name: 'Refuse refund' }));
    expect(form.getByText('Enter why.')).toBeInTheDocument();
    await user.type(form.getByRole('textbox', { name: 'Why' }), 'Take it as credit');
    await user.click(form.getByRole('button', { name: 'Refuse refund' }));

    expect(await screen.findByText(`Refund for ${cbcBill.number} refused.`)).toBeInTheDocument();
    expect(api.sentTo(`POST ${REFUNDS_PATH}/${pendingCancellation.id}/refusal`)[0]?.body).toEqual({
      note: 'Take it as credit',
    });
  });

  it('are in the menu only for those who approve refunds', async () => {
    fakeApi(signedIn(adminSession));
    renderApp('/');
    expect(await screen.findByRole('link', { name: 'Refunds to approve' })).toHaveAttribute('href', '/refunds');
  });
});

describe('a refund receipt', () => {
  it('shows its number, the amount, the bill and the reason', async () => {
    fakeApi({
      ...signedIn(deskSession),
      [`GET ${REFUNDS_PATH}/${issuedCancellation.id}`]: json(issuedCancellation),
    });
    renderApp(`/refunds/${issuedCancellation.id}`);

    expect(await screen.findByRole('heading', { name: 'Refund receipt' })).toHaveFocus();
    expect(screen.getByText('MAIN/2627/R00001')).toBeInTheDocument();
    expect(screen.getByText('₹100')).toBeInTheDocument();
    expect(screen.getByText('Visit called off')).toBeInTheDocument();
    expect(screen.getByText('(cancelled)')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Back to the bill' })).toHaveAttribute('href', BILL);
  });
});
