import type { Specimen } from '@labos/api-client/specimen';
import { screen, within } from '@testing-library/react';
import { fakeApi, json, problem } from '../../test/fake-api';
import {
  BILLS_PATH,
  cbcLabelPrint,
  cbcPrintJob,
  cbcSample,
  cbcVisit,
  deskPrinter,
  deskSession,
  LABEL_PRINTS_PATH,
  PRINT_JOBS_PATH,
  PRINTERS_PATH,
  sampleAt,
  signedIn,
  SPECIMENS_PATH,
  technologistSession,
  VISITS_PATH,
} from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const VISIT = `/visits/${cbcVisit.id}`;
const SAMPLE = `${SPECIMENS_PATH}/${cbcSample.id}`;
const JOB = `${PRINT_JOBS_PATH}/${cbcLabelPrint.printJobId}`;
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;
/** Long enough for the screen to ask again how a print job went. */
const POLLED = { timeout: 3_000 };

/** The visit screen's replies, with [samples] as the visit's samples and [printers] at its site. */
function visitReplies(samples: unknown[], printers: unknown[] = [deskPrinter]) {
  return {
    [`GET ${VISITS_PATH}/${cbcVisit.id}`]: json(cbcVisit),
    [`GET ${BILLS_PATH}`]: json({ items: [] }),
    [`GET ${SPECIMENS_PATH}`]: json({ items: samples }),
    [`GET ${PRINTERS_PATH}`]: json({ items: printers }),
  };
}

describe("a visit's samples", () => {
  it('are labelled once from the visit, a tube at a time', async () => {
    const api = fakeApi({
      ...signedIn(deskSession),
      ...visitReplies([]),
      [`POST ${SPECIMENS_PATH}`]: json({ items: [cbcSample] }, 201),
    });
    const { user } = renderApp(VISIT);

    const card = within(await screen.findByRole('region', { name: 'Samples' }));
    await user.click(await card.findByRole('button', { name: 'Make labels' }));

    expect(await card.findByText('Labels made: 1 tube.')).toBeInTheDocument();
    expect(card.getByRole('row', { name: /^EDTA \(lavender top\) 0000000013 CBC Labelled/ })).toBeInTheDocument();
    expect(card.queryByRole('button', { name: 'Make labels' })).not.toBeInTheDocument();
    const sent = api.sentTo(`POST ${SPECIMENS_PATH}`);
    expect(sent).toHaveLength(1);
    expect(sent[0]?.body).toEqual({ visitId: cbcVisit.id });
    expect(sent[0]?.headers.get('Idempotency-Key')).toMatch(UUID);
    expect(api.sentTo(`GET ${SPECIMENS_PATH}`)[0]?.query.get('visitId')).toBe(cbcVisit.id);
  });

  it('record their collection', async () => {
    const api = fakeApi({
      ...signedIn(deskSession),
      ...visitReplies([cbcSample]),
      [`PUT ${SAMPLE}/collection`]: json(sampleAt(cbcSample, 'collected')),
    });
    const { user } = renderApp(VISIT);

    await user.click(await screen.findByRole('button', { name: 'Record that sample 0000000013 is collected' }));

    expect(await screen.findByText('Sample 0000000013 collected.')).toBeInTheDocument();
    expect(screen.getByRole('row', { name: /0000000013 CBC Collected/ })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /is collected/ })).not.toBeInTheDocument();
    expect(api.sentTo(`PUT ${SAMPLE}/collection`)).toHaveLength(1);
  });

  it('says when each one is taken, where that matters [REQ-SPEC-020]', async () => {
    const glucose = (id: string, sampleId: string, timing: Specimen['timing']): Specimen => ({
      ...cbcSample,
      id,
      sampleId,
      tube: 'fluoride',
      ...(timing === undefined ? {} : { timing }),
    });
    fakeApi({
      ...signedIn(deskSession),
      ...visitReplies([
        glucose(cbcSample.id, '0000000013', { moment: 'fasting' }),
        glucose('8d1c2b3a-4e5f-4a6b-8c7d-0e9f8a7b6c5d', '0000000021', { moment: 'after-meal', minutesAfter: 90 }),
      ]),
    });
    renderApp(VISIT);

    expect(await screen.findByRole('row', { name: /^Fluoride \(grey top\), Fasting 0000000013/ })).toBeInTheDocument();
    expect(
      screen.getByRole('row', { name: /^Fluoride \(grey top\), 1 h 30 min after a meal 0000000021/ }),
    ).toBeInTheDocument();
  });

  it("says why labels can't be made", async () => {
    fakeApi({
      ...signedIn(deskSession),
      ...visitReplies([]),
      [`POST ${SPECIMENS_PATH}`]: problem(422, 'SPECIMEN_VISIT_LABELLED'),
    });
    const { user } = renderApp(VISIT);

    await user.click(await screen.findByRole('button', { name: 'Make labels' }));

    expect(await screen.findByText("This visit's labels are already made.")).toBeInTheDocument();
  });

  it('are only shown to the bench, which neither labels nor collects them', async () => {
    fakeApi({ ...signedIn(technologistSession), ...visitReplies([cbcSample]) });

    renderApp(VISIT);

    expect(await screen.findByRole('row', { name: /0000000013 CBC Labelled/ })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /is collected/ })).not.toBeInTheDocument();
  });
});

