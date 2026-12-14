import { formatDate, todayInIst } from '@labos/i18n';
import { screen, within } from '@testing-library/react';
import { fakeApi, json, problem } from '../../test/fake-api';
import {
  aboRate,
  adminSession,
  cbcRate,
  collectionCentre,
  complyEntitlements,
  deskSession,
  mainSite,
  RATES_PATH,
  signedIn,
  SITES_PATH,
} from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const RATES = `GET ${RATES_PATH}`;
const SET_PRICE = `POST ${RATES_PATH}/prices`;
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;

/** The ISO date [days] after today in India. */
function daysFromToday(days: number): string {
  const [year, month, day] = todayInIst().split('-').map(Number) as [number, number, number];
  return new Date(Date.UTC(year, month - 1, day + days)).toISOString().slice(0, 10);
}

/** The rate card's row for the test with [code]. */
function row(code: string) {
  return within(screen.getByRole('row', { name: (name) => name.startsWith(`${code} `) }));
}

describe('the walk-in rates', () => {
  it('shows each orderable test with its price now and the next change', async () => {
    const tomorrow = daysFromToday(1);
    fakeApi({
      ...signedIn(deskSession),
      [RATES]: json({
        items: [aboRate, { ...cbcRate, next: { amountPaise: 50000, effectiveFrom: `${tomorrow}T00:00:00+05:30` } }],
      }),
    });

    renderApp('/rates');

    expect(await screen.findByText('Not priced')).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'Walk-in rates' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Rates' })).toHaveAttribute('aria-current', 'page');
    expect(row('ABO').getByText('Not priced')).toBeInTheDocument();
    expect(row('CBC').getByText('₹450')).toBeInTheDocument();
    expect(row('CBC').getByText('since 01-12-2026')).toBeInTheDocument();
    expect(row('CBC').getByText(`₹500 from ${formatDate(tomorrow)}`)).toBeInTheDocument();
    // Only the admin sets prices.
    expect(screen.queryByRole('button', { name: /^Change price/ })).not.toBeInTheDocument();
  });

  it('lets the admin set a price from now', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [RATES]: json({ items: [aboRate, cbcRate] }),
      [SET_PRICE]: json({ ...aboRate, current: { amountPaise: 15050, effectiveFrom: new Date().toISOString() } }, 201),
    });
    const { user } = renderApp('/rates');

    await user.click(await screen.findByRole('button', { name: 'Change price of ABO' }));
    const form = within(screen.getByRole('form', { name: 'New price of ABO' }));
    expect(form.getByLabelText(/^Price/)).toHaveFocus();
    await user.type(form.getByLabelText(/^Price/), '150.50');
    await user.click(form.getByRole('button', { name: 'Set price' }));

    expect(await screen.findByText('ABO now costs ₹150.50.')).toBeInTheDocument();
    const [sent] = api.sentTo(SET_PRICE);
    expect(api.sentTo(SET_PRICE)).toHaveLength(1);
    expect(sent?.headers.get('Idempotency-Key')).toMatch(UUID);
    expect(sent?.body).toEqual({ testId: aboRate.testId, amountPaise: 15050 });
    expect(row('ABO').getByText('₹150.50')).toBeInTheDocument();
    expect(screen.queryByRole('form', { name: 'New price of ABO' })).not.toBeInTheDocument();
  });

  it('lets the admin schedule a price for a later day, and explains what to fix first', async () => {
    const tomorrow = daysFromToday(1);
    const api = fakeApi({
      ...signedIn(adminSession),
      [RATES]: json({ items: [cbcRate] }),
      [SET_PRICE]: json({ ...cbcRate, next: { amountPaise: 50000, effectiveFrom: `${tomorrow}T00:00:00+05:30` } }, 201),
    });
    const { user } = renderApp('/rates');

    await user.click(await screen.findByRole('button', { name: 'Change price of CBC' }));
    const form = within(screen.getByRole('form', { name: 'New price of CBC' }));
    await user.type(form.getByLabelText(/^Price/), 'five hundred');
    await user.click(form.getByLabelText('From the start of a later day'));
    await user.type(form.getByLabelText(/^Day/), formatDate(todayInIst()));
    await user.click(form.getByRole('button', { name: 'Set price' }));

    expect(form.getByText('Enter the price in rupees, such as 450 or 450.50.')).toBeInTheDocument();
    expect(form.getByText('Choose a day after today, or let it take effect now.')).toBeInTheDocument();
    expect(api.sentTo(SET_PRICE)).toEqual([]);

    await user.clear(form.getByLabelText(/^Price/));
    await user.type(form.getByLabelText(/^Price/), '500');
    await user.clear(form.getByLabelText(/^Day/));
    await user.type(form.getByLabelText(/^Day/), formatDate(tomorrow));
    await user.click(form.getByRole('button', { name: 'Set price' }));

    expect(await screen.findByText(`CBC will cost ₹500 from ${formatDate(tomorrow)}.`)).toBeInTheDocument();
    expect(api.sentTo(SET_PRICE)[0]?.body).toEqual({
      testId: cbcRate.testId,
      amountPaise: 50000,
      effectiveOn: tomorrow,
    });
    expect(row('CBC').getByText('₹450')).toBeInTheDocument();
  });

  it("shows the server's reason when a price can't be set", async () => {
    fakeApi({
      ...signedIn(adminSession),
      [RATES]: json({ items: [aboRate] }),
      [SET_PRICE]: problem(422, 'PRICING_TEST_NOT_ORDERABLE'),
    });
    const { user } = renderApp('/rates');

    await user.click(await screen.findByRole('button', { name: 'Change price of ABO' }));
    await user.type(screen.getByLabelText(/^Price/), '150');
    await user.click(screen.getByRole('button', { name: 'Set price' }));

    expect(await screen.findByText(/Only a test with an approved version can be priced/)).toBeInTheDocument();
    expect(screen.getByRole('form', { name: 'New price of ABO' })).toBeInTheDocument();
  });

  it("is not offered when the lab's plan doesn't include it", async () => {
    fakeApi({ ...signedIn(adminSession, complyEntitlements) });

    renderApp('/rates');

    expect(await screen.findByText(/plan/i)).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Rates' })).not.toBeInTheDocument();
  });
});

