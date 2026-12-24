import type { Visit } from '@labos/api-client/orders';
import { screen, within } from '@testing-library/react';
import { fakeApi, json, problem, type SentRequest } from '../../test/fake-api';
import {
  adminSession,
  cbcSample,
  cbcSendOut,
  cbcVisit,
  REFERENCE_LABS_PATH,
  referenceLab,
  sampleAt,
  SEND_OUTS_PATH,
  signedIn,
  SPECIMENS_PATH,
  technologistSession,
  VISITS_PATH,
} from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const LIST = `GET ${SEND_OUTS_PATH}`;
const RECEIPT = `PUT ${SEND_OUTS_PATH}/${cbcSendOut.id}/receipt`;
const inProcess: Visit = {
  ...cbcVisit,
  items: cbcVisit.items.map((item) => ({ ...item, status: 'in_process' })),
};
const received = {
  ...cbcSendOut,
  status: 'received' as const,
  received: {
    at: '2026-12-15T06:00:00Z',
    by: 'Bench Tester',
    reference: 'RL-0001',
    contentType: 'application/pdf' as const,
    sizeBytes: 9,
  },
};

/** The send-outs lists, answered by their status filter, each reply in turn and the last one again. */
function lists(replies: { sent: Response[]; received: Response[]; returned?: Response[] }) {
  const queues = {
    sent: [...replies.sent],
    received: [...replies.received],
    returned: [...(replies.returned ?? [json({ items: [] })])],
  };
  return (request: SentRequest) => {
    const queue = queues[request.query.get('status') as keyof typeof queues];
    const reply = queue.length > 1 ? queue.shift() : queue[0];
    return reply?.clone() ?? problem(501, 'TEST_UNEXPECTED_REQUEST');
  };
}

