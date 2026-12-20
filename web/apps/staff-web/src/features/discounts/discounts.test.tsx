import type { DiscountRule } from '@labos/api-client/pricing';
import { screen, within } from '@testing-library/react';
import { fakeApi, json, problem } from '../../test/fake-api';
import {
  adminSession,
  approvedDiscount,
  BILLS_PATH,
  cbcBill,
  cbcVisit,
  deskSession,
  DISCOUNTS_PATH,
  pendingDiscount,
  signedIn,
  SPECIMENS_PATH,
  VISITS_PATH,
} from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const VISIT = `/visits/${cbcVisit.id}`;
const PENDING = '/api/v1/billing/pending-discounts';
const RULES = '/api/v1/pricing/discount-rules';
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;

const rules: DiscountRule[] = [
  { role: 'front_desk', limitPercent: 0 },
  { role: 'accounts', limitPercent: 0 },
  { role: 'lab_admin', limitPercent: 100 },
];

function visitReplies(discounts: unknown[]) {
  return {
    [`GET ${VISITS_PATH}/${cbcVisit.id}`]: json(cbcVisit),
    [`GET ${BILLS_PATH}`]: json({ items: [] }),
    [`GET ${SPECIMENS_PATH}`]: json({ items: [] }),
    [`GET ${DISCOUNTS_PATH}`]: json({ items: discounts }),
  };
}

describe("a visit's discount", () => {
  it('is asked for as a percent with a reason, and waits above the limit', async () => {
    const api = fakeApi({
      ...signedIn(deskSession),
      ...visitReplies([]),
      [`GET ${DISCOUNTS_PATH}`]: [json({ items: [] }), json({ items: [pendingDiscount] })],
      [`POST ${DISCOUNTS_PATH}`]: json(pendingDiscount, 201),
    });
    const { user } = renderApp(VISIT);

    const card = within(await screen.findByRole('region', { name: 'Bill' }));
    await user.click(await card.findByRole('button', { name: 'Give a discount' }));
    const form = within(card.getByRole('form', { name: 'Discount on ₹450' }));
    await user.click(form.getByRole('button', { name: 'Ask for discount' }));
    expect(form.getByRole('textbox', { name: 'Percent' })).toHaveAccessibleDescription(
      "1 to 100, of the visit's total. The total to pay is rounded up to the rupee, so the discount is never more than asked. Enter the percent.",
    );
    expect(form.getByRole('textbox', { name: 'Percent' })).toHaveFocus();
    expect(api.sentTo(`POST ${DISCOUNTS_PATH}`)).toHaveLength(0);

    await user.type(form.getByRole('textbox', { name: 'Percent' }), '10');
    await user.type(form.getByRole('textbox', { name: 'Reason' }), 'Senior citizen');
    await user.click(form.getByRole('button', { name: 'Ask for discount' }));

    expect(await card.findByText('Discount sent for approval. It is above your limit.')).toBeInTheDocument();
    const sent = api.sentTo(`POST ${DISCOUNTS_PATH}`);
    expect(sent[0]?.body).toEqual({ visitId: cbcVisit.id, percent: 10, reason: 'Senior citizen' });
    expect(sent[0]?.headers.get('Idempotency-Key')).toMatch(UUID);
    expect(await card.findByText('Waiting for approval')).toBeInTheDocument();
    expect(card.getByText('₹45 (10%)')).toBeInTheDocument();
    expect(card.getByRole('button', { name: 'Make bill' })).toBeDisabled();
  });

  it('places an amount more than the total at its field', async () => {
    fakeApi({
      ...signedIn(deskSession),
      ...visitReplies([]),
      [`POST ${DISCOUNTS_PATH}`]: problem(400, 'BILLING_DISCOUNT_INVALID', [
        { field: 'amountPaise', code: 'MoreThanTotal' },
      ]),
    });
    const { user } = renderApp(VISIT);

    const card = within(await screen.findByRole('region', { name: 'Bill' }));
    await user.click(await card.findByRole('button', { name: 'Give a discount' }));
    await user.click(card.getByRole('radio', { name: 'An amount' }));
    await user.type(card.getByRole('textbox', { name: 'Amount (₹)' }), '400');
    await user.type(card.getByRole('textbox', { name: 'Reason' }), 'Camp');
    await user.click(card.getByRole('button', { name: 'Ask for discount' }));

    expect(await card.findByText("That is more than the visit's total.")).toBeInTheDocument();
    expect(card.getByRole('textbox', { name: 'Amount (₹)' })).toHaveFocus();
  });

  it('is withdrawn at the version the desk saw, and the visit is billed in full', async () => {
    const api = fakeApi({
      ...signedIn(deskSession),
      ...visitReplies([]),
      [`GET ${DISCOUNTS_PATH}`]: [json({ items: [approvedDiscount] }), json({ items: [] })],
      [`POST ${DISCOUNTS_PATH}/${approvedDiscount.id}/withdrawal`]: json({ ...approvedDiscount, status: 'withdrawn' }),
    });
    const { user } = renderApp(VISIT);

    const card = within(await screen.findByRole('region', { name: 'Bill' }));
    expect(await card.findByText('Approved')).toBeInTheDocument();
    expect(card.getByRole('button', { name: 'Make bill' })).toBeEnabled();
    await user.click(card.getByRole('button', { name: 'Withdraw discount' }));

    expect(await card.findByText('Discount withdrawn.')).toBeInTheDocument();
    const sent = api.sentTo(`POST ${DISCOUNTS_PATH}/${approvedDiscount.id}/withdrawal`);
    expect(sent[0]?.headers.get('If-Match')).toBe('"2"');
    expect(await card.findByRole('button', { name: 'Give a discount' })).toBeInTheDocument();
  });

  it('says why the last one was refused', async () => {
    fakeApi({
      ...signedIn(deskSession),
      ...visitReplies([{ ...pendingDiscount, status: 'refused', decidedBy: 'Admin Tester', note: 'Not eligible' }]),
    });

    renderApp(VISIT);

    const card = within(await screen.findByRole('region', { name: 'Bill' }));
    expect(await card.findByText('Not eligible')).toBeInTheDocument();
    expect(card.getByText(/The last discount was refused by Admin Tester/)).toBeInTheDocument();
  });
});

