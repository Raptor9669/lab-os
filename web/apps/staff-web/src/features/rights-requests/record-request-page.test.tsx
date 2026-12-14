import { screen, within } from '@testing-library/react';
import { fakeApi, json, problem } from '../../test/fake-api';
import { CONSENTS_PATH, erasureRequest, mobileCheck, patient, patientRecord, signedIn } from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const PAGE = `/patients/${patient.id}/rights-requests/new`;
const OPEN = `POST ${CONSENTS_PATH}/${patient.id}/rights-requests`;
const SEND_CODE = `POST ${CONSENTS_PATH}/${patient.id}/mobile-checks`;

describe('recording a rights request at the desk', () => {
  it('records what the patient asks, with the document seen, once however often it is retried', async () => {
    const api = fakeApi({
      ...signedIn(),
      ...patientRecord(),
      [OPEN]: [problem(503, 'PLATFORM_UNAVAILABLE'), json(erasureRequest, 201)],
    });
    const { user } = renderApp(PAGE);

    expect(await screen.findByRole('heading', { level: 1, name: 'Record a rights request' })).toHaveFocus();
    await user.click(await screen.findByRole('radio', { name: 'Erasure' }));
    await user.type(screen.getByRole('textbox', { name: 'Their request' }), 'Please erase what you hold about me.');
    await user.click(screen.getByRole('radio', { name: 'Identity document' }));
    await user.selectOptions(screen.getByRole('combobox', { name: 'Document seen' }), 'Aadhaar');
    await user.click(screen.getByRole('button', { name: 'Record request' }));
    expect(await screen.findByRole('alert')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Record request' }));

    const done = await screen.findByRole('status');
    expect(done).toHaveFocus();
    expect(done).toHaveTextContent(
      'Erasure: Recorded. It is due on 13-01-2027 02:00 PM, and the patient was sent a receipt.',
    );
    const [first, retry] = api.sentTo(OPEN);
    expect(first?.body).toEqual({
      type: 'erasure',
      channel: 'desk',
      language: 'en',
      details: 'Please erase what you hold about me.',
      identity: { method: 'document', document: 'aadhaar' },
    });
    expect(retry?.headers.get('Idempotency-Key')).toBe(first?.headers.get('Idempotency-Key'));
    expect(api.unexpected).toEqual([]);
  });

  it('asks for what is missing, and for the nominee of a nomination, before sending anything', async () => {
    const api = fakeApi({ ...signedIn(), ...patientRecord() });
    const { user } = renderApp(PAGE);

    await user.click(await screen.findByRole('button', { name: 'Record request' }));
    expect(screen.getByText('Choose what the patient asks for.')).toBeInTheDocument();
    expect(screen.getByRole('radio', { name: 'Access to their data' })).toHaveFocus();
    expect(screen.getByRole('textbox', { name: 'Their request' })).toHaveAccessibleDescription(
      "In the patient's words. Don't write identity numbers. Write what the patient asks.",
    );

    await user.click(screen.getByRole('radio', { name: 'Naming a nominee' }));
    await user.type(screen.getByRole('textbox', { name: 'Their request' }), 'I name my husband.');
    await user.type(screen.getByRole('textbox', { name: "Nominee's mobile number" }), '12345');
    await user.click(screen.getByRole('radio', { name: 'Not checked yet' }));
    await user.click(screen.getByRole('button', { name: 'Record request' }));
    expect(screen.getByRole('textbox', { name: "Nominee's full name" })).toHaveFocus();
    expect(screen.getByText("Choose the nominee's relationship to the patient.")).toBeInTheDocument();
    expect(screen.getByText("Enter the nominee's ten-digit mobile number.")).toBeInTheDocument();
    expect(api.sentTo(OPEN)).toEqual([]);
  });

  it("checks the patient's identity by a code they read out, and says when the code is wrong", async () => {
    const api = fakeApi({
      ...signedIn(),
      ...patientRecord(),
      [SEND_CODE]: json(mobileCheck, 201),
      [OPEN]: [problem(400, 'CONSENT_CODE_WRONG', [{ field: 'code', code: 'Wrong' }]), json(erasureRequest, 201)],
    });
    const { user } = renderApp(PAGE);

    await user.click(await screen.findByRole('radio', { name: 'Grievance' }));
    await user.click(screen.getByRole('radio', { name: 'By phone' }));
    await user.type(screen.getByRole('textbox', { name: 'Their request' }), 'My report went to the wrong number.');
    await user.click(screen.getByRole('radio', { name: 'Code to their mobile' }));
    await user.click(screen.getByRole('button', { name: 'Record request' }));
    expect(screen.getByText('Send the patient a code, then enter the code they read out.')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Send code' }));
    const code = await screen.findByRole('textbox', { name: 'Code from the message' });
    expect(code).toHaveFocus();
    await user.type(code, '123456');
    await user.click(screen.getByRole('button', { name: 'Record request' }));
    expect(await screen.findByText(/That code is wrong/)).toBeInTheDocument();
    expect(code).toHaveFocus();
    await user.clear(code);
    await user.type(code, '654321');
    await user.click(screen.getByRole('button', { name: 'Record request' }));

    expect(await screen.findByRole('status')).toHaveTextContent('Recorded.');
    expect(api.sentTo(SEND_CODE)[0]?.body).toEqual({
      mobile: patient.contacts[0]?.mobile,
      channel: 'sms',
      language: 'en',
    });
    expect(api.sentTo(OPEN).at(-1)?.body).toEqual({
      type: 'grievance',
      channel: 'phone',
      language: 'en',
      details: 'My report went to the wrong number.',
      identity: { method: 'code', mobileCheckId: mobileCheck.id, code: '654321' },
    });
    expect(api.unexpected).toEqual([]);
  });

  it("lists the patient's requests and nominee on their record, with a way to record another", async () => {
    fakeApi({
      ...signedIn(),
      ...patientRecord(undefined, undefined, {
        items: [erasureRequest],
        nominee: { name: 'Test Nominee', relationship: 'spouse', mobile: '9812345670' },
      }),
    });
    const { user } = renderApp(`/patients/${patient.id}`);

    const card = await screen.findByRole('region', { name: 'Rights requests' });
    expect(await within(card).findByText('Erasure')).toBeInTheDocument();
    expect(within(card).queryByRole('link', { name: 'Erasure' })).not.toBeInTheDocument();
    expect(within(card).getByText('In progress')).toBeInTheDocument();
    expect(within(card).getByText('Nominee: Test Nominee (Husband or wife), 98123 45670')).toBeInTheDocument();
    await user.click(within(card).getByRole('link', { name: 'Record a request' }));
    expect(await screen.findByRole('heading', { level: 1, name: 'Record a rights request' })).toBeInTheDocument();
  });
});