describe('reference labs', () => {
  it('are added by the lab admin, each name once among those in use, and retired', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${REFERENCE_LABS_PATH}`]: [json({ items: [] }), json({ items: [referenceLab] }), json({ items: [] })],
      [`POST ${REFERENCE_LABS_PATH}`]: [
        problem(400, 'ORDERS_REFERENCE_LAB_INVALID', [{ field: 'name', code: 'Taken' }]),
        json(referenceLab, 201),
      ],
      [`PUT ${REFERENCE_LABS_PATH}/${referenceLab.id}/retirement`]: json({
        ...referenceLab,
        retiredAt: '2026-12-16T04:30:00Z',
      }),
    });
    const { user } = renderApp('/reference-labs');

    expect(await screen.findByText('No reference labs yet. Add the first below.')).toBeInTheDocument();
    const form = within(screen.getByRole('region', { name: 'Add a reference lab' }));
    await user.type(form.getByRole('textbox', { name: /^Name/ }), 'Invented Reference Laboratory');
    await user.type(form.getByRole('textbox', { name: /City/ }), 'Pune');
    await user.click(form.getByRole('button', { name: 'Add reference lab' }));
    expect(await form.findByText('A reference lab in use has this name.')).toBeInTheDocument();
    await user.click(form.getByRole('button', { name: 'Add reference lab' }));

    expect(await form.findByText('Invented Reference Laboratory added.')).toBeInTheDocument();
    const sent = api.sentTo(`POST ${REFERENCE_LABS_PATH}`);
    expect(sent[1]?.body).toEqual({ name: 'Invented Reference Laboratory', city: 'Pune' });
    expect(sent[1]?.headers.get('Idempotency-Key')).toBe(sent[0]?.headers.get('Idempotency-Key'));

    await user.click(await screen.findByRole('button', { name: 'Retire Invented Reference Laboratory' }));
    expect(await screen.findByText('Invented Reference Laboratory retired.')).toBeInTheDocument();
    expect(await screen.findByText('No reference labs yet. Add the first below.')).toBeInTheDocument();
  });
});

describe('send-outs', () => {
  it("sends the scanned tube's tests in process to the reference lab chosen, with a note", async () => {
    const api = fakeApi({
      ...signedIn(technologistSession),
      [`GET ${SPECIMENS_PATH}`]: json({ items: [sampleAt(cbcSample, 'accepted')] }),
      [`GET ${VISITS_PATH}/${cbcVisit.id}`]: json(inProcess),
      [`GET ${REFERENCE_LABS_PATH}`]: json({ items: [referenceLab] }),
      [LIST]: lists({ sent: [json({ items: [] }), json({ items: [cbcSendOut] })], received: [json({ items: [] })] }),
      [`POST ${SEND_OUTS_PATH}`]: json({ items: [cbcSendOut] }, 201),
    });
    const { user } = renderApp('/send-outs');

    expect(await screen.findByText('No tests are out.')).toBeInTheDocument();
    await user.type(screen.getByRole('textbox', { name: /Sample ID/ }), '0000000013{Enter}');
    const form = within(await screen.findByRole('form', { name: /Sample 0000000013 · Visit MAIN-261214-0001/ }));
    await user.click(form.getByRole('button', { name: 'Send out' }));
    expect(form.getByText('Choose at least one test.')).toBeInTheDocument();
    await user.click(form.getByRole('checkbox', { name: 'Complete blood count' }));
    expect(await form.findByDisplayValue('Invented Reference Laboratory, Pune')).toBeInTheDocument();
    await user.type(form.getByRole('textbox', { name: /Note/ }), ' Courier docket 0000 ');
    await user.click(form.getByRole('button', { name: 'Send out' }));

    expect(await screen.findByText('1 test sent to Invented Reference Laboratory.')).toBeInTheDocument();
    const [sent] = api.sentTo(`POST ${SEND_OUTS_PATH}`);
    expect(sent?.body).toEqual({
      orderItemIds: [cbcVisit.items[0]?.id],
      referenceLabId: referenceLab.id,
      note: 'Courier docket 0000',
    });
    expect(sent?.headers.get('Idempotency-Key')).toMatch(/^[0-9a-f-]{36}$/);
    expect(
      await screen.findByRole('row', {
        name: /MAIN-261214-0001 .* Complete blood count Invented Reference Laboratory/,
      }),
    ).toBeInTheDocument();
  });

  it('shows a test sent out already, and lets none be ticked that is not in process', async () => {
    fakeApi({
      ...signedIn(technologistSession),
      [`GET ${SPECIMENS_PATH}`]: json({ items: [sampleAt(cbcSample, 'accepted')] }),
      [`GET ${VISITS_PATH}/${cbcVisit.id}`]: json({
        ...cbcVisit,
        items: cbcVisit.items.map((item) => ({
          ...item,
          status: 'sent_out',
          sentOutTo: 'Invented Reference Laboratory, Pune',
        })),
      }),
      [`GET ${REFERENCE_LABS_PATH}`]: json({ items: [referenceLab] }),
      [LIST]: lists({ sent: [json({ items: [cbcSendOut] })], received: [json({ items: [] })] }),
    });
    const { user } = renderApp('/send-outs');

    await user.type(await screen.findByRole('textbox', { name: /Sample ID/ }), '0000000013{Enter}');
    expect(await screen.findByText(/Sent to Invented Reference Laboratory, Pune/)).toBeInTheDocument();
    expect(screen.getByRole('checkbox', { name: /Complete blood count/ })).toBeDisabled();
  });

  it("takes back a test the reference lab didn't do, with the reason [REQ-ORDR-024]", async () => {
    const returned = {
      ...cbcSendOut,
      status: 'returned' as const,
      returned: { at: '2026-12-15T06:00:00Z', by: 'Bench Tester', reason: 'Sample haemolysed' },
    };
    const path = `PUT ${SEND_OUTS_PATH}/${cbcSendOut.id}/return`;
    const api = fakeApi({
      ...signedIn(technologistSession),
      [LIST]: lists({
        sent: [json({ items: [cbcSendOut] }), json({ items: [] })],
        received: [json({ items: [] })],
        returned: [json({ items: [] }), json({ items: [returned] })],
      }),
      [path]: json(returned),
    });
    const { user } = renderApp('/send-outs');

    await user.click(
      await screen.findByRole('button', { name: 'Not done there: Complete blood count, visit MAIN-261214-0001' }),
    );
    await user.click(screen.getByRole('button', { name: 'Take it back' }));
    expect(screen.getByText('Give the reason in 3 to 200 characters.')).toBeInTheDocument();
    await user.type(screen.getByRole('textbox', { name: /Why it wasn't done/ }), ' Sample haemolysed ');
    await user.click(screen.getByRole('button', { name: 'Take it back' }));

    expect(
      await screen.findByText('Complete blood count, visit MAIN-261214-0001, is back at your bench.'),
    ).toBeInTheDocument();
    expect(await screen.findByRole('row', { name: /Complete blood count .* Sample haemolysed/ })).toBeInTheDocument();
    expect(api.sentTo(path)[0]?.body).toEqual({ reason: 'Sample haemolysed' });
  });

  it("records the reference lab's report with its number, and the report opens from the received list", async () => {
    const api = fakeApi({
      ...signedIn(technologistSession),
      [LIST]: lists({
        sent: [json({ items: [cbcSendOut] }), json({ items: [] })],
        received: [json({ items: [] }), json({ items: [received] })],
      }),
      [RECEIPT]: [problem(400, 'ORDERS_SEND_OUT_REPORT_INVALID', [{ field: 'file', code: 'Type' }]), json(received)],
    });
    const { user } = renderApp('/send-outs');

    await user.click(
      await screen.findByRole('button', { name: 'Record the report for Complete blood count, visit MAIN-261214-0001' }),
    );
    const form = within(screen.getByRole('form', { name: /Complete blood count · Visit MAIN-261214-0001/ }));
    await user.click(form.getByRole('button', { name: 'Record report' }));
    expect(form.getByText("Choose the report's file.")).toBeInTheDocument();
    const report = new File(['%PDF-1.7'], 'report.pdf', { type: 'application/pdf' });
    await user.upload(form.getByLabelText(/The reference lab's report/), report);
    await user.type(form.getByRole('textbox', { name: /Their report number/ }), 'RL-0001');
    await user.click(form.getByRole('button', { name: 'Record report' }));
    expect(await form.findByText('Only a JPEG or PNG photo, or a PDF, can be recorded.')).toBeInTheDocument();
    await user.click(form.getByRole('button', { name: 'Record report' }));

    expect(
      await screen.findByText(
        'Report recorded for Complete blood count, visit MAIN-261214-0001. Enter its values as results.',
      ),
    ).toBeInTheDocument();
    const sent = api.sentTo(RECEIPT);
    expect((sent[1]?.body as FormData).get('file')).toBe(report);
    expect((sent[1]?.body as FormData).get('reference')).toBe('RL-0001');
    expect(
      await screen.findByRole('link', { name: 'Open the report for Complete blood count, visit MAIN-261214-0001' }),
    ).toHaveAttribute('href', `${SEND_OUTS_PATH}/${cbcSendOut.id}/report`);
  });
});
