import type { DowntimeBlock, DowntimeLabelPrint } from '@labos/api-client/specimen';
import { screen, within } from '@testing-library/react';
import { fakeApi, json, problem } from '../../test/fake-api';
import {
  adminSession,
  BILLS_PATH,
  cbcLabelPrint,
  cbcPrintJob,
  cbcSample,
  cbcVisit,
  deskPrinter,
  deskSession,
  mainSite,
  PRINT_JOBS_PATH,
  PRINTERS_PATH,
  sampleAt,
  signedIn,
  SITES_PATH,
  SPECIMENS_PATH,
  VISITS_PATH,
} from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const BLOCKS = '/api/v1/specimen/downtime-blocks';
const BACK_ENTRIES = '/api/v1/specimen/back-entries';
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;
const COLLECTOR = 'c5d6e7f8-a9b0-4c1d-8e2f-3a4b5c6d7e8f';
/** Long enough for the screen to ask again how a print job went. */
const POLLED = { timeout: 3_000 };

/** An invented downtime block of 200 sample IDs at the main site. */
const block: DowntimeBlock = {
  id: 'b1c2d3e4-f5a6-4b7c-8d9e-0f1a2b3c4d5e',
  siteId: mainSite.id,
  firstSampleId: '0000100018',
  lastSampleId: '0000102172',
  size: 200,
  used: 3,
  createdAt: '2026-12-14T04:00:00Z',
};
const printed: DowntimeLabelPrint = {
  printJobId: cbcLabelPrint.printJobId,
  printer: cbcLabelPrint.printer,
  firstSampleId: '0000100018',
  lastSampleId: '0000100034',
};
/** The CBC visit, done on paper at 9:00 AM IST and entered later (ADR-092). */
const backEnteredVisit = {
  ...cbcVisit,
  backEntry: {
    occurredAt: '2026-12-14T03:30:00Z',
    paperReference: 'DT-0042',
    recordedAt: '2026-12-14T09:00:00Z',
    recordedBy: 'Admin Tester',
    reviewed: false,
  },
};

describe('the downtime kit', () => {
  it('lists the blocks, and reserves a new one of 50 to 1,000 labels', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${SITES_PATH}`]: json({ items: [mainSite] }),
      [`GET ${BLOCKS}`]: [json({ items: [block] }), json({ items: [block, block] })],
      [`POST ${BLOCKS}`]: json(block, 201),
    });
    const { user } = renderApp('/downtime');

    expect(await screen.findByRole('row', { name: /0000100018 to 0000102172 3 of 200/ })).toBeInTheDocument();
    const size = screen.getByRole('textbox', { name: /Number of labels/ });
    await user.clear(size);
    await user.type(size, '10');
    await user.click(screen.getByRole('button', { name: 'Reserve' }));
    expect(await screen.findByText('Enter a number from 50 to 1000.')).toBeInTheDocument();
    expect(api.sentTo(`POST ${BLOCKS}`)).toHaveLength(0);

    await user.clear(size);
    await user.type(size, '200');
    await user.click(screen.getByRole('button', { name: 'Reserve' }));
    expect(await screen.findByText('Reserved sample IDs 0000100018 to 0000102172.')).toBeInTheDocument();
    const [sent] = api.sentTo(`POST ${BLOCKS}`);
    expect(sent?.body).toEqual({ siteId: mainSite.id, size: 200 });
    expect(sent?.headers.get('Idempotency-Key')).toMatch(UUID);
  });

  it("prints a run of a block's labels on its site's label printer", async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${SITES_PATH}`]: json({ items: [mainSite] }),
      [`GET ${BLOCKS}`]: json({ items: [block] }),
      [`GET ${PRINTERS_PATH}`]: json({ items: [deskPrinter] }),
      [`POST ${BLOCKS}/${block.id}/label-prints`]: json(printed, 201),
      [`GET ${PRINT_JOBS_PATH}/${printed.printJobId}`]: [json(cbcPrintJob('waiting')), json(cbcPrintJob('printed'))],
    });
    const { user } = renderApp('/downtime');

    await user.click(await screen.findByRole('button', { name: 'Print labels of the block from 0000100018' }));
    const run = within(await screen.findByRole('region', { name: /Print labels from 0000100018/ }));
    const to = await run.findByRole('textbox', { name: 'To label' });
    await user.clear(to);
    await user.type(to, '300');
    await user.click(run.getByRole('button', { name: 'Print' }));
    expect(await run.findByText('Choose labels within the block, at most 250 at a time.')).toBeInTheDocument();

    await user.clear(to);
    await user.type(to, '3');
    await user.click(run.getByRole('button', { name: 'Print' }));
    expect(
      await run.findByText('Desk label printer printed labels 0000100018 to 0000100034.', undefined, POLLED),
    ).toBeInTheDocument();
    expect(api.sentTo(`POST ${BLOCKS}/${block.id}/label-prints`)[0]?.body).toEqual({
      printerId: deskPrinter.id,
      from: 1,
      to: 3,
    });
    expect(api.sentTo(`GET ${PRINTERS_PATH}`)[0]?.query.get('siteId')).toBe(mainSite.id);
  });

  it("isn't offered to the desk", async () => {
    fakeApi(signedIn(deskSession));

    renderApp('/');

    expect(await screen.findByRole('link', { name: /Patients/ })).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Downtime kit' })).not.toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Back-entry review' })).not.toBeInTheDocument();
  });
});

