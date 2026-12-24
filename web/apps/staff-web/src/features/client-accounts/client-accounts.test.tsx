import { screen, within } from '@testing-library/react';
import { vi } from 'vitest';
import { browser } from '../../app/browser';
import { fakeApi, json } from '../../test/fake-api';
import { adminSession, deskSession, mainSite, signedIn, SITES_PATH } from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const ACCOUNTS = '/api/v1/billing/client-accounts';
const CARD = '0197a000-0000-7000-8000-00000000c156';
const BILL = '0197a000-0000-7000-8000-00000000b156';
const accountant = { ...adminSession, permissions: [...adminSession.permissions, 'billing.register.view'] };

const account = {
  rateCardId: CARD,
  rateCard: 'Acme Steel',
  client: { legalName: 'Acme Steel Limited' },
  onCredit: true,
  count: 2,
  duePaise: 70_000,
  oldestIssuedAt: '2026-11-10T05:00:00Z',
  creditLimitPaise: 50_000,
  overLimit: true,
};

const entry = {
  billId: BILL,
  billNumber: 'GGN1/2627/00042',
  visitNumber: 'GGN1-2612-0001',
  patient: { number: 'P-000001', fullName: 'Fixture Patient' },
};

const statement = {
  rateCardId: CARD,
  rateCard: 'Acme Steel',
  client: { legalName: 'Acme Steel Limited', gstin: '06AAAAA0000A1Z6' },
  supplier: { legalName: 'Demo Diagnostics Private Limited' },
  siteName: 'Sector 14',
  from: '2026-12-01',
  until: '2026-12-31',
  openingPaise: 40_000,
  items: [
    { ...entry, at: '2026-12-02T05:00:00Z', kind: 'bill', amountPaise: 45_000 },
    {
      ...entry,
      at: '2026-12-03T05:00:00Z',
      kind: 'payment',
      method: 'bank-transfer',
      reference: 'TESTN52026120301',
      amountPaise: -15_000,
    },
  ],
  closingPaise: 70_000,
};

describe("the clients' accounts", () => {
  it('list what each client owes, and say who is over their limit [REQ-BILL-031]', async () => {
    fakeApi({ ...signedIn(accountant), [`GET ${ACCOUNTS}`]: json({ items: [account] }) });
    const { user } = renderApp('/');

    await user.click(await screen.findByRole('link', { name: 'Client accounts' }));

    const row = within(await screen.findByRole('row', { name: /Acme Steel/ }));
    expect(row.getByText('₹700')).toBeInTheDocument();
    expect(row.getByText('Over the limit')).toBeInTheDocument();
    expect(row.getByRole('link', { name: 'Acme Steel' })).toHaveAttribute('href', `/client-accounts/${CARD}`);
  });

  it('give a statement that carries the balance through each entry, to print or save [REQ-BILL-031]', async () => {
    const print = vi.spyOn(browser, 'print').mockImplementation(() => undefined);
    const download = vi.spyOn(browser, 'download').mockImplementation(() => undefined);
    fakeApi({
      ...signedIn(accountant),
      [`GET ${SITES_PATH}`]: json({ items: [mainSite] }),
      [`GET ${ACCOUNTS}/${CARD}/statement`]: json(statement),
    });
    const { user } = renderApp(`/client-accounts/${CARD}`);

    expect(await screen.findByRole('heading', { name: 'Statement of account' })).toBeInTheDocument();
    expect(screen.getByText('Acme Steel Limited')).toBeInTheDocument();
    expect(screen.getByText('06AAAAA0000A1Z6')).toBeInTheDocument();
    const balances = screen
      .getAllByRole('row')
      .slice(1)
      .map((row) => within(row).getAllByRole('cell').at(-1)?.textContent);
    expect(balances).toEqual(['₹400', '₹850', '₹700', '₹700']);
    expect(screen.getByText('Payment · Bank transfer · TESTN52026120301')).toBeInTheDocument();
    expect(screen.getByText(/isn't a bill/)).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Print the statement' }));
    expect(print).toHaveBeenCalledOnce();
    await user.click(screen.getByRole('button', { name: 'Download CSV' }));
    expect(download.mock.calls[0]?.[0]).toBe('statement_2026-12-01_2026-12-31.csv');
    expect(download.mock.calls[0]?.[1]).toContain('-150.00,700.00');
    await user.click(screen.getByRole('button', { name: 'Download for Excel' }));
    expect(download.mock.calls[1]?.[0]).toBe('statement_2026-12-01_2026-12-31.xlsx');
  });

  it("aren't in the desk's navigation", async () => {
    fakeApi(signedIn(deskSession));
    renderApp('/');

    expect(await screen.findByRole('navigation', { name: 'Main' })).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Client accounts' })).toBeNull();
  });
});
