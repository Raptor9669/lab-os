import type { UpiRequest } from '@labos/api-client/billing';
import { screen } from '@testing-library/react';
import { fakeApi, json, problem } from '../../test/fake-api';
import { BILLS_PATH, cbcBill, deskSession, paidBill, signedIn } from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const BILL = `/bills/${cbcBill.id}`;
const UPI_REQUESTS = `${BILLS_PATH}/${cbcBill.id}/upi-requests`;
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;

/** An invented QR for the whole of the invented bill, through the simulator. */
const waiting: UpiRequest = {
  id: 'f1e2d3c4-b5a6-4978-8a6b-5c4d3e2f1a0b',
  amountPaise: 45000,
  status: 'waiting',
  upiUri: 'upi://pay?pa=demolab%40okaxis&pn=Demo%20Diagnostics&tr=sim_1&tn=Bill&am=450.00&cu=INR',
  qrCode: 'data:image/svg+xml;base64,PHN2Zy8+',
  payeeVpa: 'demolab@okaxis',
  payeeName: 'Demo Diagnostics',
  requestedAt: '2026-12-14T04:40:00Z',
  expiresAt: '2026-12-14T04:55:00Z',
};
const QR = `GET ${UPI_REQUESTS}/${waiting.id}`;

describe("a bill's UPI QR", () => {
  it('is made for what is due, and the payment shows once the gateway confirms it', async () => {
    const paid = paidBill(cbcBill, 45000, 'upi-gateway', 'UTR4500001234');
    const api = fakeApi({
      ...signedIn(deskSession),
      [`GET ${BILLS_PATH}/${cbcBill.id}`]: [json(cbcBill), json(paid)],
      [`POST ${UPI_REQUESTS}`]: json(waiting, 201),
      [QR]: [json(waiting), json({ ...waiting, status: 'paid', paymentId: paid.payments[0]?.id })],
    });
    const { user } = renderApp(BILL);

    const amount = await screen.findByRole('textbox', { name: 'Amount for the QR (₹)' });
    expect(amount).toHaveValue('450');
    await user.click(screen.getByRole('button', { name: 'Show UPI QR' }));

    expect(await screen.findByRole('img', { name: 'UPI QR for ₹450 to Demo Diagnostics' })).toHaveAttribute(
      'src',
      waiting.qrCode,
    );
    expect(screen.getByText('Pay ₹450 to Demo Diagnostics (demolab@okaxis)')).toBeInTheDocument();
    // While the QR waits, the bill takes no payment another way.
    expect(screen.queryByRole('button', { name: 'Record payment' })).not.toBeInTheDocument();
    const sent = api.sentTo(`POST ${UPI_REQUESTS}`);
    expect(sent).toHaveLength(1);
    expect(sent[0]?.body).toEqual({ amountPaise: 45000 });
    expect(sent[0]?.headers.get('Idempotency-Key')).toMatch(UUID);

    expect(
      await screen.findByText('₹450 received by UPI through the gateway.', {}, { timeout: 8000 }),
    ).toBeInTheDocument();
    expect(await screen.findByText('Paid in full')).toBeInTheDocument();
    expect(screen.getByRole('row', { name: /UPI \(gateway\) UTR4500001234 Desk Tester ₹450/ })).toBeInTheDocument();
  }, 15_000);

  it('is cancelled to take the payment another way', async () => {
    const api = fakeApi({
      ...signedIn(deskSession),
      [`GET ${BILLS_PATH}/${cbcBill.id}`]: [json({ ...cbcBill, upiWaiting: waiting }), json(cbcBill)],
      [QR]: json(waiting),
      [`POST ${UPI_REQUESTS}/${waiting.id}/cancellation`]: json({ ...waiting, status: 'cancelled' }),
    });
    const { user } = renderApp(BILL);

    await user.click(await screen.findByRole('button', { name: 'Cancel QR' }));

    expect(await screen.findByText('The QR was cancelled.')).toBeInTheDocument();
    expect(await screen.findByRole('button', { name: 'Record payment' })).toBeInTheDocument();
    expect(api.sentTo(`POST ${UPI_REQUESTS}/${waiting.id}/cancellation`)).toHaveLength(1);
  });

  it("isn't offered at a lab with no gateway connected, which still takes the payment another way", async () => {
    fakeApi({
      ...signedIn(deskSession),
      [`GET ${BILLS_PATH}/${cbcBill.id}`]: json({ ...cbcBill, upiQrAvailable: false }),
    });
    renderApp(BILL);

    expect(await screen.findByRole('button', { name: 'Record payment' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Show UPI QR' })).not.toBeInTheDocument();
  });

  it('says what to do when the gateway was disconnected meanwhile, or the amount is more than due', async () => {
    fakeApi({
      ...signedIn(deskSession),
      [`GET ${BILLS_PATH}/${cbcBill.id}`]: json(cbcBill),
      [`POST ${UPI_REQUESTS}`]: problem(422, 'INTEGRATION_PAYMENT_GATEWAY_NOT_CONNECTED'),
    });
    const { user } = renderApp(BILL);

    const amount = await screen.findByRole('textbox', { name: 'Amount for the QR (₹)' });
    await user.clear(amount);
    await user.type(amount, '451');
    await user.click(screen.getByRole('button', { name: 'Show UPI QR' }));
    expect(await screen.findByText('That is more than is due.')).toBeInTheDocument();

    await user.clear(amount);
    await user.type(amount, '450');
    await user.click(screen.getByRole('button', { name: 'Show UPI QR' }));
    expect(
      await screen.findByText(
        "The lab has no payment gateway connected. Ask the lab admin to connect one, or take UPI to the lab's own QR.",
      ),
    ).toBeInTheDocument();
  });
});
