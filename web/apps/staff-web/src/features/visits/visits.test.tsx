import type { OrderablePanel } from '@labos/api-client/orders';
import type { Quote } from '@labos/api-client/pricing';
import { screen, within } from '@testing-library/react';
import { fakeApi, json, problem, type SentRequest } from '../../test/fake-api';
import {
  aboRate,
  BILLS_PATH,
  DISCOUNTS_PATH,
  SPECIMENS_PATH,
  cbcRate,
  cbcVisit,
  cardSummaryOf,
  collectionCentre,
  companyCard,
  complyEntitlements,
  deskSession,
  fixtureDoctor,
  hcPackageRate,
  hcVisit,
  mainSite,
  patient,
  patientRecord,
  PRACTITIONERS_PATH,
  prescriptionsPath,
  ORDERABLE_PANELS_PATH,
  RATE_CARDS_PATH,
  RATES_PATH,
  schemeCard,
  signedIn,
  SITES_PATH,
  VISITS_PATH,
} from '../../test/fixtures';
import { renderApp } from '../../test/render-app';
import { ageOn } from './visit-format';

const NEW_VISIT = `/patients/${patient.id}/visits/new`;
const CREATE = `POST ${VISITS_PATH}`;
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;
/** An invented panel of the CBC and the blood group (ADR-113). */
const bloodPanel: OrderablePanel = {
  panelId: '8b9c0d1e-2f3a-4b4c-9d5e-6f7a8b9c0d1e',
  code: 'BLD',
  name: 'Fixture blood panel',
  tests: [
    { testId: cbcRate.testId, code: 'CBC' },
    { testId: aboRate.testId, code: 'ABO' },
  ],
};
const pricedAbo = { ...aboRate, current: { amountPaise: 15050, effectiveFrom: '2026-12-01T04:30:00Z' } };

/** The quote the server gives for the tests a request names, at the fixtures' prices on the card it names. */
function quoteOf(request: SentRequest): Response {
  const walkIn = new Map([cbcRate, pricedAbo].map((rate) => [rate.testId, rate]));
  const card = [schemeCard, companyCard].find((each) => each.id === request.query.get('rateCardId'));
  const onCard = new Map(card?.items.map((item) => [item.testId, item.current?.amountPaise]));
  const lines = request.query.getAll('testId').map((testId) => {
    const rate = walkIn.get(testId);
    const cardPrice = onCard.get(testId);
    return {
      testId,
      code: rate?.code ?? '',
      name: rate?.name ?? '',
      amountPaise: cardPrice ?? rate?.current?.amountPaise ?? 0,
      atWalkInRate: card !== undefined && cardPrice === undefined,
    };
  });
  const packages = request.query
    .getAll('packageId')
    .filter((packageId) => packageId === hcPackageRate.packageId)
    .map(() => ({
      packageId: hcPackageRate.packageId,
      code: hcPackageRate.code,
      name: hcPackageRate.name,
      tests: hcPackageRate.tests,
      amountPaise: hcPackageRate.current?.amountPaise ?? 0,
      atWalkInRate: card !== undefined,
    }));
  const quote: Quote = {
    lines,
    packages,
    totalPaise: [...lines, ...packages].reduce((total, line) => total + line.amountPaise, 0),
    pricedAt: '2026-12-14T04:30:00Z',
  };
  return json(quote);
}

function newVisitReplies() {
  return {
    ...signedIn(deskSession),
    ...patientRecord(),
    [`GET ${SITES_PATH}`]: json({ items: [mainSite, collectionCentre] }),
    [`GET ${RATES_PATH}`]: json({ items: [pricedAbo, cbcRate], packages: [hcPackageRate] }),
    [`GET ${RATE_CARDS_PATH}`]: json({ items: [] }),
    [`GET ${ORDERABLE_PANELS_PATH}`]: json({ items: [] }),
    'GET /api/v1/pricing/quote': quoteOf,
  };
}

/** The replies for a new visit where the lab has the scheme and company cards. */
function cardReplies() {
  return {
    ...newVisitReplies(),
    [`GET ${RATE_CARDS_PATH}`]: json({ items: [cardSummaryOf(companyCard), cardSummaryOf(schemeCard)] }),
    [`GET ${RATE_CARDS_PATH}/${schemeCard.id}`]: json(schemeCard),
    [`GET ${RATE_CARDS_PATH}/${companyCard.id}`]: json(companyCard),
  };
}

describe("the patient's visits", () => {
  it('lists each visit with its tests and total, and offers a new one', async () => {
    fakeApi({ ...signedIn(deskSession), ...patientRecord(patient, undefined, undefined, [cbcVisit]) });

    renderApp(`/patients/${patient.id}`);

    const visits = within(await screen.findByRole('region', { name: 'Visits' }));
    expect(await visits.findByRole('link', { name: 'MAIN-261214-0001' })).toHaveAttribute(
      'href',
      `/visits/${cbcVisit.id}`,
    );
    const row = within(visits.getByRole('row', { name: /MAIN-261214-0001/ }));
    expect(row.getByText('CBC')).toBeInTheDocument();
    expect(row.getByText('₹450')).toBeInTheDocument();
    expect(visits.getByRole('link', { name: 'New visit' })).toHaveAttribute('href', NEW_VISIT);
  });

  it("aren't shown on a plan without visits", async () => {
    fakeApi({ ...signedIn(deskSession, complyEntitlements), ...patientRecord() });

    renderApp(`/patients/${patient.id}`);

    expect(await screen.findByRole('heading', { name: patient.fullName })).toBeInTheDocument();
    expect(screen.queryByRole('region', { name: 'Visits' })).not.toBeInTheDocument();
  });
});

