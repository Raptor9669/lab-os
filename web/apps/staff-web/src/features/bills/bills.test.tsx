import type { BillPrefix, BillWording } from '@labos/api-client/billing';
import { screen, within } from '@testing-library/react';
import { fakeApi, json, problem } from '../../test/fake-api';
import {
  adminSession,
  BILLS_PATH,
  DISCOUNTS_PATH,
  SPECIMENS_PATH,
  cbcBill,
  hcBill,
  cbcVisit,
  deskSession,
  paidBill,
  REFUNDS_PATH,
  signedIn,
  VISITS_PATH,
} from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const BILL = `/bills/${cbcBill.id}`;
const PAY = `POST ${BILLS_PATH}/${cbcBill.id}/payments`;
const PREFIXES = '/api/v1/billing/bill-prefixes';
const WORDINGS = '/api/v1/billing/bill-wordings';
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;

const mainPrefix: BillPrefix = {
  siteId: cbcVisit.site.id,
  siteCode: 'MAIN',
  siteName: 'Demo Diagnostics, Main Road',
  prefix: 'MAIN',
  fixed: true,
  nextNumber: 'MAIN/2627/000002',
};
const longCodePrefix: BillPrefix = {
  siteId: '5d6e7f80-91a2-4b3c-8d4e-6f708192a3b4',
  siteCode: 'KOTHR1',
  siteName: 'Demo Diagnostics, Kothrud',
  fixed: false,
};

describe("a visit's bill", () => {
  it('links to the bill, with what is still due', async () => {
    fakeApi({
      ...signedIn(deskSession),
      [`GET ${VISITS_PATH}/${cbcVisit.id}`]: json(cbcVisit),
      [`GET ${BILLS_PATH}`]: json({ items: [cbcBill] }),
      [`GET ${SPECIMENS_PATH}`]: json({ items: [] }),
    });

    renderApp(`/visits/${cbcVisit.id}`);

    const card = within(await screen.findByRole('region', { name: 'Bill' }));
    expect(await card.findByRole('link', { name: 'Bill MAIN/2627/000001' })).toHaveAttribute('href', BILL);
    expect(card.getByText('₹450 due')).toBeInTheDocument();
    expect(card.queryByRole('button', { name: 'Make bill' })).not.toBeInTheDocument();
  });

  it('is made once from the visit, and opens', async () => {
    const api = fakeApi({
      ...signedIn(deskSession),
      [`GET ${VISITS_PATH}/${cbcVisit.id}`]: json(cbcVisit),
      [`GET ${BILLS_PATH}`]: json({ items: [] }),
      [`GET ${DISCOUNTS_PATH}`]: json({ items: [] }),
      [`GET ${SPECIMENS_PATH}`]: json({ items: [] }),
      [`POST ${BILLS_PATH}`]: json(cbcBill, 201),
      [`GET ${BILLS_PATH}/${cbcBill.id}`]: json(cbcBill),
    });
    const { user } = renderApp(`/visits/${cbcVisit.id}`);

    await user.click(await screen.findByRole('button', { name: 'Make bill' }));

    expect(await screen.findByText('Bill MAIN/2627/000001 issued.')).toBeInTheDocument();
    const sent = api.sentTo(`POST ${BILLS_PATH}`);
    expect(sent).toHaveLength(1);
    expect(sent[0]?.body).toEqual({ visitId: cbcVisit.id });
    expect(sent[0]?.headers.get('Idempotency-Key')).toMatch(UUID);
  });

  it('is joined by a supplementary one for tests added since [REQ-BILL-017]', async () => {
    const added = { ...cbcVisit.items[0], id: 'f1a2b3c4-d5e6-4f7a-8b9c-0d1e2f3a4b5c', line: 2, testCode: 'FT4' };
    const supplementary = {
      ...cbcBill,
      id: 'c2d3e4f5-a6b7-4c8d-9e0f-1a2b3c4d5e6f',
      number: 'MAIN/2627/000002',
      supplementary: true,
      lines: [{ line: 2, testCode: 'FT4', testName: 'Free T4', amountPaise: 45000 }],
    };
    let bills = [cbcBill];
    const api = fakeApi({
      ...signedIn(deskSession),
      [`GET ${VISITS_PATH}/${cbcVisit.id}`]: json({ ...cbcVisit, items: [...cbcVisit.items, added] }),
      [`GET ${BILLS_PATH}`]: () => json({ items: bills }),
      [`GET ${SPECIMENS_PATH}`]: json({ items: [] }),
      [`POST ${BILLS_PATH}`]: () => {
        bills = [cbcBill, supplementary];
        return json(supplementary, 201);
      },
      [`GET ${BILLS_PATH}/${supplementary.id}`]: json(supplementary),
    });
    const { user } = renderApp(`/visits/${cbcVisit.id}`);

    expect(await screen.findByText("1 test added since the bill isn't billed yet.")).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Bill the added tests' }));

    expect(await screen.findByText('Bill MAIN/2627/000002 issued.')).toBeInTheDocument();
    expect(
      screen.getByText('Supplementary bill, for tests added to visit MAIN-261214-0001 after its first bill.'),
    ).toBeInTheDocument();
    expect(api.sentTo(`POST ${BILLS_PATH}`)[0]?.body).toEqual({ visitId: cbcVisit.id });
  });

  it("says why it can't be made", async () => {
    fakeApi({
      ...signedIn(deskSession),
      [`GET ${VISITS_PATH}/${cbcVisit.id}`]: json(cbcVisit),
      [`GET ${BILLS_PATH}`]: json({ items: [] }),
      [`GET ${DISCOUNTS_PATH}`]: json({ items: [] }),
      [`GET ${SPECIMENS_PATH}`]: json({ items: [] }),
      [`POST ${BILLS_PATH}`]: problem(422, 'BILLING_PREFIX_REQUIRED'),
    });
    const { user } = renderApp(`/visits/${cbcVisit.id}`);

    await user.click(await screen.findByRole('button', { name: 'Make bill' }));

    expect(
      await screen.findByText('The site has no bill prefix yet. Ask the lab admin to set one under Bill numbering.'),
    ).toBeInTheDocument();
  });
});

