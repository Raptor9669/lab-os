import type { RejectionSummary } from '@labos/api-client/specimen';
import { screen, within } from '@testing-library/react';
import { fakeApi, json, problem } from '../../test/fake-api';
import {
  BILLS_PATH,
  cbcSample,
  cbcVisit,
  deskPrinter,
  deskSession,
  PRINTERS_PATH,
  RECOLLECTIONS_PATH,
  recollectedSample,
  REJECTION_SUMMARY_PATH,
  rejectedSample,
  sampleAt,
  signedIn,
  SPECIMENS_PATH,
  technologistSession,
  VISITS_PATH,
} from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const SAMPLE = `${SPECIMENS_PATH}/${cbcSample.id}`;
const rejected = rejectedSample(cbcSample);
const rejection = rejected.rejection ?? { reason: 'haemolysed', at: '', recollection: { status: 'open' } };
const recollected = {
  ...rejected,
  rejection: {
    ...rejection,
    recollection: {
      status: 'recollected' as const,
      sample: { specimenId: recollectedSample.id, sampleId: recollectedSample.sampleId },
      at: '2026-12-14T04:45:00Z',
      by: 'Desk Tester',
    },
  },
};
/** Invented counts for the last 30 days. */
const summary: RejectionSummary = {
  from: '2026-11-15',
  until: '2026-12-14',
  received: 40,
  rejected: 3,
  reasons: [
    { reason: 'clotted', count: 2 },
    { reason: 'haemolysed', count: 1 },
  ],
};

