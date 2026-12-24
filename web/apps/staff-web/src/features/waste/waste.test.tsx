import { screen, within } from '@testing-library/react';
import type { WasteBag } from '@labos/api-client/statutory';
import { fakeApi, json, problem } from '../../test/fake-api';
import { deskSession, mainSite, signedIn, SITES_PATH } from '../../test/fixtures';
import { renderApp } from '../../test/render-app';
import { gramsOf, kilogramsOf } from './weight';

const BAGS = '/api/v1/statutory/waste-bags';
const HANDOVERS = '/api/v1/statutory/waste-handovers';
const REGISTER = '/api/v1/statutory/waste-register';
const SITES = { [`GET ${SITES_PATH}`]: json({ items: [mainSite] }) };
const recorder = { ...deskSession, permissions: ['statutory.waste.view', 'statutory.waste.record'] };
const keeper = { ...recorder, permissions: [...recorder.permissions, 'statutory.waste.correct'] };

const yellow: WasteBag = {
  id: '01890000-0000-7000-8000-000000000a01',
  siteId: mainSite.id,
  barcode: 'BMW-0001',
  category: 'yellow',
  weightGrams: 2350,
  pretreatment: 'autoclave',
  closedAt: '2026-12-14T06:00:00Z',
  closedByName: 'Tara Technologist',
  version: 1,
};
const red: WasteBag = { ...yellow, id: '01890000-0000-7000-8000-000000000a02', barcode: 'BMW-0002', category: 'red' };
const handover = {
  id: '01890000-0000-7000-8000-000000000b01',
  siteId: mainSite.id,
  facility: 'Fixture Treatment Facility',
  vehicleNumber: 'HR55AB1234',
  collectorName: 'Fixture Driver',
  receiptNumber: 'R-77',
  handedOverAt: '2026-12-14T09:00:00Z',
  handedOverByName: 'Tara Technologist',
};

describe('biomedical waste bags', () => {
  it('are recorded as they are closed, by weight in kilograms [REQ-STAT-001]', async () => {
    const api = fakeApi({
      ...signedIn(recorder),
      ...SITES,
      [`GET ${BAGS}`]: [json({ items: [] }), json({ items: [yellow] })],
      [`POST ${BAGS}`]: json(yellow, 201),
    });
    const { user } = renderApp('/waste');
    const form = within(await screen.findByRole('form', { name: 'Record a bag' }));

    await user.click(form.getByRole('button', { name: 'Record bag' }));
    expect(form.getByText('Enter a weight between 0.001 and 100 kg.')).toBeInTheDocument();
    expect(form.getByText('Choose the category.')).toBeInTheDocument();
    expect(api.sentTo(`POST ${BAGS}`)).toHaveLength(0);

    await user.type(form.getByRole('textbox', { name: /bar code/ }), 'BMW-0001');
    await user.selectOptions(form.getByRole('combobox', { name: /Category/ }), 'Yellow');
    await user.type(form.getByRole('textbox', { name: /Weight in kg/ }), '2.35');
    await user.selectOptions(form.getByRole('combobox', { name: /Treated here/ }), 'Autoclaved');
    await user.click(form.getByRole('button', { name: 'Record bag' }));

    expect(await screen.findByText('Bag BMW-0001 recorded.')).toBeInTheDocument();
    const [sent] = api.sentTo(`POST ${BAGS}`);
    expect(sent?.body).toEqual({
      siteId: mainSite.id,
      barcode: 'BMW-0001',
      category: 'yellow',
      weightGrams: 2350,
      pretreatment: 'autoclave',
    });
    expect(sent?.headers.get('Idempotency-Key')).toBeTruthy();
    const row = await screen.findByRole('row', { name: /BMW-0001/ });
    expect(row).toHaveTextContent('2.350 kg');
    expect(form.getByRole('textbox', { name: /bar code/ })).toHaveValue('');
    expect(screen.queryByRole('button', { name: /Strike out/ })).not.toBeInTheDocument();
  });

  it('are each on the register once', async () => {
    fakeApi({
      ...signedIn(recorder),
      ...SITES,
      [`GET ${BAGS}`]: json({ items: [] }),
      [`POST ${BAGS}`]: problem(409, 'STATUTORY_WASTE_BAG_EXISTS'),
    });
    const { user } = renderApp('/waste');
    const form = within(await screen.findByRole('form', { name: 'Record a bag' }));
    await user.type(form.getByRole('textbox', { name: /bar code/ }), 'BMW-0001');
    await user.selectOptions(form.getByRole('combobox', { name: /Category/ }), 'Red');
    await user.type(form.getByRole('textbox', { name: /Weight in kg/ }), '1');
    await user.selectOptions(form.getByRole('combobox', { name: /Treated here/ }), 'None');
    await user.click(form.getByRole('button', { name: 'Record bag' }));

    expect(await form.findByText('A bag with this bar code is already on the register.')).toBeInTheDocument();
  });

  it('chosen together are handed over to the facility [REQ-STAT-002]', async () => {
    const api = fakeApi({
      ...signedIn(recorder),
      ...SITES,
      [`GET ${BAGS}`]: [json({ items: [yellow, red] }), json({ items: [] })],
      [`POST ${HANDOVERS}`]: json(handover, 201),
    });
    const { user } = renderApp('/waste');
    const form = within(await screen.findByRole('form', { name: 'Hand over to the facility' }));
    await user.click(form.getByRole('button', { name: 'Record handover' }));
    expect(form.getAllByText('Fill this in.')).toHaveLength(3);

    await user.click(screen.getByRole('checkbox', { name: 'Choose every bag' }));
    expect(form.getByText('2 bags chosen, 4.700 kg')).toBeInTheDocument();
    await user.type(form.getByRole('textbox', { name: /Treatment facility/ }), handover.facility);
    await user.type(form.getByRole('textbox', { name: /Vehicle number/ }), handover.vehicleNumber);
    await user.type(form.getByRole('textbox', { name: /Collected by/ }), handover.collectorName);
    await user.click(form.getByRole('button', { name: 'Record handover' }));

    expect(await screen.findByText('2 bags handed over to Fixture Treatment Facility.')).toBeInTheDocument();
    expect(await screen.findByText('No bags are waiting.')).toBeInTheDocument();
    expect(api.sentTo(`POST ${HANDOVERS}`)[0]?.body).toEqual({
      siteId: mainSite.id,
      bagIds: [yellow.id, red.id],
      facility: handover.facility,
      vehicleNumber: handover.vehicleNumber,
      collectorName: handover.collectorName,
    });
  });

  it('recorded wrongly are struck out with a reason', async () => {
    const strikeOut = `POST ${BAGS}/${yellow.id}/strike-out`;
    const api = fakeApi({
      ...signedIn(keeper),
      ...SITES,
      [`GET ${BAGS}`]: [json({ items: [yellow] }), json({ items: [] })],
      [strikeOut]: json({ ...yellow, version: 2 }),
    });
    const { user } = renderApp('/waste');
    await user.click(await screen.findByRole('button', { name: 'Strike out bag BMW-0001' }));
    const form = within(screen.getByRole('form', { name: 'Strike out bag BMW-0001' }));
    await user.type(form.getByRole('textbox', { name: /What is wrong/ }), 'Weighed with its bin');
    await user.click(form.getByRole('button', { name: 'Strike out' }));

    expect(await screen.findByText('Bag BMW-0001 struck out.')).toBeInTheDocument();
    expect(api.sentTo(strikeOut)[0]?.body).toEqual({ reason: 'Weighed with its bin' });
    expect(api.sentTo(strikeOut)[0]?.headers.get('If-Match')).toBe('"1"');
  });
});

