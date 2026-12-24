import type { BillRegisterEntry } from '@labos/api-client/billing';
import { screen, within } from '@testing-library/react';
import { browser } from '../../app/browser';
import { fakeApi, json, problem } from '../../test/fake-api';
import { adminSession, cbcBill, deskSession, mainSite, signedIn, SITES_PATH } from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const REGISTERS = '/api/v1/billing/registers';

const issued: BillRegisterEntry = {
  billId: cbcBill.id,
  number: 'MAIN/2627/000001',
  issuedAt: '2026-12-14T04:35:00Z',
  patient: { number: cbcBill.patient.number, fullName: cbcBill.patient.fullName },
  subtotalPaise: 45000,
  discountPaise: 4500,
  totalPaise: 40500,
  duePaise: 0,
  status: 'issued',
};
const cancelled: BillRegisterEntry = {
  ...issued,
  billId: 'c2d3e4f5-a6b7-4c8d-9e0f-1a2b3c4d5e6f',
  number: 'MAIN/2627/000002',
  rateCard: 'Fixture Company',
  status: 'cancelled',
  cancelledAt: '2026-12-15T04:35:00Z',
};
const sites = { [`GET ${SITES_PATH}`]: json({ items: [mainSite] }) };

describe('the accounts registers', () => {
  it("list a site's bills and save them as a file made here [REQ-BILL-021]", async () => {
    const download = vi.spyOn(browser, 'download').mockImplementation(() => undefined);
    const api = fakeApi({
      ...signedIn(adminSession),
      ...sites,
      [`GET ${REGISTERS}/bills`]: json({ items: [issued, cancelled] }),
    });
    const { user } = renderApp('/registers');

    // What is cancelled stays on the register, and out of the total.
    expect(await screen.findByText('1 bill, ₹405 in all. Cancelled: 1.')).toBeInTheDocument();
    const table = within(screen.getByRole('table'));
    expect(table.getByText('MAIN/2627/000002')).toBeInTheDocument();
    expect(table.getByText('Patient pays')).toBeInTheDocument();
    expect(api.sentTo(`GET ${REGISTERS}/bills`)[0]?.query.get('siteId')).toBe(mainSite.id);

    await user.click(screen.getByRole('button', { name: 'Download CSV' }));

    const [name, content] = download.mock.calls[0] ?? [];
    expect(name).toMatch(/^bills_MAIN_\d{4}-\d{2}-\d{2}_\d{4}-\d{2}-\d{2}\.csv$/);
    expect(content).toContain('MAIN/2627/000001,');
    expect(content).toContain(',450.00,45.00,405.00,0.00,Issued,\r\n');
  });

  it('[REQ-BILL-022] list every movement of money with its reference, added up by method', async () => {
    const download = vi.spyOn(browser, 'download').mockImplementation(() => undefined);
    const paid = {
      at: '2026-12-14T04:40:00Z',
      kind: 'payment' as const,
      of: issued.number,
      patient: issued.patient,
      method: 'upi' as const,
      reference: 'UTR4500001234',
      amountPaise: 45000,
      by: 'Desk Tester',
    };
    fakeApi({
      ...signedIn(adminSession),
      ...sites,
      [`GET ${REGISTERS}/bills`]: json({ items: [] }),
      [`GET ${REGISTERS}/money`]: json({
        items: [
          paid,
          { ...paid, kind: 'reversal', amountPaise: -45000 },
          { ...paid, kind: 'refund', method: 'cash', reference: undefined, amountPaise: -500 },
        ],
      }),
    });
    const { user } = renderApp('/registers');
    await user.click(await screen.findByRole('radio', { name: 'Money in and out' }));

    expect(await screen.findByText(/UPI: ₹0 · Cash: .*₹5$/)).toBeInTheDocument();
    expect(screen.getAllByText('UTR4500001234')).toHaveLength(2);
    await user.click(screen.getByRole('button', { name: 'Download CSV' }));
    expect(download.mock.lastCall?.[1]).toContain(',-450.00,');
  });

  it('show what each payer still owes, by age', async () => {
    fakeApi({
      ...signedIn(adminSession),
      ...sites,
      [`GET ${REGISTERS}/bills`]: json({ items: [] }),
      [`GET ${REGISTERS}/dues-ageing`]: json({
        asOf: '2026-12-22',
        items: [
          {
            rateCard: 'Fixture Company',
            count: 2,
            upTo30Paise: 45000,
            upTo60Paise: 0,
            upTo90Paise: 0,
            over90Paise: 30000,
            totalPaise: 75000,
          },
        ],
      }),
    });
    const { user } = renderApp('/registers');

    expect(await screen.findByText('No bills were issued in these days.')).toBeInTheDocument();
    await user.click(screen.getByRole('radio', { name: 'Dues by age' }));

    expect(await screen.findByText('2 bills due, ₹750 in all.')).toBeInTheDocument();
    expect(screen.getByRole('cell', { name: '₹300' })).toBeInTheDocument();
    expect(screen.queryByRole('form', { name: 'Period' })).not.toBeInTheDocument();
  });

  it('ask for fewer days when there is too much to show', async () => {
    fakeApi({
      ...signedIn(adminSession),
      ...sites,
      [`GET ${REGISTERS}/bills`]: problem(422, 'BILLING_REGISTER_TOO_LONG'),
    });

    renderApp('/registers');

    expect(
      await screen.findByText('There are too many entries to show at once. Choose fewer days.'),
    ).toBeInTheDocument();
  });

  it("aren't for the front desk", async () => {
    fakeApi(signedIn(deskSession));

    renderApp('/registers');

    expect(await screen.findByText(/You don't have permission to do this/)).toBeInTheDocument();
  });
});
