import type { RackContents, Retention } from '@labos/api-client/specimen';
import { screen, within } from '@testing-library/react';
import { fakeApi, json, problem } from '../../test/fake-api';
import {
  adminSession,
  cbcSample,
  DISPOSALS_DUE_PATH,
  DISPOSALS_PATH,
  fridgeRack,
  mainSite,
  RACKS_PATH,
  rejectedSample,
  RETENTION_PATH,
  sampleAt,
  signedIn,
  SITES_PATH,
  SPECIMENS_PATH,
  storedSample,
  technologistSession,
} from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;
const RACK = `${RACKS_PATH}/${fridgeRack.id}`;
const stored = storedSample(cbcSample, 'A1');
const empty: RackContents = { rack: fridgeRack, placements: [] };
const holding: RackContents = {
  rack: { ...fridgeRack, occupied: 1 },
  placements: [
    {
      position: 'A1',
      specimenId: cbcSample.id,
      sampleId: cbcSample.sampleId,
      tube: 'edta',
      storedAt: '2026-12-14T04:50:00Z',
    },
  ],
};
/** A second invented sample, rejected, to dispose of with the stored one. */
const rejected = rejectedSample({ ...cbcSample, id: 'a6b7c8d9-e0f1-4a2b-8c3d-4e5f60718293', sampleId: '0000000039' });
const retention: Retention = {
  items: [
    { tube: 'citrate', days: 1 },
    { tube: 'serum', days: 7 },
    { tube: 'heparin' },
    { tube: 'edta', days: 3 },
    { tube: 'fluoride', days: 1 },
    { tube: 'urine' },
    { tube: 'stool' },
    { tube: 'other' },
  ],
};

describe('storing samples', () => {
  it("puts each scanned sample at the rack's next free position, and shows it in the rack", async () => {
    const api = fakeApi({
      ...signedIn(technologistSession),
      [`GET ${RACKS_PATH}`]: json({ items: [fridgeRack] }),
      [`GET ${RACK}`]: [json(empty), json(holding)],
      [`GET ${SPECIMENS_PATH}`]: json({ items: [sampleAt(cbcSample, 'accepted')] }),
      [`PUT ${SPECIMENS_PATH}/${cbcSample.id}/storage`]: json(stored),
    });
    const { user } = renderApp('/storage');

    expect(await screen.findByDisplayValue('Fridge 1, Demo Diagnostics, Main Road (0 of 6 used)')).toBeInTheDocument();
    expect(await screen.findByRole('cell', { name: 'A1: empty' })).toBeInTheDocument();
    await user.type(screen.getByRole('textbox', { name: /Sample ID/ }), '0000000013{Enter}');

    expect(await screen.findByText('Sample 0000000013 stored in Fridge 1 at A1.')).toBeInTheDocument();
    expect(await screen.findByRole('cell', { name: 'A1: sample 0000000013' })).toBeInTheDocument();
    expect(screen.getByRole('textbox', { name: /Sample ID/ })).toHaveFocus();
    expect(api.sentTo(`PUT ${SPECIMENS_PATH}/${cbcSample.id}/storage`)[0]?.body).toEqual({ rackId: fridgeRack.id });
  });

  it('stores at the position typed, and says when another sample is there', async () => {
    const api = fakeApi({
      ...signedIn(technologistSession),
      [`GET ${RACKS_PATH}`]: json({ items: [fridgeRack] }),
      [`GET ${RACK}`]: json(empty),
      [`GET ${SPECIMENS_PATH}`]: json({ items: [sampleAt(cbcSample, 'accepted')] }),
      [`PUT ${SPECIMENS_PATH}/${cbcSample.id}/storage`]: problem(422, 'SPECIMEN_POSITION_TAKEN'),
    });
    const { user } = renderApp('/storage');

    await user.type(await screen.findByRole('textbox', { name: /Position/ }), 'b2');
    await user.type(screen.getByRole('textbox', { name: /Sample ID/ }), '0000000013{Enter}');

    expect(await screen.findByText(/Another sample is at that position/)).toBeInTheDocument();
    expect(api.sentTo(`PUT ${SPECIMENS_PATH}/${cbcSample.id}/storage`)[0]?.body).toEqual({
      rackId: fridgeRack.id,
      position: 'b2',
    });
  });
});