describe("a visit's labels", () => {
  it("print on a printer at the visit's site, and say when the printer has them", async () => {
    const api = fakeApi({
      ...signedIn(deskSession),
      ...visitReplies([cbcSample]),
      [`POST ${LABEL_PRINTS_PATH}`]: json(cbcLabelPrint, 201),
      [`GET ${JOB}`]: [json(cbcPrintJob('waiting')), json(cbcPrintJob('printed'))],
    });
    const { user } = renderApp(VISIT);

    const card = within(await screen.findByRole('region', { name: 'Samples' }));
    expect(await card.findByRole('combobox', { name: 'Label printer' })).toHaveValue(deskPrinter.id);
    await user.click(card.getByRole('button', { name: 'Print all labels' }));

    expect(await card.findByText('Sending 1 label to Desk label printer…')).toBeInTheDocument();
    expect(await card.findByText('1 label printed on Desk label printer.', {}, POLLED)).toBeInTheDocument();
    expect(api.sentTo(`GET ${PRINTERS_PATH}`)[0]?.query.get('siteId')).toBe(cbcVisit.site.id);
    const sent = api.sentTo(`POST ${LABEL_PRINTS_PATH}`);
    expect(sent).toHaveLength(1);
    expect(sent[0]?.body).toEqual({ visitId: cbcVisit.id, printerId: deskPrinter.id });
    expect(sent[0]?.headers.get('Idempotency-Key')).toMatch(UUID);
    expect(api.sentTo(`GET ${JOB}`)).toHaveLength(2);
  });

  it("reprint one sample's label, and say why the printer couldn't", async () => {
    const api = fakeApi({
      ...signedIn(deskSession),
      ...visitReplies([cbcSample]),
      [`POST ${LABEL_PRINTS_PATH}`]: json(cbcLabelPrint, 201),
      [`GET ${JOB}`]: json(cbcPrintJob('failed', 'Paper out')),
    });
    const { user } = renderApp(VISIT);

    await user.click(await screen.findByRole('button', { name: 'Reprint the label of sample 0000000013' }));

    expect(await screen.findByText("Desk label printer couldn't print: Paper out")).toBeInTheDocument();
    expect(api.sentTo(`POST ${LABEL_PRINTS_PATH}`)[0]?.body).toEqual({
      visitId: cbcVisit.id,
      printerId: deskPrinter.id,
      specimenIds: [cbcSample.id],
    });
  });

  it("say when the Lab Connect PC didn't take them in time", async () => {
    fakeApi({
      ...signedIn(deskSession),
      ...visitReplies([cbcSample], [{ ...deskPrinter, online: false }]),
      [`POST ${LABEL_PRINTS_PATH}`]: json(cbcLabelPrint, 201),
      [`GET ${JOB}`]: json(cbcPrintJob('expired')),
    });
    const { user } = renderApp(VISIT);

    const printer = await screen.findByRole('combobox', { name: 'Label printer' });
    expect(within(printer).getByRole('option', { name: 'Desk label printer (offline)' })).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Print all labels' }));

    expect(
      await screen.findByText(/^Nothing printed: the Lab Connect PC didn't take the job in time\./),
    ).toBeInTheDocument();
  });

  it('point to the lab admin when the site has no printer', async () => {
    fakeApi({ ...signedIn(deskSession), ...visitReplies([cbcSample], []) });

    renderApp(VISIT);

    expect(
      await screen.findByText('No label printer at this site yet. The lab admin adds one under Lab Connect.'),
    ).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Print all labels|Reprint/ })).not.toBeInTheDocument();
  });
});