describe('rejecting a sample', () => {
  it('names the aliquots poured from it, which stay as they are [REQ-SPEC-024]', async () => {
    const poured = {
      ...sampleAt(cbcSample, 'accepted'),
      aliquots: [{ specimenId: recollectedSample.id, sampleId: recollectedSample.sampleId }],
    };
    fakeApi({ ...signedIn(technologistSession), [`GET ${SPECIMENS_PATH}`]: json({ items: [poured] }) });
    const { user } = renderApp('/samples');

    await user.type(await screen.findByRole('textbox', { name: /Sample ID/ }), '0000000013{Enter}');
    await user.click(await screen.findByRole('button', { name: 'Reject sample 0000000013' }));
    const form = within(screen.getByRole('form', { name: 'Reject sample 0000000013' }));
    expect(
      form.getByText(new RegExp(`Aliquots were poured from this sample: ${recollectedSample.sampleId}`)),
    ).toBeInTheDocument();
  });

  it('takes a coded reason and an optional note, at the bench', async () => {
    const api = fakeApi({
      ...signedIn(technologistSession),
      [`GET ${SPECIMENS_PATH}`]: json({ items: [sampleAt(cbcSample, 'received')] }),
      [`PUT ${SAMPLE}/rejection`]: json(rejected),
    });
    const { user } = renderApp('/samples');

    await user.type(await screen.findByRole('textbox', { name: /Sample ID/ }), '0000000013{Enter}');
    await user.click(await screen.findByRole('button', { name: 'Reject sample 0000000013' }));
    const form = within(screen.getByRole('form', { name: 'Reject sample 0000000013' }));
    await user.click(form.getByRole('button', { name: 'Reject sample' }));
    expect(await form.findByText('Choose why the sample is rejected.')).toBeInTheDocument();
    expect(api.sentTo(`PUT ${SAMPLE}/rejection`)).toHaveLength(0);

    await user.click(form.getByRole('radio', { name: 'Haemolysed' }));
    await user.type(form.getByRole('textbox', { name: /Note/ }), ' Pink serum ');
    await user.click(form.getByRole('button', { name: 'Reject sample' }));

    expect(await screen.findByText('Sample 0000000013 rejected. The desk will recollect it.')).toBeInTheDocument();
    expect(screen.getByRole('row', { name: /0000000013 .* Rejected Haemolysed: Pink serum/ })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Accept sample 0000000013' })).not.toBeInTheDocument();
    expect(screen.queryByRole('form', { name: 'Reject sample 0000000013' })).not.toBeInTheDocument();
    expect(api.sentTo(`PUT ${SAMPLE}/rejection`)[0]?.body).toEqual({ reason: 'haemolysed', note: 'Pink serum' });
  });
});

describe('rejecting an accepted sample', () => {
  it('warns that its recorded values are set aside, and shows why the server refuses [REQ-SPEC-016]', async () => {
    const api = fakeApi({
      ...signedIn(technologistSession),
      [`GET ${SPECIMENS_PATH}`]: json({ items: [sampleAt(cbcSample, 'accepted')] }),
      [`PUT ${SAMPLE}/rejection`]: [problem(422, 'ORDERS_TESTS_PAST_BENCH'), json(rejected)],
    });
    const { user } = renderApp('/samples');

    await user.type(await screen.findByRole('textbox', { name: /Sample ID/ }), '0000000013{Enter}');
    await user.click(await screen.findByRole('button', { name: 'Reject sample 0000000013' }));
    const form = within(screen.getByRole('form', { name: 'Reject sample 0000000013' }));
    expect(
      form.getByText(/^This sample was accepted\. Values already recorded on it are set aside/),
    ).toBeInTheDocument();

    await user.click(form.getByRole('radio', { name: 'Clotted' }));
    await user.click(form.getByRole('button', { name: 'Reject sample' }));
    expect(await form.findByText(/Send a validated test back to the bench first\.$/)).toBeInTheDocument();

    await user.click(form.getByRole('button', { name: 'Reject sample' }));
    expect(await screen.findByText('Sample 0000000013 rejected. The desk will recollect it.')).toBeInTheDocument();
    expect(api.sentTo(`PUT ${SAMPLE}/rejection`)).toHaveLength(2);
  });
});

describe('recollecting a rejected sample', () => {
  it("labels a new sample from the visit, whose label prints like the visit's others", async () => {
    const api = fakeApi({
      ...signedIn(deskSession),
      [`GET ${VISITS_PATH}/${cbcVisit.id}`]: json(cbcVisit),
      [`GET ${BILLS_PATH}`]: json({ items: [] }),
      [`GET ${SPECIMENS_PATH}`]: [json({ items: [rejected] }), json({ items: [recollected, recollectedSample] })],
      [`GET ${PRINTERS_PATH}`]: json({ items: [deskPrinter] }),
      [`PUT ${SAMPLE}/recollection`]: json(recollectedSample),
    });
    const { user } = renderApp(`/visits/${cbcVisit.id}`);

    const card = within(await screen.findByRole('region', { name: 'Samples' }));
    expect(
      await card.findByRole('row', { name: /0000000013 CBC Rejected Haemolysed: Pink serum/ }),
    ).toBeInTheDocument();
    expect(card.queryByRole('button', { name: 'Reprint the label of sample 0000000013' })).not.toBeInTheDocument();
    await user.click(card.getByRole('button', { name: 'Recollect sample 0000000013' }));

    expect(
      await card.findByText('Sample 0000000021 labelled to recollect 0000000013. Print its label, then collect it.'),
    ).toBeInTheDocument();
    expect(await card.findByRole('row', { name: /0000000021 CBC Labelled Recollects 0000000013/ })).toBeInTheDocument();
    expect(card.getByRole('row', { name: /0000000013 CBC Rejected .*Recollected as 0000000021/ })).toBeInTheDocument();
    expect(card.queryByRole('button', { name: 'Recollect sample 0000000013' })).not.toBeInTheDocument();
    expect(card.getByRole('button', { name: 'Reprint the label of sample 0000000021' })).toBeInTheDocument();
    expect(api.sentTo(`PUT ${SAMPLE}/recollection`)).toHaveLength(1);
  });
});

describe('the samples to recollect', () => {
  it("list the open tasks, and close one with a note of why it won't be recollected", async () => {
    const api = fakeApi({
      ...signedIn(deskSession),
      [`GET ${RECOLLECTIONS_PATH}`]: [json({ items: [rejected] }), json({ items: [] })],
      [`GET ${REJECTION_SUMMARY_PATH}`]: json(summary),
      [`PUT ${SAMPLE}/recollection-closure`]: json({
        ...rejected,
        rejection: { ...rejection, recollection: { status: 'closed', note: "Patient won't come back" } },
      }),
    });
    const { user } = renderApp('/recollections');

    expect(await screen.findByRole('heading', { level: 1, name: 'Samples to recollect' })).toBeInTheDocument();
    expect(
      await screen.findByRole('row', { name: /0000000013 .* EDTA \(lavender top\) CBC Haemolysed Pink serum/ }),
    ).toBeInTheDocument();
    expect(screen.getByRole('link', { name: cbcVisit.number })).toBeInTheDocument();
    await user.click(
      screen.getByRole('button', { name: 'Close the task for sample 0000000013 without recollecting it' }),
    );
    const form = within(screen.getByRole('form', { name: 'Close the task for sample 0000000013' }));
    await user.click(form.getByRole('button', { name: 'Close task' }));
    expect(await form.findByText("Say why it won't be recollected.")).toBeInTheDocument();
    await user.type(form.getByRole('textbox', { name: /Why won't it be recollected/ }), "Patient won't come back");
    await user.click(form.getByRole('button', { name: 'Close task' }));

    expect(await screen.findByText('The task for sample 0000000013 is closed.')).toBeInTheDocument();
    expect(await screen.findByText('No samples to recollect.')).toBeInTheDocument();
    expect(api.sentTo(`PUT ${SAMPLE}/recollection-closure`)[0]?.body).toEqual({ note: "Patient won't come back" });
  });

  it('recollect a sample there, pointing to its visit to print the label', async () => {
    fakeApi({
      ...signedIn(deskSession),
      [`GET ${RECOLLECTIONS_PATH}`]: [json({ items: [rejected] }), json({ items: [] })],
      [`GET ${REJECTION_SUMMARY_PATH}`]: json(summary),
      [`PUT ${SAMPLE}/recollection`]: json(recollectedSample),
    });
    const { user } = renderApp('/recollections');

    await user.click(await screen.findByRole('button', { name: 'Recollect sample 0000000013' }));

    expect(
      await screen.findByText(
        `Sample 0000000021 labelled for visit ${cbcVisit.number}. Print its label from the visit.`,
      ),
    ).toBeInTheDocument();
    expect(screen.getByRole('link', { name: `Open visit ${cbcVisit.number}` })).toHaveAttribute(
      'href',
      `/visits/${cbcVisit.id}`,
    );
  });

  it('ask the patient back by message once, then show how and when it went, or why it could not', async () => {
    const messaged = {
      ...rejected,
      rejection: {
        ...rejection,
        recollection: {
          status: 'open' as const,
          message: { channel: 'whatsapp' as const, at: '2026-12-22T05:30:00Z' },
        },
      },
    };
    const api = fakeApi({
      ...signedIn(deskSession),
      [`GET ${RECOLLECTIONS_PATH}`]: [json({ items: [rejected] }), json({ items: [messaged] })],
      [`GET ${REJECTION_SUMMARY_PATH}`]: json(summary),
      [`PUT ${SAMPLE}/recollection-message`]: [problem(422, 'SPECIMEN_PATIENT_NOT_REACHABLE'), json(messaged)],
    });
    const { user } = renderApp('/recollections');

    const send = await screen.findByRole('button', {
      name: 'Send message to the patient of sample 0000000013, asking them back',
    });
    await user.click(send);
    expect(
      await screen.findByText("The patient has no mobile number, or hasn't agreed to messages. Call them instead."),
    ).toBeInTheDocument();
    await user.click(send);

    expect(
      await screen.findByText('The patient of sample 0000000013 was sent a message asking them back.'),
    ).toBeInTheDocument();
    expect(await screen.findByText(/^Sent by WhatsApp, /)).toBeInTheDocument();
    expect(
      screen.queryByRole('button', { name: 'Send message to the patient of sample 0000000013, asking them back' }),
    ).not.toBeInTheDocument();
    expect(api.sentTo(`PUT ${SAMPLE}/recollection-message`)).toHaveLength(2);
  });

  it('show the rejection rate for the last 30 days, by reason, and to the bench without the actions', async () => {
    const api = fakeApi({
      ...signedIn(technologistSession),
      [`GET ${RECOLLECTIONS_PATH}`]: json({ items: [rejected] }),
      [`GET ${REJECTION_SUMMARY_PATH}`]: json(summary),
    });
    renderApp('/recollections');

    const rate = within(await screen.findByRole('region', { name: 'Rejection rate' }));
    expect(await rate.findByText('3 of 40 samples received were rejected (7%).')).toBeInTheDocument();
    expect(rate.getByRole('row', { name: 'Clotted 2' })).toBeInTheDocument();
    expect(rate.getByRole('row', { name: 'Haemolysed 1' })).toBeInTheDocument();
    const query = api.sentTo(`GET ${REJECTION_SUMMARY_PATH}`)[0]?.query;
    expect(query?.get('from')).toMatch(/^\d{4}-\d{2}-\d{2}$/);
    expect(query?.get('until')).toMatch(/^\d{4}-\d{2}-\d{2}$/);
    expect(await screen.findByRole('row', { name: /0000000013/ })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Recollect sample 0000000013' })).not.toBeInTheDocument();
  });
});