describe('the biomedical waste register', () => {
  it('shows each day by category, every bag and every handover [REQ-STAT-003]', async () => {
    fakeApi({
      ...signedIn(recorder),
      ...SITES,
      [`GET ${REGISTER}`]: json({
        totals: [{ day: '2026-12-14', category: 'yellow', bags: 1, weightGrams: 2350 }],
        bags: [
          { ...yellow, handoverId: handover.id },
          {
            ...red,
            struckOut: { reason: 'Weighed with its bin', at: '2026-12-14T07:00:00Z', byName: 'Qadir Quality' },
          },
        ],
        handovers: [handover],
      }),
    });
    renderApp('/waste-register');

    const totals = await screen.findByRole('region', { name: 'Totals by day' });
    expect(within(totals).getByRole('row', { name: '14-12-2026 Yellow 1 2.350 kg' })).toBeInTheDocument();
    const bags = screen.getByRole('region', { name: 'Bags' });
    expect(within(bags).getByRole('row', { name: /BMW-0001/ })).toHaveTextContent('Handed over 14-12-2026');
    expect(within(bags).getByRole('row', { name: /BMW-0002/ })).toHaveTextContent(
      'Struck out: Weighed with its bin (Qadir Quality',
    );
    const handovers = screen.getByRole('region', { name: 'Handovers' });
    expect(within(handovers).getByRole('row', { name: /HR55AB1234/ })).toHaveTextContent('R-77');
  });
});

describe('weights', () => {
  it.each([
    ['2.35', 2350],
    ['0.001', 1],
    ['100', 100_000],
    ['0', null],
    ['100.001', null],
    ['2,5', null],
    ['1.2345', null],
    ['', null],
  ])('reads %s kg to the gram', (typed, grams) => {
    expect(gramsOf(typed)).toBe(grams);
  });

  it('writes grams as kilograms', () => {
    expect(kilogramsOf(2350)).toBe('2.350');
  });
});