describe('a bill with a discount', () => {
  it('shows its subtotal, the discount with its reason, and the total', async () => {
    fakeApi({
      ...signedIn(deskSession),
      [`GET ${BILLS_PATH}/${cbcBill.id}`]: json({
        ...cbcBill,
        subtotalPaise: 45000,
        discount: { amountPaise: 4500, reason: 'Senior citizen' },
        totalPaise: 40500,
        duePaise: 40500,
      }),
    });

    renderApp(`/bills/${cbcBill.id}`);

    expect(await screen.findByRole('row', { name: 'Subtotal ₹450' })).toBeInTheDocument();
    expect(screen.getByRole('row', { name: 'Discount: Senior citizen − ₹45' })).toBeInTheDocument();
    expect(screen.getByRole('row', { name: 'Total ₹405' })).toBeInTheDocument();
  });
});

describe('discounts to approve', () => {
  it('approves one within the limit at the version the approver saw', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${PENDING}`]: [json({ items: [pendingDiscount] }), json({ items: [] })],
      [`POST ${DISCOUNTS_PATH}/${pendingDiscount.id}/approval`]: json(approvedDiscount),
    });
    const { user } = renderApp('/discounts');

    const row = within(await screen.findByRole('row', { name: new RegExp(cbcVisit.number) }));
    expect(row.getByText('₹45 (10%)')).toBeInTheDocument();
    expect(row.getByText('Senior citizen')).toBeInTheDocument();
    await user.click(row.getByRole('button', { name: `Approve discount on visit ${cbcVisit.number}` }));

    expect(await screen.findByText(`Discount on visit ${cbcVisit.number} approved.`)).toBeInTheDocument();
    expect(api.sentTo(`POST ${DISCOUNTS_PATH}/${pendingDiscount.id}/approval`)[0]?.headers.get('If-Match')).toBe('"1"');
    expect(await screen.findByText('No discount is waiting.')).toBeInTheDocument();
  });

  it("marks one that isn't the approver's, and refuses it with a note", async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${PENDING}`]: [json({ items: [{ ...pendingDiscount, approvable: false }] }), json({ items: [] })],
      [`POST ${DISCOUNTS_PATH}/${pendingDiscount.id}/refusal`]: json({ ...pendingDiscount, status: 'refused' }),
    });
    const { user } = renderApp('/discounts');

    const row = within(await screen.findByRole('row', { name: new RegExp(cbcVisit.number) }));
    expect(row.getByText('Not yours to approve')).toBeInTheDocument();
    expect(row.queryByRole('button', { name: /^Approve/ })).not.toBeInTheDocument();
    await user.click(row.getByRole('button', { name: `Refuse discount on visit ${cbcVisit.number}` }));
    const form = within(screen.getByRole('form', { name: `Refuse discount on visit ${cbcVisit.number}` }));
    await user.click(form.getByRole('button', { name: 'Refuse discount' }));
    expect(form.getByText('Enter why.')).toBeInTheDocument();

    await user.type(form.getByRole('textbox', { name: 'Why' }), 'Not eligible');
    await user.click(form.getByRole('button', { name: 'Refuse discount' }));

    expect(await screen.findByText(`Discount on visit ${cbcVisit.number} refused.`)).toBeInTheDocument();
    const sent = api.sentTo(`POST ${DISCOUNTS_PATH}/${pendingDiscount.id}/refusal`);
    expect(sent[0]?.body).toEqual({ note: 'Not eligible' });
    expect(sent[0]?.headers.get('If-Match')).toBe('"1"');
  });

  it("isn't offered to the desk", async () => {
    fakeApi(signedIn(deskSession));

    renderApp('/');

    expect(await screen.findByRole('link', { name: /Patients/ })).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Discounts to approve' })).not.toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Discount limits' })).not.toBeInTheDocument();
  });
});