describe('a bill', () => {
  it('shows the Bill of Supply as issued, to print', async () => {
    fakeApi({ ...signedIn(deskSession), [`GET ${BILLS_PATH}/${cbcBill.id}`]: json(cbcBill) });
    const { user, print } = renderApp(BILL);

    expect(await screen.findByRole('heading', { level: 1, name: 'Bill of Supply' })).toHaveFocus();
    expect(screen.getByText('Demo Diagnostics Private Limited')).toBeInTheDocument();
    expect(screen.getByText('MAIN/2627/000001')).toBeInTheDocument();
    expect(screen.getByText('14-12-2026 10:05 AM by Desk Tester')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: cbcVisit.number })).toHaveAttribute('href', `/visits/${cbcVisit.id}`);
    expect(screen.getByRole('row', { name: '1 CBC Complete blood count ₹450' })).toBeInTheDocument();
    expect(screen.getByRole('row', { name: 'Total ₹450' })).toBeInTheDocument();
    expect(screen.getByRole('row', { name: 'Due ₹450' })).toBeInTheDocument();
    expect(screen.getByText('No payments yet.')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Print bill' }));
    expect(print).toHaveBeenCalledOnce();
  });

  it('shows the rate card its visit was priced on, the reference, and whom it is made out to [REQ-BILL-030]', async () => {
    fakeApi({
      ...signedIn(deskSession),
      [`GET ${BILLS_PATH}/${cbcBill.id}`]: json({
        ...cbcBill,
        rateCard: {
          kind: 'corporate',
          name: 'Fixture Company',
          referenceLabel: 'Employee ID',
          reference: 'EMP-0042',
          client: { legalName: 'Fixture Company Limited', address: 'Plot 1', gstin: '06AAAAA0000A1Z6' },
        },
      }),
    });
    renderApp(BILL);

    expect(await screen.findByText('Fixture Company (Company)')).toBeInTheDocument();
    expect(screen.getByText('Billed to')).toBeInTheDocument();
    expect(screen.getByText(/Fixture Company Limited/)).toBeInTheDocument();
    expect(screen.getByText('06AAAAA0000A1Z6')).toBeInTheDocument();
    expect(screen.getByText('Employee ID')).toBeInTheDocument();
    expect(screen.getByText('EMP-0042')).toBeInTheDocument();
  });

  it('shows each package at its price with its tests beneath, and totals both', async () => {
    fakeApi({ ...signedIn(deskSession), [`GET ${BILLS_PATH}/${hcBill.id}`]: json(hcBill) });
    renderApp(BILL);

    expect(await screen.findByRole('row', { name: /HC Fixture health check Package ₹500/ })).toBeInTheDocument();
    expect(screen.getByRole('row', { name: /1 TSH Thyroid stimulating hormone ₹300/ })).toBeInTheDocument();
    expect(screen.getByRole('row', { name: /2 CBC Complete blood count In package/ })).toBeInTheDocument();
    expect(screen.getByRole('row', { name: /3 ABO Blood group In package/ })).toBeInTheDocument();
    expect(screen.getByRole('row', { name: /Total ₹800/ })).toBeInTheDocument();
  });

  it('names its site by address, GSTIN and registration, and ends with the words of the lab [REQ-BILL-019]', async () => {
    const supplier = {
      ...cbcBill.supplier,
      address: '1 Main Road\nGurugram 122001',
      gstin: '06AAAAA0000A1Z6',
      registration: { label: 'Registration number', number: 'HR/0001' },
      sacCode: '999316',
      statement: 'Authorised signatory',
    };
    fakeApi({ ...signedIn(deskSession), [`GET ${BILLS_PATH}/${cbcBill.id}`]: json({ ...cbcBill, supplier }) });

    renderApp(BILL);

    expect(await screen.findByText(/1 Main Road\s+Gurugram 122001/)).toBeInTheDocument();
    expect(screen.getByText('06AAAAA0000A1Z6')).toBeInTheDocument();
    expect(screen.getByText('HR/0001')).toBeInTheDocument();
    expect(screen.getByText('999316')).toBeInTheDocument();
    expect(screen.getByText('Authorised signatory')).toBeInTheDocument();
  });

  it("sends the patient the bill's amounts, and says when they were last sent [REQ-BILL-032]", async () => {
    const messages = `POST ${BILLS_PATH}/${cbcBill.id}/messages`;
    const api = fakeApi({
      ...signedIn(deskSession),
      [`GET ${BILLS_PATH}/${cbcBill.id}`]: json(cbcBill),
      [`GET ${REFUNDS_PATH}`]: json({ items: [] }),
      [messages]: json({ ...cbcBill, message: { channel: 'sms', sentAt: '2026-12-14T04:40:00Z' } }, 201),
    });
    const { user } = renderApp(BILL);

    await user.click(await screen.findByRole('button', { name: 'Send the amounts to the patient' }));

    expect(await screen.findByText(/^Sent to the patient by SMS on .*10:10/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Send the amounts again' })).toBeEnabled();
    expect(api.sentTo(messages)[0]?.headers.get('Idempotency-Key')).toMatch(UUID);
  });

  it('says so when the patient agreed to neither channel [REQ-BILL-032]', async () => {
    fakeApi({
      ...signedIn(deskSession),
      [`GET ${BILLS_PATH}/${cbcBill.id}`]: json(cbcBill),
      [`GET ${REFUNDS_PATH}`]: json({ items: [] }),
      [`POST ${BILLS_PATH}/${cbcBill.id}/messages`]: problem(422, 'BILLING_PATIENT_NOT_REACHABLE'),
    });
    const { user } = renderApp(BILL);

    await user.click(await screen.findByRole('button', { name: 'Send the amounts to the patient' }));

    expect(await screen.findByRole('alert')).toHaveTextContent("hasn't agreed to bills by WhatsApp or SMS");
  });

  it('offers no message for a cancelled bill [REQ-BILL-032]', async () => {
    fakeApi({
      ...signedIn(deskSession),
      [`GET ${BILLS_PATH}/${cbcBill.id}`]: json({ ...cbcBill, status: 'cancelled', duePaise: 0 }),
      [`GET ${REFUNDS_PATH}`]: json({ items: [] }),
    });
    renderApp(BILL);

    expect(await screen.findByRole('heading', { level: 1, name: 'Bill of Supply' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Send the amounts to the patient' })).not.toBeInTheDocument();
  });

  it('takes cash, then starts a new payment for the rest', async () => {
    const part = paidBill(cbcBill, 20000, 'cash');
    const api = fakeApi({
      ...signedIn(deskSession),
      [`GET ${BILLS_PATH}/${cbcBill.id}`]: json(cbcBill),
      [PAY]: [json(part, 201), json(paidBill(part, 25000, 'cash'), 201)],
    });
    const { user } = renderApp(BILL);

    const amount = await screen.findByRole('textbox', { name: 'Amount (₹)' });
    // The desk types what it was handed: a part payment is never recorded as the whole.
    expect(amount).toHaveValue('');
    await user.type(amount, '200');
    await user.click(screen.getByRole('button', { name: 'Record payment' }));

    expect(await screen.findByText('₹200 received in cash.')).toBeInTheDocument();
    expect(screen.getByRole('row', { name: 'Due ₹250' })).toBeInTheDocument();
    expect(screen.getByRole('row', { name: /Cash — Desk Tester ₹200/ })).toBeInTheDocument();
    await user.type(await screen.findByRole('textbox', { name: 'Amount (₹)' }), '250');
    await user.click(screen.getByRole('button', { name: 'Record payment' }));

    expect(await screen.findByText('₹250 received in cash.')).toBeInTheDocument();
    expect(screen.getByText('Paid in full')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Record payment' })).not.toBeInTheDocument();
    const [first, second] = api.sentTo(PAY);
    expect(first?.body).toEqual({ method: 'cash', amountPaise: 20000 });
    expect(second?.body).toEqual({ method: 'cash', amountPaise: 25000 });
    expect(first?.headers.get('Idempotency-Key')).not.toBe(second?.headers.get('Idempotency-Key'));
  });

  it('records UPI with its reference, and shows a reference already used at its field', async () => {
    const api = fakeApi({
      ...signedIn(deskSession),
      [`GET ${BILLS_PATH}/${cbcBill.id}`]: json(cbcBill),
      [PAY]: [
        problem(400, 'BILLING_PAYMENT_INVALID', [{ field: 'reference', code: 'Used' }]),
        json(paidBill(cbcBill, 45000, 'upi', '612345678902'), 201),
      ],
    });
    const { user } = renderApp(BILL);

    await user.click(await screen.findByRole('radio', { name: 'UPI' }));
    await user.type(screen.getByRole('textbox', { name: 'Amount (₹)' }), '450');
    await user.click(screen.getByRole('button', { name: 'Record payment' }));
    expect(await screen.findByText('Enter the reference.')).toBeInTheDocument();
    const reference = screen.getByRole('textbox', { name: 'UPI reference' });
    await user.type(reference, '612345678901');
    await user.click(screen.getByRole('button', { name: 'Record payment' }));

    expect(await screen.findByText('A payment with this reference is already recorded.')).toBeInTheDocument();
    expect(reference).toHaveFocus();
    expect(screen.queryByText(/can't be recorded as it is/)).not.toBeInTheDocument();
    await user.clear(reference);
    await user.type(reference, '612345678902');
    await user.click(screen.getByRole('button', { name: 'Record payment' }));

    expect(await screen.findByText('₹450 received by UPI.')).toBeInTheDocument();
    expect(api.sentTo(PAY)[1]?.body).toEqual({ method: 'upi', amountPaise: 45000, reference: '612345678902' });
  });

  it('[REQ-BILL-018] records a card with the number on its slip, and refuses the number on the card', async () => {
    const api = fakeApi({
      ...signedIn(deskSession),
      [`GET ${BILLS_PATH}/${cbcBill.id}`]: json(cbcBill),
      [PAY]: json(paidBill(cbcBill, 45000, 'card', '700000000001'), 201),
    });
    const { user } = renderApp(BILL);

    await user.click(await screen.findByRole('radio', { name: 'Card' }));
    await user.type(screen.getByRole('textbox', { name: 'Amount (₹)' }), '450');
    const reference = screen.getByRole('textbox', { name: 'RRN on the charge slip' });
    await user.type(reference, '4111111111111111');
    await user.click(screen.getByRole('button', { name: 'Record payment' }));
    expect(reference).toHaveAccessibleDescription(/doesn't look like/);
    expect(api.sentTo(PAY)).toHaveLength(0);
    await user.clear(reference);
    await user.type(reference, '700000000001');
    await user.click(screen.getByRole('button', { name: 'Record payment' }));

    expect(await screen.findByText('₹450 received by card.')).toBeInTheDocument();
    expect(api.sentTo(PAY)[0]?.body).toEqual({ method: 'card', amountPaise: 45000, reference: '700000000001' });
  });

  it("says why cash can't be taken", async () => {
    fakeApi({
      ...signedIn(deskSession),
      [`GET ${BILLS_PATH}/${cbcBill.id}`]: json(cbcBill),
      [PAY]: problem(422, 'BILLING_CASH_LIMIT'),
    });
    const { user } = renderApp(BILL);

    await user.type(await screen.findByRole('textbox', { name: 'Amount (₹)' }), '450');
    await user.click(screen.getByRole('button', { name: 'Record payment' }));

    expect(
      await screen.findByText(
        "Cash of ₹2 lakh or more can't be taken for one bill, or from one patient in a day. Take the rest another way.",
      ),
    ).toBeInTheDocument();
  });
});

describe('bill numbering', () => {
  it("shows each site's prefix and next bill, and sets one until the site's first bill", async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${PREFIXES}`]: json({ items: [mainPrefix, longCodePrefix] }),
      [`GET ${WORDINGS}`]: json({ items: [] }),
      [`PUT ${PREFIXES}/${longCodePrefix.siteId}`]: [
        problem(400, 'BILLING_PREFIX_INVALID', [{ field: 'prefix', code: 'Taken' }]),
        json({ ...longCodePrefix, prefix: 'KT1', nextNumber: 'KT1/2627/000001' }),
      ],
    });
    const { user } = renderApp('/');

    await user.click(await screen.findByRole('link', { name: 'Bill numbering' }));
    const main = within(await screen.findByRole('row', { name: /Main Road/ }));
    expect(main.getByText('MAIN/2627/000002')).toBeInTheDocument();
    expect(main.getByText('Fixed')).toBeInTheDocument();
    const kothrud = within(screen.getByRole('row', { name: /Kothrud/ }));
    expect(kothrud.getByText("Not set: this site can't bill until it has one.")).toBeInTheDocument();

    await user.click(kothrud.getByRole('button', { name: 'Change prefix of Demo Diagnostics, Kothrud' }));
    const prefix = screen.getByRole('textbox', { name: 'Prefix' });
    expect(prefix).toHaveFocus();
    await user.type(prefix, '1k');
    await user.click(screen.getByRole('button', { name: 'Save prefix' }));
    expect(screen.getByText('Enter a letter, then up to three letters or digits, such as GGN1.')).toBeInTheDocument();
    await user.clear(prefix);
    await user.type(prefix, 'main');
    await user.click(screen.getByRole('button', { name: 'Save prefix' }));
    expect(await screen.findByText('Another site uses this, as its prefix or its code.')).toBeInTheDocument();
    await user.clear(prefix);
    await user.type(prefix, 'kt1');
    await user.click(screen.getByRole('button', { name: 'Save prefix' }));

    expect(await screen.findByText("Demo Diagnostics, Kothrud's bills now start KT1.")).toBeInTheDocument();
    expect(screen.getByText('KT1/2627/000001')).toBeInTheDocument();
    expect(api.sentTo(`PUT ${PREFIXES}/${longCodePrefix.siteId}`).map((request) => request.body)).toEqual([
      { prefix: 'MAIN' },
      { prefix: 'KT1' },
    ]);
  });

  it("has each site's accounting code and closing words beside it [REQ-BILL-019]", async () => {
    const wording: BillWording = {
      siteId: mainPrefix.siteId,
      siteCode: 'MAIN',
      siteName: 'Demo Diagnostics, Main Road',
    };
    const said = { sacCode: '999316', statement: 'Authorised signatory' };
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${PREFIXES}`]: json({ items: [mainPrefix] }),
      [`GET ${WORDINGS}`]: json({ items: [wording] }),
      [`PUT ${WORDINGS}/${wording.siteId}`]: json({ ...wording, ...said }),
    });
    const { user } = renderApp('/bill-numbering');

    const card = within(await screen.findByRole('region', { name: 'What bills say of the lab' }));
    expect(await card.findByText('No address yet')).toBeInTheDocument();
    await user.click(card.getByRole('button', { name: "Change what Demo Diagnostics, Main Road's bills say" }));
    const code = card.getByRole('textbox', { name: 'SAC code' });
    await user.type(code, '12');
    await user.click(card.getByRole('button', { name: 'Save' }));
    expect(card.getByText('Enter 4 to 6 digits starting 99.')).toBeInTheDocument();
    expect(code).toHaveFocus();
    await user.clear(code);
    await user.type(code, said.sacCode);
    await user.type(card.getByRole('textbox', { name: 'Closing words' }), said.statement);
    await user.click(card.getByRole('button', { name: 'Save' }));

    expect(
      await card.findByText("Demo Diagnostics, Main Road's bills issued from now on say this."),
    ).toBeInTheDocument();
    expect(card.getByText('Authorised signatory')).toBeInTheDocument();
    expect(api.sentTo(`PUT ${WORDINGS}/${wording.siteId}`).map((request) => request.body)).toEqual([said]);
  });

  it("isn't offered to the desk", async () => {
    fakeApi(signedIn(deskSession));

    renderApp('/');

    expect(await screen.findByRole('link', { name: /Patients/ })).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Bill numbering' })).not.toBeInTheDocument();
  });
});
