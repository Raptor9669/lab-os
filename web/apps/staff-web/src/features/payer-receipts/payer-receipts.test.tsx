import type { Due, PayerReceipt } from '@labos/api-client/billing';
import { screen, within } from '@testing-library/react';
import { fakeApi, json, problem } from '../../test/fake-api';
import { adminSession, BILLS_PATH, cbcBill, deskSession, signedIn } from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const RECEIPTS = '/api/v1/billing/payer-receipts';
const PAYER_DUES = '/api/v1/billing/payer-dues';
const DUES = '/api/v1/billing/dues';
const COMPANY = 'Fixture Company';
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;

const due: Due = {
  billId: cbcBill.id,
  number: cbcBill.number,
  issuedAt: cbcBill.issuedAt,
  site: cbcBill.site,
  patient: cbcBill.patient,
  totalPaise: 45000,
  paidPaise: 0,
  duePaise: 45000,
  rateCard: COMPANY,
};
const otherDue: Due = { ...due, billId: 'c2d3e4f5-a6b7-4c8d-9e0f-1a2b3c4d5e6f', number: 'MAIN/2627/000002' };

const waitingCheque: PayerReceipt = {
  id: 'd3e4f5a6-b7c8-4d9e-8f0a-2b3c4d5e6f70',
  payerName: COMPANY,
  method: 'cheque',
  reference: '012345',
  bankName: 'Fixture Bank',
  datedOn: '2026-12-14',
  moneyPaise: 85500,
  taxPaise: 4500,
  status: 'waiting',
  lines: [
    { billId: due.billId, number: due.number, patient: due.patient, amountPaise: 40500, taxPaise: 4500 },
    { billId: otherDue.billId, number: otherDue.number, patient: due.patient, amountPaise: 45000, taxPaise: 0 },
  ],
  recordedAt: '2026-12-14T05:35:00Z',
  recordedBy: 'Admin Tester',
  version: 1,
};
const cleared: PayerReceipt = {
  ...waitingCheque,
  status: 'recorded',
  settledAt: '2026-12-15T05:35:00Z',
  settledBy: 'Admin Tester',
  version: 2,
};
const RECEIPT = `/payer-receipts/${waitingCheque.id}`;

const payersOwing = {
  [`GET ${PAYER_DUES}`]: json({ items: [{ rateCard: COMPANY, count: 2, duePaise: 90000 }] }),
  [`GET ${DUES}`]: json({ items: [due, otherDue], count: 2, totalDuePaise: 90000 }),
};