describe('discount limits', () => {
  it("lets the admin set the desk's limit", async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${RULES}`]: json({ items: rules }),
      [`PUT ${RULES}/front_desk`]: json({
        role: 'front_desk',
        limitPercent: 10,
        setAt: '2026-12-14T04:30:00Z',
        setBy: 'Admin Tester',
      }),
    });
    const { user } = renderApp('/discount-limits');

    expect(await screen.findByRole('row', { name: /^Lab admin 100% The default/ })).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Change limit of Front desk' }));
    const limit = screen.getByRole('textbox', { name: 'Limit (%)' });
    await user.clear(limit);
    await user.type(limit, '101');
    await user.click(screen.getByRole('button', { name: 'Save limit' }));
    expect(screen.getByText('Enter a whole percent from 0 to 100.')).toBeInTheDocument();

    await user.clear(limit);
    await user.type(limit, '10');
    await user.click(screen.getByRole('button', { name: 'Save limit' }));

    expect(await screen.findByText('Front desk may now discount up to 10% without approval.')).toBeInTheDocument();
    expect(api.sentTo(`PUT ${RULES}/front_desk`)[0]?.body).toEqual({ limitPercent: 10 });
    expect(screen.getByRole('row', { name: /^Front desk 10% 14-12-2026/ })).toBeInTheDocument();
  });

  it('shows the desk the limits, without changing them', async () => {
    fakeApi({ ...signedIn(deskSession), [`GET ${RULES}`]: json({ items: rules }) });
    renderApp('/discount-limits');

    expect(await screen.findByRole('row', { name: 'Front desk 0% The default' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /^Change limit/ })).not.toBeInTheDocument();
  });
});
