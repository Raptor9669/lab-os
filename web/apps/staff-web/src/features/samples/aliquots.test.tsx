import type { PouredAliquot, Specimen } from '@labos/api-client/specimen';
import { screen } from '@testing-library/react';
import { fakeApi, json, problem } from '../../test/fake-api';
import {
  cbcSample,
  deskPrinter,
  PRINTERS_PATH,
  sampleAt,
  signedIn,
  SPECIMENS_PATH,
  technologistSession,
} from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;
const ABO = { orderItemId: 'b7c8d9e0-f1a2-4b3c-8d4e-5f6071829304', code: 'ABO', name: 'Blood group' };
/** The CBC visit's EDTA tube, accepted, carrying a blood group too. */
const sample: Specimen = { ...sampleAt(cbcSample, 'accepted'), tests: [...cbcSample.tests, ABO] };
const POUR = `${SPECIMENS_PATH}/${sample.id}/aliquots`;
const aliquot: Specimen = {
  ...sample,
  id: 'c8d9e0f1-a2b3-4c4d-8e5f-60718293a4b5',
  sampleId: '0000000047',
  tests: [ABO],
  aliquotOf: { specimenId: sample.id, sampleId: sample.sampleId },
};
const given: Specimen = {
  ...sample,
  tests: cbcSample.tests,
  aliquots: [{ specimenId: aliquot.id, sampleId: aliquot.sampleId }],
};

describe('pouring an aliquot', () => {
  it('moves the tests chosen to an aliquot of their own, and prints its label at the sample’s site', async () => {
    const poured: PouredAliquot = {
      aliquot,
      labelPrint: {
        printJobId: 'd9e0f1a2-b3c4-4d5e-8f60-718293a4b5c6',
        printer: deskPrinter,
        sampleIds: [aliquot.sampleId],
      },
    };
    const api = fakeApi({
      ...signedIn(technologistSession),
      [`GET ${SPECIMENS_PATH}`]: json({ items: [sample] }),
      [`GET ${PRINTERS_PATH}`]: json({ items: [deskPrinter] }),
      [`POST ${POUR}`]: json(poured, 201),
      [`GET ${SPECIMENS_PATH}/${sample.id}`]: json(given),
    });
    const { user } = renderApp('/samples');

    await user.type(await screen.findByRole('textbox', { name: /Sample ID/ }), '0000000013{Enter}');
    await user.click(await screen.findByRole('button', { name: 'Pour aliquot from sample 0000000013' }));
    expect(await screen.findByRole('combobox', { name: 'Print its label on' })).toHaveDisplayValue(
      'Desk label printer',
    );
    await user.click(screen.getByRole('button', { name: 'Pour' }));
    expect(screen.getByText('Choose at least one test.')).toBeInTheDocument();
    await user.click(screen.getByRole('checkbox', { name: 'Blood group' }));
    await user.click(screen.getByRole('button', { name: 'Pour' }));

    expect(
      await screen.findByText('Aliquot 0000000047 poured for ABO. Its label is printing on Desk label printer.'),
    ).toBeInTheDocument();
    expect(screen.getByRole('row', { name: /^0000000047 .* ABO Accepted Aliquot of 0000000013/ })).toBeInTheDocument();
    expect(screen.getByRole('row', { name: /^0000000013 .* CBC Accepted Aliquots: 0000000047/ })).toBeInTheDocument();
    const sent = api.sentTo(`POST ${POUR}`);
    expect(sent[0]?.body).toEqual({ orderItemIds: [ABO.orderItemId], printerId: deskPrinter.id });
    expect(sent[0]?.headers.get('Idempotency-Key')).toMatch(UUID);
  });

  it('keeps its key when the pour is tried again', async () => {
    const api = fakeApi({
      ...signedIn(technologistSession),
      [`GET ${SPECIMENS_PATH}`]: json({ items: [sample] }),
      [`GET ${PRINTERS_PATH}`]: json({ items: [] }),
      [`POST ${POUR}`]: [problem(503, 'PLATFORM_UNAVAILABLE'), json({ aliquot }, 201)],
      [`GET ${SPECIMENS_PATH}/${sample.id}`]: json(given),
    });
    const { user } = renderApp('/samples');

    await user.type(await screen.findByRole('textbox', { name: /Sample ID/ }), '0000000013{Enter}');
    await user.click(await screen.findByRole('button', { name: 'Pour aliquot from sample 0000000013' }));
    expect(await screen.findByText(/^No label printer at this sample's site/)).toBeInTheDocument();
    await user.click(screen.getByRole('checkbox', { name: 'Blood group' }));
    await user.click(screen.getByRole('button', { name: 'Pour' }));
    await user.click(await screen.findByRole('button', { name: 'Pour' }));

    expect(await screen.findByText('Aliquot 0000000047 poured for ABO.')).toBeInTheDocument();
    const sent = api.sentTo(`POST ${POUR}`);
    expect(sent).toHaveLength(2);
    expect(sent[1]?.body).toEqual({ orderItemIds: [ABO.orderItemId] });
    expect(sent[1]?.headers.get('Idempotency-Key')).toBe(sent[0]?.headers.get('Idempotency-Key'));
  });
});
