import { formatDate, todayInIst } from '@labos/i18n';
import { screen, waitFor, within } from '@testing-library/react';
import { fakeApi, json, problem } from '../../test/fake-api';
import {
  aboRate,
  adminSession,
  cardSummaryOf,
  cbcRate,
  companyCard,
  collectionCentre,
  complyEntitlements,
  deskSession,
  hcPackageRate,
  mainSite,
  RATE_CARDS_PATH,
  RATES_PATH,
  schemeCard,
  signedIn,
  SITES_PATH,
} from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const RATES = `GET ${RATES_PATH}`;
const CARDS = `GET ${RATE_CARDS_PATH}`;
const CREATE_CARD = `POST ${RATE_CARDS_PATH}`;
const SCHEME = `${RATE_CARDS_PATH}/${schemeCard.id}`;
const SET_PRICE = `POST ${RATES_PATH}/prices`;
const SET_PACKAGE_PRICE = `POST ${RATES_PATH}/package-prices`;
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
      [CARDS]: json({ items: [] }),
      [RATES]: json({
        items: [aboRate, { ...cbcRate, next: { amountPaise: 50000, effectiveFrom: `${tomorrow}T00:00:00+05:30` } }],
        packages: [],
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

  it('finds a test or package by code or name, among many', async () => {
    fakeApi({
      ...signedIn(deskSession),
      [CARDS]: json({ items: [] }),
      [RATES]: json({ items: [aboRate, cbcRate], packages: [hcPackageRate] }),
    });
    const { user } = renderApp('/rates');

    const finder = await screen.findByRole('searchbox', { name: 'Find a test or package' });
    await user.type(finder, 'blood g');
    expect(screen.getByRole('row', { name: /^ABO / })).toBeInTheDocument();
    expect(screen.queryByRole('row', { name: /^CBC / })).not.toBeInTheDocument();
    expect(screen.queryByRole('region', { name: 'Packages' })).not.toBeInTheDocument();
    await user.clear(finder);
    await user.type(finder, 'abo');
    expect(screen.getByRole('row', { name: /^ABO / })).toBeInTheDocument();
    expect(
      within(screen.getByRole('region', { name: 'Packages' })).getByRole('row', { name: /^HC / }),
    ).toBeInTheDocument();
    await user.clear(finder);
    await user.type(finder, 'health');
    expect(screen.queryByRole('row', { name: /^ABO / })).not.toBeInTheDocument();
    expect(
      within(screen.getByRole('region', { name: 'Packages' })).getByRole('row', { name: /^HC / }),
    ).toBeInTheDocument();
    await user.clear(finder);
    await user.type(finder, 'nothing like it');
    expect(screen.getByText('No test or package matches.')).toBeInTheDocument();
  });

  it('shows a long list a page at a time, and the search still finds every test', async () => {
    const many = Array.from({ length: 120 }, (_, index) => {
      const code = `T${String(index + 1).padStart(3, '0')}`;
      return { ...aboRate, testId: `00000000-0000-4000-8000-${String(index).padStart(12, '0')}`, code, name: code };
    });
    fakeApi({ ...signedIn(deskSession), [CARDS]: json({ items: [] }), [RATES]: json({ items: many, packages: [] }) });
    const { user } = renderApp('/rates');

    expect(await screen.findByRole('row', { name: /^T050 / })).toBeInTheDocument();
    expect(screen.queryByRole('row', { name: /^T051 / })).not.toBeInTheDocument();
    expect(screen.getByText('Showing 50 of 120. Search to find one sooner.')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Show more' }));
    expect(screen.getByRole('row', { name: /^T100 / })).toBeInTheDocument();
    await user.type(screen.getByRole('searchbox', { name: 'Find a test or package' }), 't120');
    expect(screen.getByRole('row', { name: /^T120 / })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Show more' })).not.toBeInTheDocument();
  });

  it('lets the admin set a price from now', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [CARDS]: json({ items: [] }),
      [RATES]: json({ items: [aboRate, cbcRate], packages: [] }),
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

  it("lists the packages with their tests, and lets the admin set a package's price", async () => {
    const unpriced = {
      packageId: hcPackageRate.packageId,
      code: 'HC',
      name: hcPackageRate.name,
      tests: hcPackageRate.tests,
    };
    const api = fakeApi({
      ...signedIn(adminSession),
      [CARDS]: json({ items: [] }),
      [RATES]: json({ items: [cbcRate], packages: [unpriced] }),
      [SET_PACKAGE_PRICE]: json(hcPackageRate, 201),
    });
    const { user } = renderApp('/rates');

    const packages = within(await screen.findByRole('region', { name: 'Packages' }));
    expect(packages.getByRole('row', { name: /HC Fixture health check CBC, ABO Not priced/ })).toBeInTheDocument();
    await user.click(packages.getByRole('button', { name: 'Change price of HC' }));
    await user.type(screen.getByLabelText(/^Price/), '500');
    await user.click(screen.getByRole('button', { name: 'Set price' }));

    expect(await screen.findByText('HC now costs ₹500.')).toBeInTheDocument();
    expect(api.sentTo(SET_PACKAGE_PRICE)[0]?.body).toEqual({ packageId: hcPackageRate.packageId, amountPaise: 50000 });
    expect(packages.getByRole('row', { name: /HC Fixture health check CBC, ABO ₹500/ })).toBeInTheDocument();
  });

  it('lets the admin schedule a price for a later day, and explains what to fix first', async () => {
    const tomorrow = daysFromToday(1);
    const api = fakeApi({
      ...signedIn(adminSession),
      [CARDS]: json({ items: [] }),
      [RATES]: json({ items: [cbcRate], packages: [] }),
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
      [CARDS]: json({ items: [] }),
      [RATES]: json({ items: [aboRate], packages: [] }),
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

describe('rate cards', () => {
  it('lists the cards in use first, and only the admin makes one', async () => {
    fakeApi({
      ...signedIn(deskSession),
      [CARDS]: json({ items: [{ ...cardSummaryOf(companyCard), status: 'retired' }, cardSummaryOf(schemeCard)] }),
      [RATES]: json({ items: [cbcRate], packages: [] }),
    });
    renderApp('/rates');

    const cards = within(await screen.findByRole('region', { name: 'Rate cards' }));
    const rows = await cards.findAllByRole('row');
    expect(rows[1]).toHaveAccessibleName('Fixture Scheme Scheme Other tests refused In use');
    expect(rows[2]).toHaveAccessibleName('Fixture Company Company Other tests at walk-in rates Retired');
    expect(cards.getByRole('link', { name: 'Fixture Scheme' })).toHaveAttribute(
      'href',
      `/rates/cards/${schemeCard.id}`,
    );
    expect(cards.queryByRole('link', { name: 'New rate card' })).not.toBeInTheDocument();
  });

  it('lets the admin make a card, once for a retry, and says when its name is taken', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [CREATE_CARD]: [
        problem(400, 'PRICING_RATE_CARD_INVALID', [{ field: 'name', code: 'Taken' }]),
        json(schemeCard, 201),
      ],
      [`GET ${SCHEME}`]: json(schemeCard),
      [CARDS]: json({ items: [cardSummaryOf(schemeCard)] }),
    });
    const { user } = renderApp('/rates/cards/new');

    const form = within(await screen.findByRole('form', { name: 'New rate card' }));
    await user.click(form.getByRole('button', { name: 'Make card' }));
    expect(form.getByText("Enter the card's name.")).toBeInTheDocument();
    expect(api.sentTo(CREATE_CARD)).toEqual([]);

    await user.type(form.getByLabelText(/^Name/), ' Fixture Scheme ');
    await user.type(form.getByLabelText(/^What the desk notes/), 'Scheme card number');
    await user.click(form.getByRole('button', { name: 'Make card' }));
    expect(await form.findByText('Another card of the lab has this name.')).toBeInTheDocument();
    await user.click(form.getByRole('button', { name: 'Make card' }));

    expect(await screen.findByRole('heading', { name: /Fixture Scheme/ })).toBeInTheDocument();
    const [first, second] = api.sentTo(CREATE_CARD);
    expect(first?.body).toEqual({
      kind: 'scheme',
      name: 'Fixture Scheme',
      referenceLabel: 'Scheme card number',
      unlistedTests: 'refused',
      onCredit: false,
    });
    expect(first?.headers.get('Idempotency-Key')).toMatch(UUID);
    expect(second?.headers.get('Idempotency-Key')).toBe(first?.headers.get('Idempotency-Key'));
  });

  it("shows a card's prices, and lets the admin price a test on it and take one off", async () => {
    const tomorrow = daysFromToday(1);
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${SCHEME}`]: json(schemeCard),
      [`POST ${SCHEME}/prices`]: json(
        { ...aboRate, current: { amountPaise: 10000, effectiveFrom: new Date().toISOString() } },
        201,
      ),
      [`POST ${SCHEME}/withdrawals`]: json(
        { ...schemeCard.items[0], next: { effectiveFrom: `${tomorrow}T00:00:00+05:30` } },
        201,
      ),
    });
    const { user } = renderApp(`/rates/cards/${schemeCard.id}`);

    expect(
      await screen.findByText(/Scheme · Other tests refused · asks for the Scheme card number/),
    ).toBeInTheDocument();
    expect(row('ABO').getByText('Not on this card')).toBeInTheDocument();
    expect(row('CBC').getByText('₹300')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Take off ABO from this card' })).not.toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Change price of ABO' }));
    await user.type(screen.getByLabelText(/^Price/), '100');
    await user.click(screen.getByRole('button', { name: 'Set price' }));
    expect(await screen.findByText('ABO now costs ₹100.')).toBeInTheDocument();
    expect(api.sentTo(`POST ${SCHEME}/prices`)[0]?.body).toEqual({ testId: aboRate.testId, amountPaise: 10000 });

    await user.click(screen.getByRole('button', { name: 'Take off CBC from this card' }));
    const form = within(screen.getByRole('form', { name: 'Take CBC off this card' }));
    await user.click(form.getByLabelText('From the start of a later day'));
    await user.type(form.getByLabelText(/^Day/), formatDate(tomorrow));
    await user.click(form.getByRole('button', { name: 'Take off' }));
    expect(await screen.findByText(`CBC comes off this card from ${formatDate(tomorrow)}.`)).toBeInTheDocument();
    expect(row('CBC').getByText(`Comes off from ${formatDate(tomorrow)}`)).toBeInTheDocument();
    expect(api.sentTo(`POST ${SCHEME}/withdrawals`)[0]?.body).toEqual({
      testId: cbcRate.testId,
      effectiveOn: tomorrow,
    });
  });

  it('says a payer settles its bills later, once the admin ticks it [REQ-PRIC-008]', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${SCHEME}`]: json(schemeCard),
      [`PUT ${SCHEME}`]: json({ ...schemeCard, onCredit: true, version: 1 }),
    });
    const { user } = renderApp(`/rates/cards/${schemeCard.id}`);

    await user.click(await screen.findByRole('button', { name: 'Change card' }));
    const form = within(screen.getByRole('form', { name: 'Change Fixture Scheme' }));
    const onCredit = form.getByRole('checkbox', { name: 'This payer settles its bills later' });
    expect(onCredit).not.toBeChecked();
    await user.click(onCredit);
    await user.type(form.getByRole('textbox', { name: 'Credit limit (₹)' }), '50,000');
    await user.click(form.getByRole('button', { name: 'Save' }));

    expect(await screen.findByText(/bills settled later/)).toBeInTheDocument();
    expect(api.sentTo(`PUT ${SCHEME}`)[0]?.body).toMatchObject({ onCredit: true, creditLimitPaise: 5_000_000 });
  });

  it('names whom its bills are made out to, and says when a GSTIN is wrong [REQ-PRIC-009]', async () => {
    const client = { legalName: 'Fixture Hospitals Limited', address: 'Plot 1', gstin: '06AAAAA0000A1Z6' };
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${SCHEME}`]: json(schemeCard),
      [`PUT ${SCHEME}`]: [
        problem(400, 'PRICING_RATE_CARD_INVALID', [{ field: 'client.gstin', code: 'Pattern' }]),
        json({ ...schemeCard, client, version: 1 }),
      ],
    });
    const { user } = renderApp(`/rates/cards/${schemeCard.id}`);

    await user.click(await screen.findByRole('button', { name: 'Change card' }));
    const form = within(screen.getByRole('form', { name: 'Change Fixture Scheme' }));
    await user.type(form.getByRole('textbox', { name: 'GSTIN' }), '06aaaaa0001a1z6');
    await user.click(form.getByRole('button', { name: 'Save' }));
    expect(form.getByText('Enter the legal name the address or GSTIN belongs to.')).toBeInTheDocument();
    expect(api.sentTo(`PUT ${SCHEME}`)).toHaveLength(0);

    await user.type(form.getByRole('textbox', { name: 'Legal name' }), client.legalName);
    await user.type(form.getByRole('textbox', { name: 'Address' }), client.address);
    await user.click(form.getByRole('button', { name: 'Save' }));
    expect(await form.findByText(/This isn't a valid GSTIN/)).toBeInTheDocument();
    await user.clear(form.getByRole('textbox', { name: 'GSTIN' }));
    await user.type(form.getByRole('textbox', { name: 'GSTIN' }), '06aaaaa0000a1z6');
    await user.click(form.getByRole('button', { name: 'Save' }));

    await waitFor(() => {
      expect(api.sentTo(`PUT ${SCHEME}`)[1]?.body).toMatchObject({ client });
    });
  });

  it('lets the admin retire a card at its version', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${SCHEME}`]: json(schemeCard),
      [`PUT ${SCHEME}`]: json({ ...schemeCard, status: 'retired', version: 1 }),
    });
    const { user } = renderApp(`/rates/cards/${schemeCard.id}`);

    await user.click(await screen.findByRole('button', { name: 'Change card' }));
    const form = within(screen.getByRole('form', { name: 'Change Fixture Scheme' }));
    expect(form.queryByRole('radiogroup', { name: 'Kind' })).not.toBeInTheDocument();
    await user.click(form.getByLabelText('Retired: no new visits on it'));
    await user.click(form.getByRole('button', { name: 'Save' }));

    expect(await screen.findByText('Fixture Scheme is saved.')).toBeInTheDocument();
    expect(screen.getByText(/This card is retired/)).toBeInTheDocument();
    const [sent] = api.sentTo(`PUT ${SCHEME}`);
    expect(sent?.headers.get('If-Match')).toBe('"0"');
    expect(sent?.body).toEqual({
      name: 'Fixture Scheme',
      referenceLabel: 'Scheme card number',
      unlistedTests: 'refused',
      onCredit: false,
      status: 'retired',
    });
  });
});

describe("a site's rate list", () => {
  it('lists every priced test for the site, with headings in English and Hindi, to print', async () => {
    fakeApi({
      ...signedIn(deskSession),
      [`GET ${SITES_PATH}`]: json({ items: [mainSite, collectionCentre] }),
      [CARDS]: json({ items: [] }),
      [RATES]: json({ items: [aboRate, cbcRate], packages: [] }),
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
