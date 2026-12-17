import type { BillPrefix } from '@labos/api-client/billing';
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
  signedIn,
  VISITS_PATH,
} from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const BILL = `/bills/${cbcBill.id}`;
const PAY = `POST ${BILLS_PATH}/${cbcBill.id}/payments`;
const PREFIXES = '/api/v1/billing/bill-prefixes';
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

  it('shows the rate card its visit was priced on, and the reference', async () => {
    fakeApi({
      ...signedIn(deskSession),
      [`GET ${BILLS_PATH}/${cbcBill.id}`]: json({
        ...cbcBill,
        rateCard: { kind: 'corporate', name: 'Fixture Company', referenceLabel: 'Employee ID', reference: 'EMP-0042' },
      }),
    });
    renderApp(BILL);

    expect(await screen.findByText('Fixture Company (Company)')).toBeInTheDocument();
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

  it('takes cash, then starts a new payment for the rest', async () => {
    const part = paidBill(cbcBill, 20000, 'cash');
    const api = fakeApi({
      ...signedIn(deskSession),
      [`GET ${BILLS_PATH}/${cbcBill.id}`]: json(cbcBill),
      [PAY]: [json(part, 201), json(paidBill(part, 25000, 'cash'), 201)],
    });
    const { user } = renderApp(BILL);

    const amount = await screen.findByRole('textbox', { name: 'Amount (₹)' });
    expect(amount).toHaveValue('450');
    await user.clear(amount);
    await user.type(amount, '200');
    await user.click(screen.getByRole('button', { name: 'Record payment' }));

    expect(await screen.findByText('₹200 received in cash.')).toBeInTheDocument();
    expect(screen.getByRole('row', { name: 'Due ₹250' })).toBeInTheDocument();
    expect(screen.getByRole('row', { name: /Cash — Desk Tester ₹200/ })).toBeInTheDocument();
    expect(await screen.findByRole('textbox', { name: 'Amount (₹)' })).toHaveValue('250');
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
    await user.click(screen.getByRole('button', { name: 'Record payment' }));
    expect(await screen.findByText('Enter the UPI reference.')).toBeInTheDocument();
    const reference = screen.getByRole('textbox', { name: 'UPI reference' });
    await user.type(reference, '612345678901');
    await user.click(screen.getByRole('button', { name: 'Record payment' }));

    expect(await screen.findByText('A payment with this UPI reference is already recorded.')).toBeInTheDocument();
    expect(reference).toHaveFocus();
    expect(screen.queryByText(/can't be recorded as it is/)).not.toBeInTheDocument();
    await user.clear(reference);
    await user.type(reference, '612345678902');
    await user.click(screen.getByRole('button', { name: 'Record payment' }));

    expect(await screen.findByText('₹450 received by UPI.')).toBeInTheDocument();
    expect(api.sentTo(PAY)[1]?.body).toEqual({ method: 'upi', amountPaise: 45000, reference: '612345678902' });
  });

  it("says why cash can't be taken", async () => {
    fakeApi({
      ...signedIn(deskSession),
      [`GET ${BILLS_PATH}/${cbcBill.id}`]: json(cbcBill),
      [PAY]: problem(422, 'BILLING_CASH_LIMIT'),
    });
    const { user } = renderApp(BILL);

    await user.click(await screen.findByRole('button', { name: 'Record payment' }));

    expect(
      await screen.findByText(
        "Cash of ₹2 lakh or more can't be taken for one bill, or from one patient in a day. Take the rest by UPI.",
      ),
    ).toBeInTheDocument();
  });
});

describe('bill numbering', () => {
  it("shows each site's prefix and next bill, and sets one until the site's first bill", async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${PREFIXES}`]: json({ items: [mainPrefix, longCodePrefix] }),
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

  it("isn't offered to the desk", async () => {
    fakeApi(signedIn(deskSession));

    renderApp('/');

    expect(await screen.findByRole('link', { name: /Patients/ })).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Bill numbering' })).not.toBeInTheDocument();
  });
});
