import { screen, within } from '@testing-library/react';
import { fakeApi, json, problem } from '../../test/fake-api';
import {
  childPatient,
  CONSENTS_PATH,
  deskSession,
  patient,
  patientConsents,
  patientRecord,
  qrInvitation,
  signedIn,
  webInvitation,
} from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const PAGE = `/patients/${patient.id}/consent/phone`;
const INVITE = `POST ${CONSENTS_PATH}/${patient.id}/invitations`;
const FOLLOW = `GET ${CONSENTS_PATH}/${patient.id}/invitations/${qrInvitation.id}`;
const QR_CODE = '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 29 29"><path d="M4,4h1v1h-1z"/></svg>';

describe('consent on the patient’s phone', () => {
  it('shows a QR code for the patient to scan, and follows until they have recorded their choices', async () => {
    const api = fakeApi({
      ...signedIn(),
      ...patientRecord(),
      [INVITE]: json({ ...qrInvitation, link: 'https://patient.example.invalid/c/token', qrCode: QR_CODE }, 201),
      [FOLLOW]: [json(qrInvitation), json({ ...qrInvitation, status: 'answered', captureId: 'capture-1' })],
    });
    const { user } = renderApp(PAGE);

    expect(await screen.findByRole('heading', { level: 1, name: "Consent on the patient's phone" })).toHaveFocus();
    expect(await screen.findByRole('radio', { name: 'Show a QR code' })).toBeChecked();
    await user.click(screen.getByRole('button', { name: 'Show the QR code' }));

    const code = await screen.findByRole('img', { name: "QR code of the patient's link" });
    expect(code.getAttribute('src')).toBe(`data:image/svg+xml;charset=utf-8,${encodeURIComponent(QR_CODE)}`);
    expect(
      screen.getByText("Ask the patient to scan this with their phone's camera. It works until 14-12-2026 02:05 PM."),
    ).toBeInTheDocument();
    expect(screen.getByText('Waiting for the patient to record their choices.')).toBeInTheDocument();
    const [sent] = api.sentTo(INVITE);
    expect(sent?.body).toEqual({ channel: 'qr' });
    expect(sent?.headers.get('Idempotency-Key')).toMatch(/^[0-9a-f-]{36}$/);

    expect(
      await screen.findByText('The patient has recorded their choices.', {}, { timeout: 5000 }),
    ).toBeInTheDocument();
    expect(screen.queryByRole('img')).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Invite again' })).not.toBeInTheDocument();
    expect(api.unexpected).toEqual([]);
  }, 10_000);

  it('sends a link to a number on the record, in the language the patient reads', async () => {
    const api = fakeApi({
      ...signedIn(),
      ...patientRecord(),
      [INVITE]: json({ ...webInvitation, sentTo: { ...webInvitation.sentTo, channel: 'whatsapp' } }, 201),
      [FOLLOW]: json({ ...webInvitation, sentTo: { ...webInvitation.sentTo, channel: 'whatsapp' } }),
    });
    const { user } = renderApp(PAGE);

    await user.click(await screen.findByRole('radio', { name: 'Send a link' }));
    expect(screen.getByRole('radio', { name: "98765 43210 (Patient's own)" })).toBeChecked();
    await user.click(screen.getByRole('radio', { name: 'WhatsApp' }));
    await user.click(within(screen.getByRole('radiogroup', { name: 'In' })).getByRole('radio', { name: 'हिन्दी' }));
    await user.click(screen.getByRole('button', { name: 'Send the link' }));

    expect(
      await screen.findByText(
        'A link was sent to the number ending 3210 by WhatsApp. It works until 21-12-2026 01:35 PM.',
      ),
    ).toBeInTheDocument();
    expect(api.sentTo(INVITE)[0]?.body).toEqual({
      channel: 'web',
      mobile: '9876543210',
      messageChannel: 'whatsapp',
      language: 'hi',
    });
    expect(screen.queryByRole('img')).not.toBeInTheDocument();
  });

  it("sends a child's link to their guardian's number only", async () => {
    const child = childPatient('guardian');
    const api = fakeApi({
      ...signedIn(),
      ...patientRecord(child, { ...patientConsents(child), child: true }),
      [INVITE]: json(webInvitation, 201),
      [FOLLOW]: json(webInvitation),
    });
    const { user } = renderApp(PAGE);

    expect(
      await screen.findByText(/^This patient may be under 18\. Their parent or guardian opens/),
    ).toBeInTheDocument();
    await user.click(screen.getByRole('radio', { name: 'Send a link' }));
    expect(screen.queryByRole('radio', { name: "98765 43210 (Patient's own)" })).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Send the link' }));

    expect(await screen.findByText(/^A link was sent to the number/)).toBeInTheDocument();
    expect(api.sentTo(INVITE)[0]?.body).toMatchObject({ mobile: '9876500001' });
  });

  it('says when the invitation has closed, and invites again', async () => {
    const api = fakeApi({
      ...signedIn(),
      ...patientRecord(),
      [INVITE]: json({ ...qrInvitation, qrCode: QR_CODE }, 201),
      [FOLLOW]: json({ ...qrInvitation, status: 'expired' }),
    });
    const { user } = renderApp(PAGE);

    await user.click(await screen.findByRole('button', { name: 'Show the QR code' }));
    expect(await screen.findByText('The invitation has expired. Invite the patient again.')).toBeInTheDocument();
    expect(screen.queryByRole('img')).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Invite again' }));

    await user.click(await screen.findByRole('button', { name: 'Show the QR code' }));
    const keys = api.sentTo(INVITE).map((request) => request.headers.get('Idempotency-Key'));
    expect(keys).toHaveLength(2);
    expect(keys[1]).not.toBe(keys[0]);
  });

  it('says why no invitation was issued', async () => {
    fakeApi({ ...signedIn(), ...patientRecord(), [INVITE]: problem(422, 'CONSENT_NO_MOBILE_ON_RECORD') });
    const { user } = renderApp(PAGE);

    await user.click(await screen.findByRole('button', { name: 'Show the QR code' }));

    expect(await screen.findByRole('alert')).toHaveTextContent(
      "This patient has no mobile number on their record, so a code can't confirm their choices. Add one first.",
    );
  });

  it('needs a mobile number on the record for the code that confirms the choices', async () => {
    fakeApi({ ...signedIn(), ...patientRecord({ ...patient, contacts: [] }) });

    renderApp(PAGE);

    expect(await screen.findByText(/^This patient has no mobile number on their record/)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Show the QR code' })).not.toBeInTheDocument();
  });

  it('is only for staff who take consent', async () => {
    fakeApi({
      ...signedIn({ ...deskSession, permissions: ['consent.notice.view', 'consent.record.view'] }),
      ...patientRecord(),
    });

    renderApp(PAGE);

    expect(await screen.findByRole('alert')).toHaveTextContent("You don't have permission to do this.");
  });
});