describe('back-entering samples', () => {
  it("enters each tube's downtime label and real times, and shows what the server refuses", async () => {
    const entered = { ...sampleAt({ ...cbcSample, sampleId: '0000100018' }, 'received'), entryMode: 'back_entry' };
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${VISITS_PATH}/${cbcVisit.id}`]: json(backEnteredVisit),
      [`GET ${BILLS_PATH}`]: json({ items: [] }),
      [`GET ${SPECIMENS_PATH}`]: json({ items: [] }),
      [`GET ${PRINTERS_PATH}`]: json({ items: [deskPrinter] }),
      [`GET ${BACK_ENTRIES}/${cbcVisit.id}`]: json({
        occurredAt: '2026-12-14T03:30:00Z',
        items: [{ position: 1, tube: 'edta', testNames: ['Complete blood count'] }],
        collectors: [{ id: COLLECTOR, name: 'Phlebotomist Tester' }],
      }),
      [`POST ${BACK_ENTRIES}/${cbcVisit.id}`]: [
        problem(400, 'SPECIMEN_BACK_ENTRY_INVALID', [{ field: 'samples[0].sampleId', code: 'NotDowntime' }]),
        json({ items: [entered] }, 201),
      ],
    });
    const { user } = renderApp(`/visits/${cbcVisit.id}`);

    expect(await screen.findByText('Done on paper at 14-12-2026 09:00 AM')).toBeInTheDocument();
    const card = within(await screen.findByRole('region', { name: 'Samples' }));
    expect(card.queryByRole('button', { name: 'Make labels' })).not.toBeInTheDocument();
    const label = await card.findByRole('textbox', { name: /Downtime label for the EDTA/ });
    const received = card.getByRole('textbox', { name: /When the EDTA .* tube was received/ });
    await user.click(card.getByRole('button', { name: 'Enter samples' }));
    expect(await card.findByText('Enter the 10 digits on the label.')).toBeInTheDocument();
    expect(card.getByText('Choose who collected it.')).toBeInTheDocument();

    await user.type(label, '0000000013');
    await user.selectOptions(card.getByRole('combobox', { name: /Who collected the EDTA/ }), 'Phlebotomist Tester');
    await user.clear(received);
    await user.type(received, '14-12-2026 09:40');
    await user.click(card.getByRole('button', { name: 'Enter samples' }));
    expect(await card.findByText("This isn't a downtime label of this visit's site.")).toBeInTheDocument();

    await user.clear(label);
    await user.type(label, '0000100018');
    await user.click(card.getByRole('button', { name: 'Enter samples' }));
    expect(await card.findByText('Entered 1 sample. The bench accepts it as usual.')).toBeInTheDocument();
    const sent = api.sentTo(`POST ${BACK_ENTRIES}/${cbcVisit.id}`);
    expect(sent[1]?.body).toEqual({
      samples: [
        {
          position: 1,
          sampleId: '0000100018',
          collectedAt: '2026-12-14T09:00:00+05:30',
          receivedAt: '2026-12-14T09:40:00+05:30',
          collectedBy: COLLECTOR,
        },
      ],
    });
    // One key for the form: the second try is the same entry, not another.
    expect(sent[1]?.headers.get('Idempotency-Key')).toBe(sent[0]?.headers.get('Idempotency-Key'));
  });
});
