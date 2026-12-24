import { screen, within } from '@testing-library/react';
import { fakeApi, json, problem } from '../../test/fake-api';
import { adminSession, cbcBill, deskSession, signedIn, unmatchedPayment } from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const UNMATCHED = '/api/v1/billing/unmatched-payments';
const RECORD = `POST ${UNMATCHED}/${unmatchedPayment.id}/refund`;

describe('the payments to give back', () => {
  it("leave the list once the gateway's refund is recorded", async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${UNMATCHED}`]: [json({ items: [unmatchedPayment] }), json({ items: [] })],
      [RECORD]: json({
        ...unmatchedPayment,
        refundReference: 'rfnd_1',
        refundedAt: '2026-12-14T06:00:00Z',
        version: 2,
      }),
    });
    const { user } = renderApp('/unmatched-payments');

    const row = await screen.findByRole('row', { name: new RegExp(cbcBill.number) });
    expect(row).toHaveTextContent('₹450');
    expect(row).toHaveTextContent('UTR4500001234');
    expect(row).toHaveTextContent('Less was due by then');
    expect(within(row).getByRole('link', { name: cbcBill.number })).toHaveAttribute('href', `/bills/${cbcBill.id}`);
    await user.click(within(row).getByRole('button', { name: `Record refund of the payment for ${cbcBill.number}` }));
    const form = within(screen.getByRole('form', { name: `Refund of the payment for ${cbcBill.number}` }));
    await user.click(form.getByRole('button', { name: 'Record refund' }));
    expect(form.getByText("Enter the gateway's refund reference.")).toBeInTheDocument();
    expect(api.sentTo(RECORD)).toHaveLength(0);

    await user.type(form.getByRole('textbox', { name: "Gateway's refund reference" }), ' rfnd_1 ');
    await user.click(form.getByRole('button', { name: 'Record refund' }));

    expect(await screen.findByText(`Refund of the payment for ${cbcBill.number} recorded.`)).toBeInTheDocument();
    expect(api.sentTo(RECORD)[0]?.body).toEqual({ refundReference: 'rfnd_1' });
    expect(api.sentTo(RECORD)[0]?.headers.get('If-Match')).toBe('"1"');
    expect(await screen.findByText('No payments are waiting to be given back.')).toBeInTheDocument();
  });

  it('take a reference for one payment only', async () => {
    fakeApi({
      ...signedIn(adminSession),
      [`GET ${UNMATCHED}`]: json({ items: [unmatchedPayment] }),
      [RECORD]: problem(400, 'BILLING_REFUND_INVALID', [{ field: 'refundReference', code: 'Used' }]),
    });
    const { user } = renderApp('/unmatched-payments');

    await user.click(await screen.findByRole('button', { name: /^Record refund of/ }));
    await user.type(screen.getByRole('textbox', { name: "Gateway's refund reference" }), 'rfnd_1');
    await user.click(screen.getByRole('button', { name: 'Record refund' }));

    expect(await screen.findByText('This reference is already recorded for another payment.')).toBeInTheDocument();
  });

  it('are in the menu only for those who approve refunds', async () => {
    fakeApi(signedIn(adminSession));
    renderApp('/');
    expect(await screen.findByRole('link', { name: 'Payments to give back' })).toHaveAttribute(
      'href',
      '/unmatched-payments',
    );
  });

  it("aren't shown to the desk", async () => {
    fakeApi(signedIn(deskSession));
    renderApp('/unmatched-payments');
    expect(await screen.findByText("You don't have permission to do this. Ask your lab admin.")).toBeInTheDocument();
  });
});