describe('making a visit', () => {
  beforeEach(() => {
    localStorage.clear();
  });

  it('finds tests by code or name, shows the total, and makes the visit at the chosen site', async () => {
    const api = fakeApi({
      ...newVisitReplies(),
      [CREATE]: json({ ...cbcVisit, priority: 'urgent', patient: { ...cbcVisit.patient, pregnant: false } }, 201),
      [`GET ${VISITS_PATH}/${cbcVisit.id}`]: json(cbcVisit),
      [`GET ${prescriptionsPath(cbcVisit.id)}`]: json({ items: [], maxFiles: 5 }),
      [`GET ${BILLS_PATH}`]: json({ items: [] }),
      [`GET ${DISCOUNTS_PATH}`]: json({ items: [] }),
      [`GET ${SPECIMENS_PATH}`]: json({ items: [] }),
    });
    const { user } = renderApp(NEW_VISIT);

    const finder = await screen.findByRole('searchbox', { name: 'Find a test, panel or package' });
    expect(finder).toHaveFocus();
    await user.type(finder, 'cbc{Enter}');
    await user.type(finder, 'blood gr');
    await user.click(screen.getByRole('button', { name: 'Add ABO' }));
    const tests = within(screen.getByRole('region', { name: 'Tests' }));
    expect(tests.getByRole('row', { name: /CBC Complete blood count ₹450/ })).toBeInTheDocument();
    expect(tests.getByRole('row', { name: /ABO Blood group ₹150.50/ })).toBeInTheDocument();
    expect(await tests.findByText('₹600.50')).toBeInTheDocument();

    await user.click(tests.getByRole('button', { name: 'Remove ABO' }));
    expect(await tests.findAllByText('₹450')).toHaveLength(2);
    await user.selectOptions(screen.getByLabelText('Site'), 'Demo Diagnostics, Kothrud');
    await user.click(screen.getByRole('radio', { name: 'Urgent' }));
    await user.click(screen.getByRole('radio', { name: 'No' }));
    await user.click(screen.getByRole('button', { name: 'Make visit' }));

    expect(await screen.findByText('Visit MAIN-261214-0001 made. Call it out to the patient.')).toBeInTheDocument();
    const [sent] = api.sentTo(CREATE);
    expect(api.sentTo(CREATE)).toHaveLength(1);
    expect(sent?.headers.get('Idempotency-Key')).toMatch(UUID);
    expect(sent?.body).toEqual({
      siteId: collectionCentre.id,
      patientId: patient.id,
      priority: 'urgent',
      testIds: [cbcRate.testId],
      pregnant: false,
    });
    expect(api.unexpected).toEqual([]);
  });

  it('names the referring doctor, found by name or added by their registration', async () => {
    const api = fakeApi({
      ...newVisitReplies(),
      [`GET ${PRACTITIONERS_PATH}`]: (request: SentRequest) =>
        json({ items: request.query.get('query') === 'anil' ? [fixtureDoctor] : [] }),
      [`POST ${PRACTITIONERS_PATH}`]: json(
        { ...fixtureDoctor, id: 'a7b8c9d0-e1f2-4a3b-8c4d-5e6f7a8b9c04', fullName: 'Sunita Fixturerao' },
        201,
      ),
      [CREATE]: json(
        { ...cbcVisit, referringDoctor: { practitionerId: fixtureDoctor.id, fullName: fixtureDoctor.fullName } },
        201,
      ),
      [`GET ${VISITS_PATH}/${cbcVisit.id}`]: json(cbcVisit),
      [`GET ${BILLS_PATH}`]: json({ items: [] }),
      [`GET ${DISCOUNTS_PATH}`]: json({ items: [] }),
      [`GET ${SPECIMENS_PATH}`]: json({ items: [] }),
    });
    const { user } = renderApp(NEW_VISIT);

    await user.type(await screen.findByRole('searchbox', { name: 'Find a test, panel or package' }), 'cbc{Enter}');
    const doctor = screen.getByRole('searchbox', { name: 'Referring doctor' });
    await user.type(doctor, 'anil');
    await user.click(await screen.findByRole('button', { name: /^Choose ?Dr Anil Fixturemehta, MBBS, MD/ }));
    expect(screen.getByText(/^Medical council, Maharashtra ·/)).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Change' }));

    await user.type(screen.getByRole('searchbox', { name: 'Referring doctor' }), 'sunita');
    expect(await screen.findByText(/No doctor in the lab's list matches/)).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Add a doctor' }));
    const adding = within(screen.getByRole('group', { name: 'Add a doctor' }));
    await user.click(adding.getByRole('button', { name: 'Add doctor' }));
    expect(adding.getByRole('textbox', { name: 'Name' })).toHaveAccessibleDescription(/Enter the doctor's name\./);
    expect(api.sentTo(CREATE)).toEqual([]);
    await user.type(adding.getByRole('textbox', { name: 'Name' }), 'Dr Sunita Fixturerao');
    await user.selectOptions(adding.getByRole('combobox', { name: 'State of registration' }), 'Maharashtra');
    await user.type(adding.getByRole('textbox', { name: 'Registration number' }), 'mmc 9876{Enter}');
    expect(await screen.findByText('Dr Sunita Fixturerao, MBBS, MD')).toBeInTheDocument();
    expect(api.sentTo(`POST ${PRACTITIONERS_PATH}`)[0]?.body).toEqual({
      fullName: 'Dr Sunita Fixturerao',
      registerKind: 'medical',
      registerState: 'IN-MH',
      registrationNumber: 'MMC9876',
    });

    await user.click(screen.getByRole('button', { name: 'Make visit' }));
    expect(await screen.findByText('Visit MAIN-261214-0001 made. Call it out to the patient.')).toBeInTheDocument();
    expect(api.sentTo(CREATE)[0]?.body).toMatchObject({
      referringPractitionerId: 'a7b8c9d0-e1f2-4a3b-8c4d-5e6f7a8b9c04',
    });
  });

  it('asks for a test first, and starts at the site this device used last', async () => {
    localStorage.setItem('labos.visit-site', collectionCentre.id);
    const api = fakeApi(newVisitReplies());
    const { user } = renderApp(NEW_VISIT);

    expect(await screen.findByLabelText('Site')).toHaveValue(collectionCentre.id);
    await user.click(screen.getByRole('button', { name: 'Make visit' }));

    expect(screen.getByText('Add at least one test.')).toBeInTheDocument();
    expect(screen.getByRole('searchbox', { name: 'Find a test, panel or package' })).toHaveFocus();
    expect(api.sentTo(CREATE)).toEqual([]);
  });

  it('orders a package at its price in place of its tests already added, and never offers its tests again', async () => {
    const api = fakeApi({ ...newVisitReplies(), [CREATE]: problem(400, 'ORDERS_VISIT_INVALID') });
    const { user } = renderApp(NEW_VISIT);

    const finder = await screen.findByRole('searchbox', { name: 'Find a test, panel or package' });
    await user.type(finder, 'CBC{Enter}');
    await user.type(finder, 'health');
    expect(screen.getByRole('button', { name: 'Add HC' })).toHaveTextContent('CBC, ABO');
    await user.click(screen.getByRole('button', { name: 'Add HC' }));
    const tests = within(screen.getByRole('region', { name: 'Tests' }));
    expect(tests.queryByRole('button', { name: 'Remove CBC' })).not.toBeInTheDocument();
    expect(tests.getByRole('row', { name: /HC Fixture health check Package CBC, ABO ₹500/ })).toBeInTheDocument();
    expect(await tests.findAllByText('₹500')).toHaveLength(2);
    await user.type(finder, 'ABO');
    expect(screen.getByText('No priced test, panel or package matches.')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Make visit' }));

    expect(api.sentTo('GET /api/v1/pricing/quote').at(-1)?.query.getAll('packageId')).toEqual([
      hcPackageRate.packageId,
    ]);
    expect(api.sentTo(CREATE)[0]?.body).toMatchObject({ testIds: [], packageIds: [hcPackageRate.packageId] });
  });

  it('takes a package that shares a test with an earlier one, and says the test is done once [REQ-PRIC-006]', async () => {
    const tsh = { testId: '6c7d8e9f-0a1b-4c2d-8e3f-4a5b6c7d8e9f', code: 'TSH', name: 'Fixture TSH' };
    const thyroid = {
      ...hcPackageRate,
      packageId: '7d8e9f0a-1b2c-4d3e-9f4a-5b6c7d8e9f0a',
      code: 'THY',
      name: 'Fixture thyroid check',
      tests: [tsh, { testId: cbcRate.testId, code: 'CBC', name: 'Complete blood count' }],
    };
    const api = fakeApi({
      ...newVisitReplies(),
      [`GET ${RATES_PATH}`]: json({ items: [pricedAbo, cbcRate], packages: [hcPackageRate, thyroid] }),
      [CREATE]: problem(400, 'ORDERS_VISIT_INVALID'),
    });
    const { user } = renderApp(NEW_VISIT);

    const finder = await screen.findByRole('searchbox', { name: 'Find a test, panel or package' });
    await user.type(finder, 'health{Enter}');
    await user.type(finder, 'thyroid{Enter}');
    expect(screen.getByText(/^CBC is in an earlier package too: done once/)).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Make visit' }));

    expect(api.sentTo(CREATE)[0]?.body).toMatchObject({ packageIds: [hcPackageRate.packageId, thyroid.packageId] });
  });

  it('says how the patient prepares for the tests chosen, and that they have a visit today [REQ-ORDR-025]', async () => {
    const today = { ...cbcVisit, createdAt: new Date().toISOString() };
    fakeApi({
      ...newVisitReplies(),
      ...patientRecord(patient, undefined, undefined, [today]),
      [`GET ${RATES_PATH}`]: json({
        items: [{ ...cbcRate, timing: { moment: 'fasting' }, preparation: 'No food for 10 hours; water is fine' }],
        packages: [],
      }),
    });
    const { user } = renderApp(NEW_VISIT);

    const warning = (await screen.findByText(/^This patient already has a visit today/)).closest('[role=status]');
    expect(warning).toHaveTextContent('MAIN-261214-0001 CBC');
    expect(screen.queryByText('Tell the patient before the sample is taken:')).not.toBeInTheDocument();
    await user.type(screen.getByRole('searchbox', { name: 'Find a test, panel or package' }), 'cbc{Enter}');

    expect(screen.getByText('Tell the patient before the sample is taken:').parentElement).toHaveTextContent(
      'Complete blood count: Fasting. No food for 10 hours; water is fine',
    );
  });

  it("corrects a chosen doctor's details without leaving the visit [REQ-IDEN-018]", async () => {
    const path = `PUT ${PRACTITIONERS_PATH}/${fixtureDoctor.id}`;
    const api = fakeApi({
      ...newVisitReplies(),
      [`GET ${PRACTITIONERS_PATH}`]: json({ items: [fixtureDoctor] }),
      [path]: json({ ...fixtureDoctor, fullName: 'Anita Fixturemehta' }),
    });
    const { user } = renderApp(NEW_VISIT);

    await user.type(await screen.findByRole('searchbox', { name: 'Referring doctor' }), 'anil');
    await user.click(await screen.findByRole('button', { name: /^Choose/ }));
    await user.click(screen.getByRole('button', { name: 'Correct details' }));
    const correcting = within(screen.getByRole('group', { name: "Correct the doctor's details" }));
    const name = correcting.getByRole('textbox', { name: 'Name' });
    expect(name).toHaveValue(fixtureDoctor.fullName);
    await user.clear(name);
    await user.type(name, 'Anita Fixturemehta');
    await user.click(correcting.getByRole('button', { name: 'Save details' }));

    expect(await screen.findByText(/^Dr Anita Fixturemehta/)).toBeInTheDocument();
    expect(api.sentTo(path)[0]?.body).toMatchObject({
      fullName: 'Anita Fixturemehta',
      registrationNumber: fixtureDoctor.registrationNumber,
    });
    expect(screen.queryByRole('group', { name: "Correct the doctor's details" })).not.toBeInTheDocument();
  });

  it('adds a panel as its tests, each at its own price, and leaves out those already chosen [REQ-ORDR-020]', async () => {
    const api = fakeApi({
      ...newVisitReplies(),
      [`GET ${ORDERABLE_PANELS_PATH}`]: json({ items: [bloodPanel] }),
      [CREATE]: json(cbcVisit, 201),
    });
    const { user } = renderApp(NEW_VISIT);

    const finder = await screen.findByRole('searchbox', { name: 'Find a test, panel or package' });
    await user.type(finder, 'CBC{Enter}');
    await user.type(finder, 'blood panel');
    expect(screen.getByRole('button', { name: 'Add BLD' })).toHaveTextContent('Fixture blood panel Panel CBC, ABO');
    await user.click(screen.getByRole('button', { name: 'Add BLD' }));

    const tests = within(screen.getByRole('region', { name: 'Tests' }));
    expect(tests.getByRole('row', { name: /CBC Complete blood count ₹450/ })).toBeInTheDocument();
    expect(tests.getByRole('row', { name: /ABO Blood group ₹150.50/ })).toBeInTheDocument();
    await user.type(finder, 'blood panel');
    expect(screen.queryByRole('button', { name: 'Add BLD' })).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Make visit' }));

    expect(api.sentTo(CREATE)[0]?.body).toMatchObject({ testIds: [cbcRate.testId, aboRate.testId] });
  });

  it("doesn't ask a man whether he is pregnant, and shows why a visit can't be made", async () => {
    fakeApi({
      ...newVisitReplies(),
      ...patientRecord({ ...patient, sex: 'male' }),
      [CREATE]: problem(422, 'ORDERS_SITE_CLOSED'),
    });
    const { user } = renderApp(NEW_VISIT);

    await user.type(await screen.findByRole('searchbox', { name: 'Find a test, panel or package' }), 'CBC{Enter}');
    expect(screen.queryByRole('radiogroup', { name: 'Pregnant?' })).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Make visit' }));

    expect(await screen.findByText('The site is closed. Choose another site for the visit.')).toBeInTheDocument();
  });
});

describe('making a visit on a rate card', () => {
  beforeEach(() => {
    localStorage.clear();
  });

  it("prices the tests on the card chosen, offers only what it prices, and asks for the card's reference", async () => {
    const api = fakeApi({ ...cardReplies(), [CREATE]: problem(400, 'ORDERS_VISIT_INVALID') });
    const { user } = renderApp(NEW_VISIT);

    const card = await screen.findByLabelText('Rate card');
    expect(card).toHaveValue('');
    await user.selectOptions(card, 'Fixture Scheme');
    const finder = await screen.findByRole('searchbox', { name: 'Find a test, panel or package' });
    await user.type(finder, 'ABO');
    expect(screen.getByText('No priced test, panel or package matches.')).toBeInTheDocument();
    await user.clear(finder);
    await user.type(finder, 'CBC{Enter}');
    const tests = within(screen.getByRole('region', { name: 'Tests' }));
    expect(tests.getByRole('row', { name: /CBC Complete blood count ₹300/ })).toBeInTheDocument();
    expect(await tests.findAllByText('₹300')).toHaveLength(2);
    expect(api.sentTo('GET /api/v1/pricing/quote').at(-1)?.query.get('rateCardId')).toBe(schemeCard.id);

    await user.click(screen.getByRole('button', { name: 'Make visit' }));
    expect(screen.getByText('Enter the Scheme card number.')).toBeInTheDocument();
    await user.type(screen.getByLabelText(/^Scheme card number/), '<12>');
    await user.click(screen.getByRole('button', { name: 'Make visit' }));
    expect(screen.getByText(/Enter the Scheme card number as up to 40 letters/)).toBeInTheDocument();
    expect(api.sentTo(CREATE)).toEqual([]);

    await user.clear(screen.getByLabelText(/^Scheme card number/));
    await user.type(screen.getByLabelText(/^Scheme card number/), ' SC/2027/0042 ');
    await user.click(screen.getByRole('button', { name: 'Make visit' }));
    expect(await screen.findByRole('alert')).toBeInTheDocument();
    expect(api.sentTo(CREATE)[0]?.body).toMatchObject({
      testIds: [cbcRate.testId],
      rateCardId: schemeCard.id,
      rateCardReference: 'SC/2027/0042',
    });
  });

  it("marks a test at its walk-in price on a card that charges it, and asks for no reference the card doesn't", async () => {
    const api = fakeApi(cardReplies());
    const { user } = renderApp(NEW_VISIT);

    await user.selectOptions(await screen.findByLabelText('Rate card'), 'Fixture Company');
    await user.type(await screen.findByRole('searchbox', { name: 'Find a test, panel or package' }), 'ABO{Enter}');
    const tests = within(screen.getByRole('region', { name: 'Tests' }));
    expect(tests.getByRole('row', { name: /ABO Blood group ₹150.50 Walk-in rate/ })).toBeInTheDocument();
    expect(screen.queryByLabelText(/card number/)).not.toBeInTheDocument();
    expect(api.unexpected).toEqual([]);
  });
});

describe('a visit', () => {
  it('shows who the patient was at the visit, where, and each test at its price', async () => {
    const api = fakeApi({
      ...signedIn(deskSession),
      [`GET ${VISITS_PATH}/${cbcVisit.id}`]: json(cbcVisit),
      [`GET ${BILLS_PATH}`]: json({ items: [] }),
      [`GET ${DISCOUNTS_PATH}`]: json({ items: [] }),
      [`GET ${SPECIMENS_PATH}`]: json({ items: [] }),
    });

    renderApp(`/visits/${cbcVisit.id}`);

    expect(await screen.findByRole('heading', { name: 'Visit MAIN-261214-0001' })).toHaveFocus();
    expect(screen.getByRole('link', { name: patient.fullName })).toHaveAttribute('href', `/patients/${patient.id}`);
    expect(screen.getByText('Female, 36 years')).toBeInTheDocument();
    // The slip names the site too, on paper only.
    expect(screen.getAllByText('Demo Diagnostics, Main Road')).toHaveLength(2);
    expect(screen.getByText('Routine')).toBeInTheDocument();
    expect(screen.getByText('14-12-2026 10:00 AM by Desk Tester')).toBeInTheDocument();
    expect(screen.getByRole('row', { name: 'CBC Complete blood count Ordered ₹450' })).toBeInTheDocument();
    expect(screen.getByRole('row', { name: 'Total ₹450' })).toBeInTheDocument();
    expect(screen.queryByText('Pregnant')).not.toBeInTheDocument();
    expect(screen.getByText('Walk-in rates')).toBeInTheDocument();
    expect(screen.queryByText('Referred by')).not.toBeInTheDocument();
    expect(await screen.findByRole('button', { name: 'Make bill' })).toBeInTheDocument();
    expect(api.sentTo(`GET ${BILLS_PATH}`)[0]?.query.get('visitId')).toBe(cbcVisit.id);
  });
});

describe('the age at a visit', () => {
  it.each([
    ['1990-02-04', '2026-12-14', { years: 36, months: 10, days: 10 }],
    ['2026-11-30', '2026-12-14', { years: 0, months: 0, days: 14 }],
    ['2000-01-31', '2000-03-01', { years: 0, months: 1, days: 1 }],
    ['2024-02-29', '2025-02-28', { years: 0, months: 11, days: 30 }],
  ])('from %s to %s', (born, on, age) => {
    expect(ageOn(born, on)).toEqual(age);
  });
});

describe('a visit on a rate card', () => {
  it("prints the patient's slip with how to prepare for each test [REQ-ORDR-025]", async () => {
    const print = vi.spyOn(window, 'print').mockImplementation(() => undefined);
    const prepared = cbcVisit.items.map((item) => ({
      ...item,
      preparation: 'No food for 10 hours',
      timing: { moment: 'fasting' as const },
    }));
    fakeApi({
      ...signedIn(deskSession),
      [`GET ${VISITS_PATH}/${cbcVisit.id}`]: json({ ...cbcVisit, items: prepared }),
      [`GET ${BILLS_PATH}`]: json({ items: [] }),
      [`GET ${DISCOUNTS_PATH}`]: json({ items: [] }),
      [`GET ${SPECIMENS_PATH}`]: json({ items: [] }),
    });
    const { user } = renderApp(`/visits/${cbcVisit.id}`);

    await user.click(await screen.findByRole('button', { name: "Print the patient's slip" }));

    expect(print).toHaveBeenCalledOnce();
    // On the page and on the slip.
    expect(screen.getAllByText('Fasting. No food for 10 hours')).toHaveLength(2);
    print.mockRestore();
  });

  it('shows the card it was priced on, and the reference the desk noted', async () => {
    fakeApi({
      ...signedIn(deskSession),
      [`GET ${VISITS_PATH}/${cbcVisit.id}`]: json({
        ...cbcVisit,
        rateCard: {
          id: schemeCard.id,
          kind: 'scheme',
          name: 'Fixture Scheme',
          referenceLabel: 'Scheme card number',
          reference: 'SC/2027/0042',
        },
      }),
      [`GET ${BILLS_PATH}`]: json({ items: [] }),
      [`GET ${DISCOUNTS_PATH}`]: json({ items: [] }),
      [`GET ${SPECIMENS_PATH}`]: json({ items: [] }),
    });

    renderApp(`/visits/${cbcVisit.id}`);

    expect(await screen.findByText('Fixture Scheme (Scheme)')).toBeInTheDocument();
    expect(screen.getByText('Scheme card number')).toBeInTheDocument();
    expect(screen.getByText('SC/2027/0042')).toBeInTheDocument();
  });
});

describe('a visit with a package', () => {
  it('shows the package at its price with its tests beneath, and the tests on their own first', async () => {
    fakeApi({
      ...signedIn(deskSession),
      [`GET ${VISITS_PATH}/${hcVisit.id}`]: json(hcVisit),
      [`GET ${BILLS_PATH}`]: json({ items: [] }),
      [`GET ${DISCOUNTS_PATH}`]: json({ items: [] }),
      [`GET ${SPECIMENS_PATH}`]: json({ items: [] }),
    });

    renderApp(`/visits/${hcVisit.id}`);

    const rows = await screen.findAllByRole('row');
    const names = rows.map((row) => row.textContent);
    expect(names.findIndex((name) => name.startsWith('TSH'))).toBeLessThan(
      names.findIndex((name) => name.startsWith('HC')),
    );
    expect(screen.getByRole('row', { name: /HC Fixture health check Package ₹500/ })).toBeInTheDocument();
    expect(screen.getByRole('row', { name: /CBC Complete blood count Ordered In package/ })).toBeInTheDocument();
    expect(screen.getByRole('row', { name: /Total ₹800/ })).toBeInTheDocument();
  });
});

describe('a visit with a panel', () => {
  it('says which of its tests are reported together, and under what name [REQ-ORDR-020]', async () => {
    fakeApi({
      ...signedIn(deskSession),
      [`GET ${VISITS_PATH}/${hcVisit.id}`]: json({
        ...hcVisit,
        items: hcVisit.items.map((item) => (item.testCode === 'TSH' ? item : { ...item, panelLine: 1 })),
        panels: [{ line: 1, panelId: bloodPanel.panelId, code: 'BLD', name: bloodPanel.name }],
      }),
      [`GET ${SPECIMENS_PATH}`]: json({ items: [] }),
      [`GET ${BILLS_PATH}`]: json({ items: [] }),
      [`GET ${DISCOUNTS_PATH}`]: json({ items: [] }),
      [`GET ${prescriptionsPath(hcVisit.id)}`]: json({ items: [], maxFiles: 5 }),
    });

    renderApp(`/visits/${hcVisit.id}`);

    expect(await screen.findByText(/^Fixture blood panel: CBC, ABO/)).toBeInTheDocument();
  });
});

describe('a referred visit', () => {
  it('names the doctor who referred the patient', async () => {
    fakeApi({
      ...signedIn(deskSession),
      [`GET ${VISITS_PATH}/${cbcVisit.id}`]: json({
        ...cbcVisit,
        referringDoctor: {
          practitionerId: fixtureDoctor.id,
          fullName: fixtureDoctor.fullName,
          qualification: 'MBBS, MD',
        },
      }),
      [`GET ${BILLS_PATH}`]: json({ items: [] }),
      [`GET ${DISCOUNTS_PATH}`]: json({ items: [] }),
      [`GET ${SPECIMENS_PATH}`]: json({ items: [] }),
    });
    renderApp(`/visits/${cbcVisit.id}`);

    expect(await screen.findByText('Referred by')).toBeInTheDocument();
    expect(screen.getByText('Dr Anil Fixturemehta, MBBS, MD')).toBeInTheDocument();
  });

  it('lets the desk correct the referring doctor with a reason, and lists each correction [REQ-ORDR-011]', async () => {
    const desk = { ...deskSession, permissions: [...deskSession.permissions, 'orders.visit.correct'] };
    const named = { practitionerId: fixtureDoctor.id, fullName: fixtureDoctor.fullName, qualification: 'MBBS, MD' };
    const other = { ...fixtureDoctor, id: 'a7b8c9d0-e1f2-4a3b-8c4d-5e6f7a8b9c05', fullName: 'Anil Fixturemenon' };
    const reason = 'The desk chose a doctor of the same name';
    const corrections = `${VISITS_PATH}/${cbcVisit.id}/referrer-corrections`;
    const api = fakeApi({
      ...signedIn(desk),
      [`GET ${VISITS_PATH}/${cbcVisit.id}`]: json({ ...cbcVisit, referringDoctor: named }),
      [`GET ${PRACTITIONERS_PATH}`]: json({ items: [other] }),
      [`POST ${corrections}`]: json(
        {
          ...cbcVisit,
          referringDoctor: { practitionerId: other.id, fullName: other.fullName, qualification: 'MBBS, MD' },
          referrerCorrections: [
            {
              id: 'b8c9d0e1-f2a3-4b4c-9d5e-6f7a8b9c0d16',
              previous: named,
              corrected: { practitionerId: other.id, fullName: other.fullName, qualification: 'MBBS, MD' },
              reason,
              correctedAt: '2026-12-15T05:00:00Z',
              correctedBy: 'Desk Tester',
            },
          ],
        },
        201,
      ),
      [`GET ${BILLS_PATH}`]: json({ items: [] }),
      [`GET ${DISCOUNTS_PATH}`]: json({ items: [] }),
      [`GET ${SPECIMENS_PATH}`]: json({ items: [] }),
    });
    const { user } = renderApp(`/visits/${cbcVisit.id}`);

    await user.click(await screen.findByRole('button', { name: 'Correct the referring doctor' }));
    const form = screen.getByRole('form', { name: 'Correct the referring doctor' });
    await user.click(within(form).getByRole('button', { name: 'Save the correction' }));
    expect(await within(form).findByText('Enter why the referring doctor is corrected.')).toBeInTheDocument();
    expect(api.sentTo(`POST ${corrections}`)).toHaveLength(0);

    await user.type(within(form).getByRole('searchbox', { name: 'Referring doctor' }), 'anil');
    await user.click(await within(form).findByRole('button', { name: /^Choose ?Dr Anil Fixturemenon/ }));
    await user.type(within(form).getByRole('textbox', { name: /Why it is corrected/ }), reason);
    await user.click(within(form).getByRole('button', { name: 'Save the correction' }));

    expect(
      await screen.findByText('Corrected from Dr Anil Fixturemehta, MBBS, MD to Dr Anil Fixturemenon, MBBS, MD'),
    ).toBeInTheDocument();
    expect(screen.getByText(new RegExp(`^${reason} · .*, by Desk Tester$`))).toBeInTheDocument();
    const [sent] = api.sentTo(`POST ${corrections}`);
    expect(sent?.body).toEqual({ referringPractitionerId: other.id, reason });
    expect(sent?.headers.get('Idempotency-Key')).not.toBeNull();
  });

  it('corrects the rate card with a reason, and names a test the card has no price for [REQ-ORDR-026]', async () => {
    const desk = { ...deskSession, permissions: [...deskSession.permissions, 'orders.visit.correct'] };
    const corrections = `${VISITS_PATH}/${cbcVisit.id}/rate-card-corrections`;
    const reason = 'Company card shown late';
    const api = fakeApi({
      ...signedIn(desk),
      [`GET ${VISITS_PATH}/${cbcVisit.id}`]: json(cbcVisit),
      [`GET ${RATE_CARDS_PATH}`]: json({ items: [cardSummaryOf(companyCard), cardSummaryOf(schemeCard)] }),
      [`POST ${corrections}`]: [
        problem(400, 'ORDERS_RATE_CARD_CORRECTION_INVALID', [{ field: 'tests[1]', code: 'NotPriced' }]),
        json(
          {
            ...cbcVisit,
            totalPaise: 35000,
            rateCardCorrections: [
              {
                id: 'b8c9d0e1-f2a3-4b4c-9d5e-6f7a8b9c0d17',
                previousTotalPaise: 45000,
                card: companyCard.name,
                totalPaise: 35000,
                reason,
                correctedAt: '2026-12-15T05:00:00Z',
                correctedBy: 'Desk Tester',
              },
            ],
          },
          201,
        ),
      ],
      [`GET ${BILLS_PATH}`]: json({ items: [] }),
      [`GET ${DISCOUNTS_PATH}`]: json({ items: [] }),
      [`GET ${SPECIMENS_PATH}`]: json({ items: [] }),
    });
    const { user } = renderApp(`/visits/${cbcVisit.id}`);

    await user.click(await screen.findByRole('button', { name: 'Correct the rate card' }));
    const form = within(await screen.findByRole('form', { name: 'Correct the rate card' }));
    const card = await form.findByRole('combobox', { name: 'Rate card' });
    await user.selectOptions(card, schemeCard.name);
    await user.click(form.getByRole('button', { name: 'Save the correction' }));
    expect(form.getByText('Enter why the rate card is corrected.')).toBeInTheDocument();
    expect(api.sentTo(`POST ${corrections}`)).toHaveLength(0);

    await user.type(form.getByRole('textbox', { name: /^Scheme card number/ }), 'SC-1');
    await user.type(form.getByRole('textbox', { name: /Why it is corrected/ }), reason);
    await user.click(form.getByRole('button', { name: 'Save the correction' }));
    expect(await form.findByText(/These have no price on that card: Complete blood count/)).toBeInTheDocument();

    await user.selectOptions(card, companyCard.name);
    await user.click(form.getByRole('button', { name: 'Save the correction' }));
    expect(
      await screen.findByText('Corrected from Walk-in rates (₹450) to Fixture Company (₹350)'),
    ).toBeInTheDocument();
    expect(api.sentTo(`POST ${corrections}`)[1]?.body).toEqual({ rateCardId: companyCard.id, reason });
  });

  it('moves a visit made on the wrong patient to the right one, with a reason [REQ-ORDR-022]', async () => {
    const admin = { ...deskSession, permissions: [...deskSession.permissions, 'orders.visit.move'] };
    const right = { ...patient, id: 'e3f4a5b6-c7d8-4e9f-8a1b-2c3d4e5f6071', patientNumber: 'P00000077' };
    const reason = 'Registered on a patient of the same name';
    const moves = `${VISITS_PATH}/${cbcVisit.id}/patient-moves`;
    let visit: typeof cbcVisit = cbcVisit;
    const api = fakeApi({
      ...signedIn(admin),
      [`GET ${VISITS_PATH}/${cbcVisit.id}`]: () => json(visit),
      'POST /api/v1/identity/patient-searches': json({ items: [patient, right] }),
      [`POST ${moves}`]: () => {
        visit = {
          ...cbcVisit,
          patient: { ...cbcVisit.patient, id: right.id, number: right.patientNumber },
          patientMoves: [
            {
              fromPatientId: cbcVisit.patient.id,
              fromPatientNumber: cbcVisit.patient.number,
              reason,
              movedAt: '2026-12-15T05:00:00Z',
              movedBy: 'Admin Tester',
            },
          ],
        };
        return json(visit, 201);
      },
      [`GET ${BILLS_PATH}`]: json({ items: [] }),
      [`GET ${DISCOUNTS_PATH}`]: json({ items: [] }),
      [`GET ${SPECIMENS_PATH}`]: json({ items: [] }),
    });
    const { user } = renderApp(`/visits/${cbcVisit.id}`);

    await user.click(await screen.findByRole('button', { name: 'Move to another patient' }));
    await user.type(screen.getByRole('textbox', { name: /Find the right patient/ }), 'asha');
    await user.click(screen.getByRole('button', { name: 'Search' }));
    // The visit's own patient isn't offered.
    await user.click(await screen.findByRole('button', { name: /P00000077/ }));
    expect(screen.queryByRole('button', { name: new RegExp(patient.patientNumber) })).toBeNull();

    const form = screen.getByRole('form', { name: 'Move to another patient' });
    expect(within(form).getByText(/Print its tube labels again/)).toBeInTheDocument();
    await user.click(within(form).getByRole('button', { name: 'Move the visit' }));
    expect(await within(form).findByText('Enter why the visit moves.')).toBeInTheDocument();
    expect(api.sentTo(`POST ${moves}`)).toHaveLength(0);
    await user.type(within(form).getByRole('textbox', { name: /Why it moves/ }), reason);
    await user.click(within(form).getByRole('button', { name: 'Move the visit' }));

    expect(await screen.findByText(`Moved here from patient ${cbcVisit.patient.number}`)).toBeInTheDocument();
    expect(screen.getByText(new RegExp(`^${reason} · .*, by Admin Tester$`))).toBeInTheDocument();
    const [sent] = api.sentTo(`POST ${moves}`);
    expect(sent?.body).toEqual({ patientId: right.id, reason });
    expect(sent?.headers.get('Idempotency-Key')).toMatch(UUID);
  });

  it('lets the desk correct the weeks of a pregnancy with a reason, and lists each correction [REQ-ORDR-018]', async () => {
    const desk = { ...deskSession, permissions: [...deskSession.permissions, 'orders.visit.correct'] };
    const reason = 'The desk did not ask for the weeks';
    const corrections = `${VISITS_PATH}/${cbcVisit.id}/pregnancy-corrections`;
    const api = fakeApi({
      ...signedIn(desk),
      [`GET ${VISITS_PATH}/${cbcVisit.id}`]: json({ ...cbcVisit, patient: { ...cbcVisit.patient, pregnant: true } }),
      [`POST ${corrections}`]: json(
        {
          ...cbcVisit,
          patient: { ...cbcVisit.patient, pregnant: true, gestationWeeks: 20 },
          pregnancyCorrections: [
            {
              id: 'b8c9d0e1-f2a3-4b4c-9d5e-6f7a8b9c0d17',
              previous: { pregnant: true },
              corrected: { pregnant: true, gestationWeeks: 20 },
              reason,
              correctedAt: '2026-12-15T05:00:00Z',
              correctedBy: 'Desk Tester',
            },
          ],
        },
        201,
      ),
      [`GET ${BILLS_PATH}`]: json({ items: [] }),
      [`GET ${DISCOUNTS_PATH}`]: json({ items: [] }),
      [`GET ${SPECIMENS_PATH}`]: json({ items: [] }),
    });
    const { user } = renderApp(`/visits/${cbcVisit.id}`);

    expect(await screen.findByText('Yes, weeks not known')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Correct the pregnancy' }));
    const form = within(screen.getByRole('form', { name: 'Correct the pregnancy' }));
    await user.type(form.getByRole('textbox', { name: /Weeks of pregnancy/ }), '43');
    await user.click(form.getByRole('button', { name: 'Save the correction' }));
    expect(await form.findByText('Enter whole weeks from 1 to 42, or leave it blank.')).toBeInTheDocument();
    expect(form.getByText('Enter why it is corrected.')).toBeInTheDocument();
    expect(api.sentTo(`POST ${corrections}`)).toHaveLength(0);

    await user.clear(form.getByRole('textbox', { name: /Weeks of pregnancy/ }));
    await user.type(form.getByRole('textbox', { name: /Weeks of pregnancy/ }), '20');
    await user.type(form.getByRole('textbox', { name: /Why it is corrected/ }), reason);
    await user.click(form.getByRole('button', { name: 'Save the correction' }));

    expect(await screen.findByText(new RegExp(`^${reason} · .*, by Desk Tester$`))).toBeInTheDocument();
    expect(screen.getByText('Yes, 20 weeks')).toBeInTheDocument();
    expect(api.sentTo(`POST ${corrections}`)[0]?.body).toEqual({ pregnant: true, gestationWeeks: 20, reason });
  });

  it("doesn't offer correcting the referring doctor without the permission", async () => {
    fakeApi({
      ...signedIn(deskSession),
      [`GET ${VISITS_PATH}/${cbcVisit.id}`]: json(cbcVisit),
      [`GET ${BILLS_PATH}`]: json({ items: [] }),
      [`GET ${DISCOUNTS_PATH}`]: json({ items: [] }),
      [`GET ${SPECIMENS_PATH}`]: json({ items: [] }),
    });
    renderApp(`/visits/${cbcVisit.id}`);

    expect(await screen.findByRole('heading', { name: new RegExp(cbcVisit.number) })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Correct the referring doctor' })).toBeNull();
  });

  it('lets the desk cancel a test with a reason, and shows it cancelled [REQ-ORDR-015]', async () => {
    const desk = { ...deskSession, permissions: [...deskSession.permissions, 'orders.visit.cancel-tests'] };
    const cbc = { ...cbcVisit.items[0], cancellable: true };
    const resulted = {
      ...cbc,
      id: 'c9d0e1f2-a3b4-4c5d-8e6f-7a8b9c0d1e27',
      line: 2,
      testCode: 'ABO',
      status: 'resulted',
    };
    const reason = 'The patient left before the sample was taken';
    const cancellations = `${VISITS_PATH}/${cbcVisit.id}/test-cancellations`;
    const api = fakeApi({
      ...signedIn(desk),
      [`GET ${VISITS_PATH}/${cbcVisit.id}`]: json({ ...cbcVisit, items: [cbc, resulted] }),
      [`POST ${cancellations}`]: json(
        {
          ...cbcVisit,
          items: [{ ...cbc, status: 'cancelled', cancelReason: reason, cancellable: false }, resulted],
          totalPaise: 0,
        },
        201,
      ),
      [`GET ${BILLS_PATH}`]: json({ items: [] }),
      [`GET ${DISCOUNTS_PATH}`]: json({ items: [] }),
      [`GET ${SPECIMENS_PATH}`]: json({ items: [] }),
    });
    const { user } = renderApp(`/visits/${cbcVisit.id}`);

    await user.click(await screen.findByRole('button', { name: 'Cancel tests' }));
    const form = screen.getByRole('form', { name: 'Cancel tests' });
    // A test with all its values needs approval, which the desk doesn't hold.
    expect(within(form).getAllByRole('checkbox')).toHaveLength(1);
    await user.click(within(form).getByRole('button', { name: 'Cancel the tests chosen' }));
    expect(await within(form).findByText('Choose at least one test.')).toBeInTheDocument();
    expect(within(form).getByText('Enter why the tests are cancelled.')).toBeInTheDocument();
    expect(api.sentTo(`POST ${cancellations}`)).toHaveLength(0);

    await user.click(within(form).getByRole('checkbox', { name: /CBC/ }));
    await user.type(within(form).getByRole('textbox', { name: /Why they are cancelled/ }), reason);
    await user.click(within(form).getByRole('button', { name: 'Cancel the tests chosen' }));

    expect(await screen.findByText(`Cancelled: ${reason}`)).toBeInTheDocument();
    const [sent] = api.sentTo(`POST ${cancellations}`);
    expect(sent?.body).toEqual({ orderItemIds: [cbc.id], reason });
    expect(sent?.headers.get('Idempotency-Key')).not.toBeNull();
    // Nothing the desk may cancel is left.
    expect(screen.queryByRole('button', { name: 'Cancel tests' })).toBeNull();
  });

  it("doesn't offer cancelling tests without the permission", async () => {
    fakeApi({
      ...signedIn(deskSession),
      [`GET ${VISITS_PATH}/${cbcVisit.id}`]: json(cbcVisit),
      [`GET ${BILLS_PATH}`]: json({ items: [] }),
      [`GET ${DISCOUNTS_PATH}`]: json({ items: [] }),
      [`GET ${SPECIMENS_PATH}`]: json({ items: [] }),
    });
    renderApp(`/visits/${cbcVisit.id}`);

    expect(await screen.findByRole('heading', { name: new RegExp(cbcVisit.number) })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Cancel tests' })).toBeNull();
  });
});