describe('sending samples', () => {
  it('sends each collected sample as it is scanned, at the temperature chosen first [REQ-SPEC-017]', async () => {
    const api = fakeApi({
      ...signedIn(deskSession),
      [`GET ${SPECIMENS_PATH}`]: [
        json({ items: [sampleAt(cbcSample, 'collected')] }),
        json({ items: [cbcSample] }),
        json({ items: [] }),
      ],
      [`PUT ${SAMPLE}/sending`]: json({
        ...sampleAt(cbcSample, 'collected'),
        status: 'in-transit',
        sent: { temperature: 'fridge', at: '2026-12-14T04:40:00Z', by: 'Desk Tester' },
      }),
    });
    const { user } = renderApp('/');

    await user.click(await screen.findByRole('link', { name: 'Send samples' }));
    const field = await screen.findByRole('textbox', { name: 'Sample ID' });
    await user.type(field, '0000000013{Enter}');
    expect(await screen.findByText('Choose what the samples are kept at.')).toBeInTheDocument();
    expect(api.sentTo(`GET ${SPECIMENS_PATH}`)).toHaveLength(0);

    await user.selectOptions(screen.getByRole('combobox', { name: 'Kept at' }), 'Fridge (2–8 °C)');
    await user.clear(field);
    await user.type(field, '0000000013{Enter}');
    expect(await screen.findByText('Sample 0000000013 sent.')).toBeInTheDocument();
    expect(api.sentTo(`PUT ${SAMPLE}/sending`)[0]?.body).toEqual({ temperature: 'fridge' });
    const row = within(screen.getByRole('row', { name: /^0000000013 Asha Verma/ }));
    expect(row.getByText('In transit')).toBeInTheDocument();
    expect(row.getByText(/^Fridge \(2–8 °C\), sent /)).toBeInTheDocument();

    await user.type(field, '0000000013{Enter}');
    expect(await screen.findByText(/isn't recorded as collected yet/)).toBeInTheDocument();
    await user.type(field, '0000000021{Enter}');
    expect(await screen.findByText('No sample 0000000021 at your sites.')).toBeInTheDocument();
    expect(api.sentTo(`PUT ${SAMPLE}/sending`)).toHaveLength(1);
  });
});

describe('sample receipt', () => {
  it('accepts a poor sample with remarks, which it then shows [REQ-SPEC-022]', async () => {
    const accepted = { ...sampleAt(cbcSample, 'accepted'), remarks: ['haemolysed', 'low-volume'] };
    const api = fakeApi({
      ...signedIn(technologistSession),
      [`GET ${SPECIMENS_PATH}`]: json({ items: [sampleAt(cbcSample, 'received')] }),
      [`PUT ${SAMPLE}/acceptance`]: json(accepted),
    });
    const { user } = renderApp('/samples');

    await user.type(await screen.findByRole('textbox', { name: 'Sample ID' }), '0000000013{Enter}');
    await user.click(await screen.findByRole('button', { name: 'Accept with remarks: sample 0000000013' }));
    const form = within(screen.getByRole('form', { name: 'Accept sample 0000000013 with remarks' }));
    await user.click(form.getByRole('button', { name: 'Accept with remarks' }));
    expect(await form.findByRole('alert')).toHaveTextContent('Choose at least one remark');
    expect(api.sentTo(`PUT ${SAMPLE}/acceptance`)).toHaveLength(0);

    await user.click(form.getByRole('checkbox', { name: 'Haemolysed' }));
    await user.click(form.getByRole('checkbox', { name: 'Less sample than required' }));
    await user.click(form.getByRole('button', { name: 'Accept with remarks' }));

    expect(await screen.findByText('Sample 0000000013 accepted.')).toBeInTheDocument();
    expect(screen.getByText('Accepted with remarks: Haemolysed, Less sample than required')).toBeInTheDocument();
    expect(api.sentTo(`PUT ${SAMPLE}/acceptance`)[0]?.body).toEqual({ remarks: ['haemolysed', 'low-volume'] });
  });

  it('receives each collected sample as it is scanned, then accepts it', async () => {
    const received = sampleAt(cbcSample, 'received');
    const api = fakeApi({
      ...signedIn(technologistSession),
      [`GET ${SPECIMENS_PATH}`]: json({ items: [sampleAt(cbcSample, 'collected')] }),
      [`PUT ${SAMPLE}/receipt`]: json(received),
      [`PUT ${SAMPLE}/acceptance`]: json(sampleAt(cbcSample, 'accepted')),
    });
    const { user } = renderApp('/');

    await user.click(await screen.findByRole('link', { name: 'Sample receipt' }));
    const field = await screen.findByRole('textbox', { name: 'Sample ID' });
    expect(field).toHaveFocus();
    await user.type(field, ' 0000000013{Enter}');

    expect(await screen.findByText('Sample 0000000013 received.')).toBeInTheDocument();
    expect(field).toHaveValue('');
    expect(field).toHaveFocus();
    expect(api.sentTo(`GET ${SPECIMENS_PATH}`)[0]?.query.get('sampleId')).toBe('0000000013');
    const row = within(screen.getByRole('row', { name: /^0000000013 Asha Verma/ }));
    expect(row.getByText('P00000043')).toBeInTheDocument();
    expect(row.getByText('EDTA (lavender top)')).toBeInTheDocument();
    expect(row.getByText('Received')).toBeInTheDocument();
    await user.click(row.getByRole('button', { name: 'Accept sample 0000000013' }));

    expect(await screen.findByText('Sample 0000000013 accepted.')).toBeInTheDocument();
    expect(row.getByText('Accepted')).toBeInTheDocument();
    expect(row.queryByRole('button', { name: 'Accept sample 0000000013' })).not.toBeInTheDocument();
  });

  it('receives a sample sent from a collection centre, and warns of each test it is past the limits of [REQ-SPEC-018]', async () => {
    const sending = { temperature: 'room' as const, at: '2026-12-14T04:40:00Z', by: 'Desk Tester' };
    fakeApi({
      ...signedIn(technologistSession),
      [`GET ${SPECIMENS_PATH}`]: json({
        items: [{ ...sampleAt(cbcSample, 'collected'), status: 'in-transit', sent: sending }],
      }),
      [`PUT ${SAMPLE}/receipt`]: json({
        ...sampleAt(cbcSample, 'received'),
        sent: sending,
        stabilityWarnings: [
          { testCode: 'CBC', elapsedMinutes: 555, temperature: 'room', limitHours: 8 },
          { testCode: 'ABO', elapsedMinutes: 555, temperature: 'room' },
        ],
      }),
    });
    const { user } = renderApp('/samples');

    await user.type(await screen.findByRole('textbox', { name: 'Sample ID' }), '0000000013{Enter}');

    expect(
      await screen.findByText(/^Sample 0000000013 received, but it is outside its stability limits\./),
    ).toBeInTheDocument();
    const row = within(screen.getByRole('row', { name: /^0000000013 Asha Verma/ }));
    expect(
      row.getByText('CBC: received 9 h 15 min after collection; its limit at Room temperature is 8 hours.'),
    ).toBeInTheDocument();
    expect(row.getByText("ABO: sent at Room temperature, which its sample isn't kept at.")).toBeInTheDocument();
    expect(row.getByRole('button', { name: 'Accept sample 0000000013' })).toBeInTheDocument();
  });

  it('says when a sample is not collected yet, already received or unknown, without receiving it', async () => {
    const api = fakeApi({
      ...signedIn(technologistSession),
      [`GET ${SPECIMENS_PATH}`]: [
        json({ items: [cbcSample] }),
        json({ items: [sampleAt(cbcSample, 'received')] }),
        json({ items: [] }),
      ],
    });
    const { user } = renderApp('/samples');

    const field = await screen.findByRole('textbox', { name: 'Sample ID' });
    await user.type(field, '0000000013{Enter}');
    expect(
      await screen.findByText(
        "Sample 0000000013 isn't recorded as collected yet. Ask the collection room to record it.",
      ),
    ).toBeInTheDocument();
    expect(screen.getByRole('row', { name: /0000000013 Asha Verma/ })).toHaveTextContent('Labelled');
    await user.type(field, '0000000013{Enter}');
    expect(await screen.findByText('Sample 0000000013 was already received.')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Accept sample 0000000013' })).toBeInTheDocument();
    await user.type(field, '0000000021{Enter}');
    expect(await screen.findByText('No sample 0000000021 at your sites.')).toBeInTheDocument();
    expect(api.sentTo(`PUT ${SAMPLE}/receipt`)).toHaveLength(0);
  });

  it('refuses a sample ID that is not 10 digits, or whose last digit does not check', async () => {
    const api = fakeApi({
      ...signedIn(technologistSession),
      [`GET ${SPECIMENS_PATH}`]: problem(400, 'SPECIMEN_QUERY_INVALID', [{ field: 'sampleId', code: 'CheckDigit' }]),
    });
    const { user } = renderApp('/samples');

    const field = await screen.findByRole('textbox', { name: 'Sample ID' });
    await user.type(field, '12345{Enter}');
    expect(screen.getByText('Enter the 10 digits of the sample ID.')).toBeInTheDocument();
    expect(api.sentTo(`GET ${SPECIMENS_PATH}`)).toHaveLength(0);
    await user.clear(field);
    await user.type(field, '0000000014{Enter}');

    expect(await screen.findByText("This isn't a sample ID: a digit may be mistyped.")).toBeInTheDocument();
    expect(field).toHaveFocus();
    expect(screen.queryByText('Enter a sample ID: the 10 digits under its barcode.')).not.toBeInTheDocument();
    // The refused ID is selected, so the next scan replaces it.
    await user.keyboard('0000000013');
    expect(field).toHaveValue('0000000013');
  });

  it("isn't offered to the desk", async () => {
    fakeApi(signedIn(deskSession));

    renderApp('/');

    expect(await screen.findByRole('link', { name: /Patients/ })).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Sample receipt' })).not.toBeInTheDocument();
  });
});