describe("a payer's money", () => {
  it('is recorded once for several bills, with the tax deducted [REQ-BILL-020]', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      ...payersOwing,
      [`GET ${RECEIPTS}`]: json({ items: [] }),
      [`POST ${RECEIPTS}`]: json(waitingCheque, 201),
    });
    const { user } = renderApp('/payer-receipts');

    await user.click(await screen.findByRole('link', { name: `Record money from ${COMPANY}` }));
    await user.click(await screen.findByRole('button', { name: 'Choose all' }));
    expect(api.sentTo(`GET ${DUES}`)[0]?.query.get('rateCard')).toBe(COMPANY);
    const money = screen.getByRole('textbox', { name: `Money for ${due.number} (₹)` });
    await user.clear(money);
    await user.type(money, '405');
    await user.type(screen.getByRole('textbox', { name: `Tax deducted from ${due.number} (₹)` }), '45');
    expect(screen.getByText('2 bills: ₹855 received, ₹45 tax deducted.')).toBeInTheDocument();
    await user.click(screen.getByRole('radio', { name: 'Cheque' }));
    await user.type(screen.getByRole('textbox', { name: /Cheque number/ }), '012345');
    await user.type(screen.getByRole('textbox', { name: /^Bank/ }), 'Fixture Bank');
    const date = screen.getByRole('textbox', { name: /Cheque date/ });
    await user.clear(date);
    await user.type(date, '14-12-2026');
    await user.click(screen.getByRole('button', { name: 'Record' }));

    expect(
      await screen.findByText('Cheque recorded. Its bills stay due until the bank clears it.'),
    ).toBeInTheDocument();
    const [sent] = api.sentTo(`POST ${RECEIPTS}`);
    expect(sent?.body).toEqual({
      payerName: COMPANY,
      method: 'cheque',
      reference: '012345',
      bankName: 'Fixture Bank',
      datedOn: '2026-12-14',
      lines: [
        { billId: due.billId, amountPaise: 40500, taxPaise: 4500 },
        { billId: otherDue.billId, amountPaise: 45000 },
      ],
    });
    expect(sent?.headers.get('Idempotency-Key')).toMatch(UUID);
  });

  it("shows the server's reasons at the bill and the field they are for", async () => {
    fakeApi({
      ...signedIn(adminSession),
      ...payersOwing,
      [`GET ${RECEIPTS}`]: json({ items: [] }),
      [`POST ${RECEIPTS}`]: problem(400, 'BILLING_PAYER_RECEIPT_INVALID', [
        { field: 'reference', code: 'Used' },
        { field: 'lines[0].billId', code: 'UpiWaiting' },
      ]),
    });
    const { user } = renderApp('/payer-receipts/new');

    await user.selectOptions(await screen.findByRole('combobox', { name: /Whose bills/ }), COMPANY);
    await user.click(await screen.findByRole('checkbox', { name: due.number }));
    await user.type(screen.getByRole('textbox', { name: /UTR/ }), 'TESTN52026121401');
    await user.click(screen.getByRole('button', { name: 'Record' }));

    expect(await screen.findByText('Money with this number is already recorded.')).toBeInTheDocument();
    expect(screen.getByText('A UPI QR for this bill is waiting to be paid.')).toBeInTheDocument();
    expect(screen.getByRole('textbox', { name: `Money for ${due.number} (₹)` })).toHaveFocus();
  });

  it('waits as a cheque until the bank clears it', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${RECEIPTS}/${waitingCheque.id}`]: json(waitingCheque),
      [`POST ${RECEIPTS}/${waitingCheque.id}/clearance`]: json(cleared),
    });
    const { user } = renderApp(RECEIPT);

    expect(await screen.findByText('Cheque at the bank')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Cheque cleared' }));

    expect(await screen.findByText('Cheque cleared. Each bill has its payment.')).toBeInTheDocument();
    expect(screen.getByText('Certificate to come')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Cheque returned' })).not.toBeInTheDocument();
    expect(api.sentTo(`POST ${RECEIPTS}/${waitingCheque.id}/clearance`)[0]?.headers.get('If-Match')).toBe('"1"');
  });

  it('comes back from the bank only with a reason', async () => {
    const reason = 'Funds insufficient';
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${RECEIPTS}/${waitingCheque.id}`]: json(waitingCheque),
      [`POST ${RECEIPTS}/${waitingCheque.id}/return`]: json({ ...cleared, status: 'returned', returnReason: reason }),
    });
    const { user } = renderApp(RECEIPT);

    await user.click(await screen.findByRole('button', { name: 'Cheque returned' }));
    expect(screen.getByText('Enter why the bank returned it.')).toBeInTheDocument();
    expect(api.sentTo(`POST ${RECEIPTS}/${waitingCheque.id}/return`)).toHaveLength(0);
    await user.type(screen.getByRole('textbox', { name: /Why the bank returned it/ }), reason);
    await user.click(screen.getByRole('button', { name: 'Cheque returned' }));

    expect(await screen.findByText('Cheque returned. Its bills are due as before.')).toBeInTheDocument();
    expect(screen.getByText(reason)).toBeInTheDocument();
    expect(api.sentTo(`POST ${RECEIPTS}/${waitingCheque.id}/return`)[0]?.body).toEqual({ reason });
  });

  it("keeps the number of the payer's tax certificate once it comes", async () => {
    const certificate = { number: 'TDS/0001', recordedAt: '2026-12-16T05:35:00Z', recordedBy: 'Admin Tester' };
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${RECEIPTS}/${waitingCheque.id}`]: json(cleared),
      [`POST ${RECEIPTS}/${waitingCheque.id}/tax-certificate`]: json({
        ...cleared,
        taxCertificate: certificate,
        version: 3,
      }),
    });
    const { user } = renderApp(RECEIPT);

    await user.type(await screen.findByRole('textbox', { name: /Certificate number/ }), 'TDS/0001');
    await user.click(screen.getByRole('button', { name: 'Save certificate number' }));

    expect(await screen.findByText('Certificate number saved.')).toBeInTheDocument();
    expect(screen.queryByText('Certificate to come')).not.toBeInTheDocument();
    const [sent] = api.sentTo(`POST ${RECEIPTS}/${waitingCheque.id}/tax-certificate`);
    expect(sent?.body).toEqual({ number: 'TDS/0001' });
    expect(sent?.headers.get('If-Match')).toBe('"2"');
  });

  it("isn't for the front desk", async () => {
    fakeApi(signedIn(deskSession));

    renderApp('/payer-receipts');

    expect(await screen.findByText(/You don't have permission to do this/)).toBeInTheDocument();
  });
});

describe('a bill a cheque is waiting for', () => {
  it('takes nothing else until the bank settles it [REQ-BILL-020]', async () => {
    fakeApi({
      ...signedIn(adminSession),
      [`GET ${BILLS_PATH}/${cbcBill.id}`]: json({ ...cbcBill, chequeWaiting: true }),
      'GET /api/v1/billing/refunds': json({ items: [] }),
    });

    renderApp(`/bills/${cbcBill.id}`);

    expect(await screen.findByText(/A cheque for this bill is at the bank/)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Record payment' })).not.toBeInTheDocument();
  });

  it("opens the form for a patient's own cheque, with the bill chosen", async () => {
    fakeApi({
      ...signedIn(adminSession),
      [`GET ${BILLS_PATH}/${cbcBill.id}`]: json(cbcBill),
      'GET /api/v1/billing/refunds': json({ items: [] }),
      'GET /api/v1/billing/advances': json({ items: [] }),
    });
    const { user } = renderApp(`/bills/${cbcBill.id}`);

    await user.click(await screen.findByRole('link', { name: 'Record a cheque, or tax deducted' }));

    const form = within(await screen.findByRole('form', { name: "Record a payer's money" }));
    expect(form.getByRole('checkbox', { name: cbcBill.number })).toBeChecked();
    expect(form.getByRole('textbox', { name: /Who paid/ })).toHaveValue(cbcBill.patient.fullName);
  });
});