describe('racks', () => {
  it('are added by the lab admin, each name once at a site', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${RACKS_PATH}`]: [json({ items: [] }), json({ items: [fridgeRack] })],
      [`GET ${SITES_PATH}`]: json({ items: [mainSite] }),
      [`GET ${RETENTION_PATH}`]: json(retention),
      [`POST ${RACKS_PATH}`]: [
        problem(400, 'SPECIMEN_RACK_INVALID', [{ field: 'name', code: 'Taken' }]),
        json(fridgeRack, 201),
      ],
    });
    const { user } = renderApp('/racks');

    const form = within(await screen.findByRole('region', { name: 'Add a rack' }));
    await user.type(form.getByRole('textbox', { name: /Name/ }), 'Fridge 1');
    await user.clear(form.getByRole('textbox', { name: /Rows/ }));
    await user.type(form.getByRole('textbox', { name: /Rows/ }), '2');
    await user.clear(form.getByRole('textbox', { name: /Columns/ }));
    await user.type(form.getByRole('textbox', { name: /Columns/ }), '3');
    await user.click(form.getByRole('button', { name: 'Add rack' }));
    expect(await form.findByText('Another rack at this site has this name.')).toBeInTheDocument();
    await user.click(form.getByRole('button', { name: 'Add rack' }));

    expect(await form.findByText('Rack Fridge 1 added.')).toBeInTheDocument();
    expect(
      await screen.findByRole('row', { name: /Fridge 1 Demo Diagnostics, Main Road 2 × 3 Fridge \(2–8 °C\) 0 of 6/ }),
    ).toBeInTheDocument();
    const sent = api.sentTo(`POST ${RACKS_PATH}`);
    expect(sent[1]?.body).toEqual({
      siteId: mainSite.id,
      name: 'Fridge 1',
      rows: 2,
      columns: 3,
      temperature: 'fridge',
    });
    expect(sent[1]?.headers.get('Idempotency-Key')).toMatch(UUID);
    expect(sent[1]?.headers.get('Idempotency-Key')).toBe(sent[0]?.headers.get('Idempotency-Key'));
  });

  it('show their positions, and are retired once empty', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${RACKS_PATH}`]: [json({ items: [fridgeRack] }), json({ items: [] })],
      [`GET ${RACK}`]: json(holding),
      [`GET ${SITES_PATH}`]: json({ items: [mainSite] }),
      [`GET ${RETENTION_PATH}`]: json(retention),
      [`PUT ${RACK}/retirement`]: json({ ...fridgeRack, retiredAt: '2026-12-14T05:00:00Z' }),
    });
    const { user } = renderApp('/racks');

    await user.click(await screen.findByRole('button', { name: 'Open Fridge 1' }));
    expect(await screen.findByRole('cell', { name: 'A1: sample 0000000013' })).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Retire rack Fridge 1' }));

    expect(await screen.findByText('Rack Fridge 1 retired.')).toBeInTheDocument();
    expect(await screen.findByText('No racks yet.')).toBeInTheDocument();
    expect(api.sentTo(`PUT ${RACK}/retirement`)).toHaveLength(1);
  });

  it('keep each tube type for the days the lab admin sets, and only show them to the bench', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${RACKS_PATH}`]: json({ items: [fridgeRack] }),
      [`GET ${SITES_PATH}`]: json({ items: [mainSite] }),
      [`GET ${RETENTION_PATH}`]: json(retention),
      [`PUT ${RETENTION_PATH}`]: json({
        ...retention,
        items: retention.items.map((item) => (item.tube === 'urine' ? { tube: 'urine', days: 2 } : item)),
      }),
    });
    const { user } = renderApp('/racks');

    const urine = await screen.findByRole('textbox', { name: 'Urine container: Days' });
    await user.type(urine, '0');
    await user.click(screen.getByRole('button', { name: 'Save' }));
    expect(await screen.findByText('From 1 to 3650, or blank.')).toBeInTheDocument();
    await user.clear(urine);
    await user.type(urine, '2');
    await user.click(screen.getByRole('button', { name: 'Save' }));

    expect(await screen.findByText('Saved.')).toBeInTheDocument();
    const body = api.sentTo(`PUT ${RETENTION_PATH}`)[0]?.body as Retention;
    expect(body.items).toContainEqual({ tube: 'urine', days: 2 });
    expect(body.items).toContainEqual({ tube: 'heparin' });
    expect(body.items).toContainEqual({ tube: 'edta', days: 3 });
  });

  it('show the bench how long tubes are kept, without changing it or adding racks', async () => {
    fakeApi({
      ...signedIn(technologistSession),
      [`GET ${RACKS_PATH}`]: json({ items: [fridgeRack] }),
      [`GET ${RETENTION_PATH}`]: json(retention),
    });
    renderApp('/racks');

    expect(await screen.findByRole('row', { name: 'EDTA (lavender top) 3 days' })).toBeInTheDocument();
    expect(screen.getByRole('row', { name: 'Heparin (green top) Until disposed of' })).toBeInTheDocument();
    expect(screen.queryByRole('region', { name: 'Add a rack' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Retire rack Fridge 1' })).not.toBeInTheDocument();
  });
});

describe('disposal', () => {
  it('disposes of the samples due, and others added by their ID, into the waste category chosen', async () => {
    const api = fakeApi({
      ...signedIn(technologistSession),
      [`GET ${DISPOSALS_DUE_PATH}`]: [json({ items: [stored] }), json({ items: [] })],
      [`GET ${SPECIMENS_PATH}`]: json({ items: [rejected] }),
      [`POST ${DISPOSALS_PATH}`]: json(
        {
          items: [
            { ...rejected, status: 'disposed' },
            { ...stored, status: 'disposed' },
          ],
        },
        201,
      ),
    });
    const { user } = renderApp('/disposals');

    expect(await screen.findByRole('row', { name: /0000000013 .* Stored In Fridge 1 at A1/ })).toBeInTheDocument();
    await user.type(screen.getByRole('textbox', { name: 'Add a sample' }), '0000000039');
    await user.click(screen.getByRole('button', { name: 'Add' }));
    expect(await screen.findByRole('row', { name: /0000000039 .* Rejected Haemolysed/ })).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Dispose of 2 samples' }));
    expect(await screen.findByText('Choose the waste category.')).toBeInTheDocument();
    await user.click(screen.getByRole('radio', { name: 'Yellow' }));
    await user.click(screen.getByRole('button', { name: 'Dispose of 2 samples' }));

    expect(await screen.findByText('2 samples disposed of: Yellow.')).toBeInTheDocument();
    expect(await screen.findByText('No samples are due for disposal.')).toBeInTheDocument();
    const sent = api.sentTo(`POST ${DISPOSALS_PATH}`);
    expect(sent[0]?.body).toEqual({ specimenIds: [rejected.id, stored.id], category: 'yellow' });
    expect(sent[0]?.headers.get('Idempotency-Key')).toMatch(UUID);
  });

  it('keeps a sample still needed, saying why, and says when more are due than listed [REQ-SPEC-011]', async () => {
    const api = fakeApi({
      ...signedIn(technologistSession),
      [`GET ${DISPOSALS_DUE_PATH}`]: json({ items: [{ ...stored, keptFor: 'report-unsigned' }], more: true }),
    });
    const { user } = renderApp('/disposals');

    expect(await screen.findByText("Keep: its report isn't signed yet.")).toBeInTheDocument();
    expect(screen.getByText(/^There are more than are listed here\./)).toBeInTheDocument();
    expect(screen.getByRole('checkbox', { name: 'Dispose of sample 0000000013' })).toBeDisabled();
    await user.click(screen.getByRole('button', { name: 'Dispose of 0 samples' }));
    expect(await screen.findByText('Choose the samples to dispose of.')).toBeInTheDocument();
    expect(api.sentTo(`POST ${DISPOSALS_PATH}`)).toHaveLength(0);
  });

  it('names each sample a disposal was refused for, and why [REQ-SPEC-011]', async () => {
    fakeApi({
      ...signedIn(technologistSession),
      [`GET ${DISPOSALS_DUE_PATH}`]: json({ items: [stored] }),
      [`GET ${SPECIMENS_PATH}`]: json({ items: [rejected] }),
      [`POST ${DISPOSALS_PATH}`]: problem(422, 'SPECIMEN_TESTS_PENDING', [
        { field: 'specimenIds[1]', code: 'test-unfinished' },
      ]),
    });
    const { user } = renderApp('/disposals');

    await screen.findByRole('row', { name: /0000000013/ });
    await user.type(screen.getByRole('textbox', { name: 'Add a sample' }), '0000000039');
    await user.click(screen.getByRole('button', { name: 'Add' }));
    await screen.findByRole('row', { name: /0000000039/ });
    await user.click(screen.getByRole('radio', { name: 'Yellow' }));
    await user.click(screen.getByRole('button', { name: 'Dispose of 2 samples' }));

    const refused = within(await screen.findByRole('list', { name: "Samples that can't be disposed of" }));
    expect(refused.getAllByRole('listitem')).toHaveLength(1);
    // The second as sent, after the one added.
    expect(refused.getByRole('listitem')).toHaveTextContent(/^0000000013 Keep: /);
  });

  it('leaves out the samples unticked', async () => {
    const api = fakeApi({
      ...signedIn(technologistSession),
      [`GET ${DISPOSALS_DUE_PATH}`]: json({ items: [stored] }),
      [`POST ${DISPOSALS_PATH}`]: json({ items: [] }, 201),
    });
    const { user } = renderApp('/disposals');

    await user.click(await screen.findByRole('checkbox', { name: 'Dispose of sample 0000000013' }));
    await user.click(screen.getByRole('radio', { name: 'Red' }));
    await user.click(screen.getByRole('button', { name: 'Dispose of 0 samples' }));

    expect(await screen.findByText('Choose the samples to dispose of.')).toBeInTheDocument();
    expect(api.sentTo(`POST ${DISPOSALS_PATH}`)).toHaveLength(0);
  });
});