describe("a site's rate list", () => {
  it('lists every priced test for the site, with headings in English and Hindi, to print', async () => {
    fakeApi({
      ...signedIn(deskSession),
      [`GET ${SITES_PATH}`]: json({ items: [mainSite, collectionCentre] }),
      [RATES]: json({ items: [aboRate, cbcRate] }),
    });
    const { user, print } = renderApp('/rates/list');

    const sheet = within(await screen.findByRole('article', { name: 'Rate list / दर सूची' }));
    expect(sheet.getByText('Demo Diagnostics')).toBeInTheDocument();
    expect(sheet.getByText('Demo Diagnostics, Main Road')).toBeInTheDocument();
    expect(
      sheet.getByText(`Rates as on ${formatDate(todayInIst())} / ${formatDate(todayInIst())} की दरें`),
    ).toBeInTheDocument();
    expect(sheet.getByRole('columnheader', { name: 'Test / जाँच' })).toBeInTheDocument();
    expect(sheet.getByRole('columnheader', { name: 'Price / मूल्य' })).toBeInTheDocument();
    expect(sheet.getByRole('row', { name: 'CBC Complete blood count ₹450' })).toBeInTheDocument();
    expect(sheet.queryByText('ABO')).not.toBeInTheDocument();
    expect(sheet.getByText(/Prices include all charges/)).toBeInTheDocument();
    expect(sheet.getByText(/मूल्यों में सभी शुल्क शामिल हैं/)).toBeInTheDocument();

    await user.selectOptions(screen.getByLabelText('Site'), 'Demo Diagnostics, Kothrud');
    expect(sheet.getByText('Demo Diagnostics, Kothrud')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Print' }));
    expect(print).toHaveBeenCalledOnce();
  });
});
