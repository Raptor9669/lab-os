import { screen, within } from '@testing-library/react';
import { fakeApi, json, problem } from '../../test/fake-api';
import {
  ADVANCES_PATH,
  BILLS_PATH,
  cashAdvance,
  cbcBill,
  cbcDue,
  collectionCentre,
  deskSession,
  DUES_PATH,
  mainSite,
  patient,
  patientRecord,
  signedIn,
  SITES_PATH,
} from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const PATIENT = `/patients/${patient.id}`;
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;
const spent = { ...cashAdvance, spentPaise: 50000, leftPaise: 0, id: 'a0000000-0000-4000-8000-000000000002' };

describe("a patient's advances and dues", () => {
  it('show what is left of each advance, and the bills due', async () => {
    fakeApi({
      ...signedIn(deskSession),
      ...patientRecord(),
      [`GET ${ADVANCES_PATH}`]: json({ items: [cashAdvance], leftPaise: 30000 }),
      [`GET ${DUES_PATH}`]: json({ items: [cbcDue], count: 1, totalDuePaise: 40000 }),
    });
    renderApp(PATIENT);

    const card = within(await screen.findByRole('region', { name: 'Advances and dues' }));
    expect(await card.findByText('₹300 left in advances')).toBeInTheDocument();
    const advance = card.getByRole('row', { name: /MAIN\/2627\/A00001/ });
    expect(within(advance).getByRole('link', { name: 'MAIN/2627/A00001' })).toHaveAttribute(
      'href',
      `/advances/${cashAdvance.id}`,
    );
    expect(advance).toHaveTextContent('Cash');
    expect(advance).toHaveTextContent('₹500');
    expect(advance).toHaveTextContent('₹300');
    expect(await card.findByRole('heading', { name: '1 bill due, ₹400' })).toBeInTheDocument();
    expect(card.getByRole('link', { name: cbcBill.number })).toHaveAttribute('href', `/bills/${cbcBill.id}`);
  });

  it('take an advance at a site, and open its receipt', async () => {
    const api = fakeApi({
      ...signedIn(deskSession),
      ...patientRecord(),
      [`GET ${SITES_PATH}`]: json({ items: [mainSite, collectionCentre] }),
      [`POST ${ADVANCES_PATH}`]: json(cashAdvance, 201),
      [`GET ${ADVANCES_PATH}/${cashAdvance.id}`]: json(cashAdvance),
    });
    const { user } = renderApp(PATIENT);

    const card = within(await screen.findByRole('region', { name: 'Advances and dues' }));
    expect(await card.findByText('No advances.')).toBeInTheDocument();
    expect(card.getByRole('heading', { name: 'No bills due.' })).toBeInTheDocument();
    await user.click(card.getByRole('button', { name: 'Take an advance' }));
    const form = within(await card.findByRole('form', { name: 'Take an advance' }));
    await user.selectOptions(form.getByRole('combobox', { name: 'Site' }), collectionCentre.name);
    await user.click(form.getByRole('button', { name: 'Take advance' }));
    expect(form.getByRole('textbox', { name: 'Amount (₹)' })).toHaveAccessibleDescription('Enter the amount.');
    await user.type(form.getByRole('textbox', { name: 'Amount (₹)' }), '500');
    await user.click(form.getByRole('button', { name: 'Take advance' }));

    expect(await screen.findByRole('heading', { name: 'Advance receipt' })).toBeInTheDocument();
    expect(screen.getByText('Advance MAIN/2627/A00001 of ₹500 taken.')).toBeInTheDocument();
    const sent = api.sentTo(`POST ${ADVANCES_PATH}`);
    expect(sent[0]?.body).toEqual({
      patientId: patient.id,
      siteId: collectionCentre.id,
      method: 'cash',
      amountPaise: 50000,
    });
    expect(sent[0]?.headers.get('Idempotency-Key')).toMatch(UUID);
  });

  it('place a UPI reference already recorded at its field', async () => {
    fakeApi({
      ...signedIn(deskSession),
      ...patientRecord(),
      [`GET ${SITES_PATH}`]: json({ items: [mainSite] }),
      [`POST ${ADVANCES_PATH}`]: problem(400, 'BILLING_ADVANCE_INVALID', [{ field: 'reference', code: 'Used' }]),
    });
    const { user } = renderApp(PATIENT);

    const card = within(await screen.findByRole('region', { name: 'Advances and dues' }));
    await user.click(await card.findByRole('button', { name: 'Take an advance' }));
    const form = within(await card.findByRole('form', { name: 'Take an advance' }));
    expect(form.queryByRole('combobox', { name: 'Site' })).not.toBeInTheDocument();
    await user.click(form.getByRole('radio', { name: 'UPI' }));
    await user.type(form.getByRole('textbox', { name: 'Amount (₹)' }), '100');
    await user.type(form.getByRole('textbox', { name: 'UPI reference' }), 'upi123456');
    await user.click(form.getByRole('button', { name: 'Take advance' }));

    expect(await form.findByText('A payment with this reference is already recorded.')).toBeInTheDocument();
    expect(form.getByRole('textbox', { name: 'UPI reference' })).toHaveFocus();
    expect(form.queryByRole('alert')).not.toBeInTheDocument();
  });

  it("aren't shown to staff who can't see bills", async () => {
    fakeApi({ ...signedIn({ ...deskSession, permissions: ['identity.patient.view'] }), ...patientRecord() });
    renderApp(PATIENT);

    expect(await screen.findByRole('heading', { name: patient.fullName })).toBeInTheDocument();
    expect(screen.queryByRole('region', { name: 'Advances and dues' })).not.toBeInTheDocument();
  });
});

describe("an advance's receipt", () => {
  it('shows the amount, what is spent and what is left', async () => {
    fakeApi({ ...signedIn(deskSession), [`GET ${ADVANCES_PATH}/${cashAdvance.id}`]: json(cashAdvance) });
    renderApp(`/advances/${cashAdvance.id}`);

    expect(await screen.findByRole('heading', { name: 'Advance receipt' })).toHaveFocus();
    expect(screen.getByText('MAIN/2627/A00001')).toBeInTheDocument();
    expect(screen.getByText('₹500')).toBeInTheDocument();
    expect(screen.getByText('₹300')).toBeInTheDocument();
    expect(screen.getByText('(₹200 spent on bills)')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Print receipt' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Back to the patient' })).toHaveAttribute('href', PATIENT);
  });
});

describe('a bill paid from an advance', () => {
  it("offers the patient's advances with something left, and pays from one", async () => {
    const api = fakeApi({
      ...signedIn(deskSession),
      [`GET ${BILLS_PATH}/${cbcBill.id}`]: json(cbcBill),
      [`GET ${ADVANCES_PATH}`]: json({ items: [cashAdvance, spent], leftPaise: 30000 }),
      [`POST ${BILLS_PATH}/${cbcBill.id}/payments`]: json({
        ...cbcBill,
        paidPaise: 30000,
        duePaise: 15000,
        payments: [
          {
            id: 'c2d3e4f5-a6b7-4c8d-9e0f-1a2b3c4d5e6f',
            method: 'advance',
            amountPaise: 30000,
            advance: cashAdvance.number,
            receivedAt: '2026-12-14T04:40:00Z',
            receivedBy: 'Desk Tester',
          },
        ],
      }),
    });
    const { user } = renderApp(`/bills/${cbcBill.id}`);

    const form = within(await screen.findByRole('region', { name: 'Take payment' }));
    await user.click(await form.findByRole('radio', { name: 'Advance' }));
    const advances = within(form.getByRole('radiogroup', { name: 'Advance' }));
    expect(advances.getAllByRole('radio')).toHaveLength(1);
    // The patient's only advance with something left is chosen for them.
    expect(advances.getByRole('radio', { name: 'MAIN/2627/A00001: ₹300 left' })).toBeChecked();
    await user.type(form.getByRole('textbox', { name: 'Amount (₹)' }), '450');
    await user.click(form.getByRole('button', { name: 'Record payment' }));
    expect(form.getByRole('textbox', { name: 'Amount (₹)' })).toHaveAccessibleDescription(
      '₹450 is due. That is more than is left of the advance.',
    );

    await user.clear(form.getByRole('textbox', { name: 'Amount (₹)' }));
    await user.type(form.getByRole('textbox', { name: 'Amount (₹)' }), '300');
    await user.click(form.getByRole('button', { name: 'Record payment' }));

    expect(await screen.findByText('₹300 paid from an advance.')).toBeInTheDocument();
    expect(api.sentTo(`POST ${BILLS_PATH}/${cbcBill.id}/payments`)[0]?.body).toEqual({
      method: 'advance',
      amountPaise: 30000,
      advanceId: cashAdvance.id,
    });
    const payments = within(screen.getByRole('region', { name: 'Payments' }));
    expect(payments.getByRole('row', { name: /Advance/ })).toHaveTextContent('MAIN/2627/A00001');
  });

  it('is no choice when the patient has nothing left in advances', async () => {
    fakeApi({
      ...signedIn(deskSession),
      [`GET ${BILLS_PATH}/${cbcBill.id}`]: json(cbcBill),
      [`GET ${ADVANCES_PATH}`]: json({ items: [spent], leftPaise: 0 }),
    });
    renderApp(`/bills/${cbcBill.id}`);

    const form = within(await screen.findByRole('region', { name: 'Take payment' }));
    expect(await form.findByRole('radio', { name: 'Cash' })).toBeChecked();
    expect(form.queryByRole('radio', { name: 'Advance' })).not.toBeInTheDocument();
  });
});

describe('the dues', () => {
  it('list the bills due at my sites, for one site when chosen', async () => {
    const api = fakeApi({
      ...signedIn(deskSession),
      [`GET ${SITES_PATH}`]: json({ items: [mainSite, collectionCentre] }),
      [`GET ${DUES_PATH}`]: [
        json({ items: [cbcDue], count: 201, totalDuePaise: 9_000_000 }),
        json({ items: [], count: 0, totalDuePaise: 0 }),
      ],
    });
    const { user } = renderApp('/dues');

    expect(await screen.findByRole('heading', { name: 'Dues' })).toBeInTheDocument();
    expect(await screen.findByText('201 bills due, ₹90,000 in all.')).toBeInTheDocument();
    const row = screen.getByRole('row', { name: new RegExp(cbcBill.number) });
    expect(within(row).getByRole('link', { name: patient.fullName })).toHaveAttribute('href', PATIENT);
    expect(row).toHaveTextContent('₹400');
    expect(screen.getByText('The oldest 1 of 201 are shown.')).toBeInTheDocument();

    await user.selectOptions(screen.getByRole('combobox', { name: 'Site' }), collectionCentre.name);
    expect(await screen.findByText('No bills are due.')).toBeInTheDocument();
    expect(api.sentTo(`GET ${DUES_PATH}`).at(-1)?.query.get('siteId')).toBe(collectionCentre.id);
  });

  it('are in the menu for staff who see bills', async () => {
    fakeApi({ ...signedIn(deskSession), [`GET ${SITES_PATH}`]: json({ items: [mainSite] }) });
    renderApp('/');

    expect(await screen.findByRole('link', { name: 'Dues' })).toHaveAttribute('href', '/dues');
  });
});
