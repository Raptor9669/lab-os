import { screen, waitFor } from '@testing-library/react';
import { fakeApi, json, problem, unreachable } from '../../test/fake-api';
import {
  childPatient,
  consentCapture,
  deskSession,
  mobileCheck,
  notice,
  NOTICE_PATH,
  noticeVersion,
  patient,
  patientConsents,
  patientRecord,
  signedIn,
} from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const PAGE = `/patients/${patient.id}/consent`;
const SEND = `POST /api/v1/consent/patients/${patient.id}/mobile-checks`;
const RECORD = `POST /api/v1/consent/patients/${patient.id}/captures`;

describe('taking consent at the desk', () => {
  it('records the purposes the patient ticks, confirmed by a code sent to their mobile', async () => {
    const api = fakeApi({
      ...signedIn(),
      ...patientRecord(),
      [SEND]: json({ ...mobileCheck, channel: 'whatsapp' }, 201),
      [RECORD]: json({ ...consentCapture(['testing-and-reporting']), language: 'hi' }, 201),
    });
    const { user } = renderApp(PAGE);

    expect(await screen.findByRole('heading', { level: 1, name: 'Privacy choices' })).toHaveFocus();
    expect(await screen.findByRole('checkbox', { name: 'I agree to: Testing and reporting' })).not.toBeChecked();
    expect(screen.getByRole('checkbox', { name: 'I agree to: Reports by SMS' })).not.toBeChecked();

    // The patient reads in Hindi, and agrees to one purpose of two.
    await user.click(screen.getByRole('button', { name: 'हिन्दी' }));
    await user.click(screen.getByRole('checkbox', { name: 'मैं इसके लिए सहमत हूँ: जाँच और रिपोर्ट' }));
    await user.click(screen.getByRole('radio', { name: 'WhatsApp' }));
    expect(screen.getByRole('radio', { name: "98765 43210 (Patient's own)" })).toBeChecked();
    await user.click(screen.getByRole('button', { name: 'Send code' }));

    expect(
      await screen.findByText(
        'A code was sent to the number ending 3210 by WhatsApp. It works until 14-12-2026 01:45 PM.',
      ),
    ).toBeInTheDocument();
    expect(api.sentTo(SEND)[0]?.body).toEqual({ mobile: '9876543210', channel: 'whatsapp', language: 'hi' });
    const code = screen.getByRole('textbox', { name: 'Code from the message' });
    expect(code).toHaveFocus();
    await user.type(code, '123456{Enter}');

    expect(
      await screen.findByText('Choices recorded on 14-12-2026 01:35 PM. A receipt was sent to the number ending 3210.'),
    ).toHaveFocus();
    const [recorded] = api.sentTo(RECORD);
    expect(recorded?.body).toEqual({
      noticeVersion: 1,
      language: 'hi',
      purposes: ['testing-and-reporting'],
      mobileCheckId: mobileCheck.id,
      code: '123456',
    });
    expect(recorded?.headers.get('Idempotency-Key')).toMatch(/^[0-9a-f-]{36}$/);
    expect(screen.getAllByRole('term').map((term) => term.textContent)).toEqual([
      'Testing and reporting',
      'Reports by SMS',
    ]);
    expect(screen.getAllByRole('definition').map((status) => status.textContent)).toEqual(['Agreed', 'Declined']);
    expect(api.unexpected).toEqual([]);
  });

  it('says at the field when the code is wrong, and records once when a reply is lost', async () => {
    const api = fakeApi({
      ...signedIn(),
      ...patientRecord(),
      [SEND]: json(mobileCheck, 201),
      [RECORD]: [
        problem(400, 'CONSENT_CODE_WRONG', [{ field: 'code', code: 'Wrong' }]),
        unreachable(),
        json(consentCapture([]), 201),
      ],
    });
    const { user } = renderApp(PAGE);

    await user.click(await screen.findByRole('button', { name: 'Send code' }));
    const code = await screen.findByRole('textbox', { name: 'Code from the message' });
    await user.type(code, '111111{Enter}');
    expect(
      await screen.findByText('That code is wrong. Check it and try again; after five wrong tries, send a new code.'),
    ).toBeInTheDocument();
    expect(code).toHaveAttribute('aria-invalid', 'true');
    expect(code).toHaveFocus();

    await user.clear(code);
    expect(code).not.toHaveAttribute('aria-invalid');
    await user.type(code, '123456{Enter}');
    expect(await screen.findByRole('alert')).toHaveTextContent("Can't reach Lab OS.");
    await user.click(screen.getByRole('button', { name: 'Record choices' }));
    expect(await screen.findByText(/^Choices recorded on/)).toBeInTheDocument();

    const keys = api.sentTo(RECORD).map((request) => request.headers.get('Idempotency-Key'));
    expect(keys).toHaveLength(3);
    expect(keys[2]).toBe(keys[1]);
    expect(keys[1]).not.toBe(keys[0]);
  });

  it('asks for the six digits before sending anything', async () => {
    const api = fakeApi({ ...signedIn(), ...patientRecord(), [SEND]: json(mobileCheck, 201) });
    const { user } = renderApp(PAGE);

    await user.click(await screen.findByRole('button', { name: 'Send code' }));
    const code = await screen.findByRole('textbox', { name: 'Code from the message' });
    await user.type(code, 'ab12');
    expect(code).toHaveValue('12');
    await user.click(screen.getByRole('button', { name: 'Record choices' }));

    expect(screen.getByText('Enter the six digits from the message.')).toBeInTheDocument();
    expect(code).toHaveFocus();
    expect(api.sentTo(RECORD)).toEqual([]);
  });

  it('starts the choices again on a newer notice, with the code already sent', async () => {
    const api = fakeApi({
      ...signedIn(),
      ...patientRecord(),
      [`GET ${NOTICE_PATH}`]: [json(notice(1)), json(notice(1, 2))],
      [`GET ${NOTICE_PATH}/versions/2`]: json(noticeVersion(2)),
      [SEND]: json(mobileCheck, 201),
      [RECORD]: [
        problem(422, 'CONSENT_NOTICE_VERSION_SUPERSEDED'),
        json({ ...consentCapture(['report-by-sms']), noticeVersion: 2 }, 201),
      ],
    });
    const { user } = renderApp(PAGE);

    await user.click(await screen.findByRole('checkbox', { name: 'I agree to: Testing and reporting' }));
    await user.click(screen.getByRole('button', { name: 'Send code' }));
    await user.type(await screen.findByRole('textbox', { name: 'Code from the message' }), '123456{Enter}');

    expect(
      await screen.findByText(
        'A newer version of the privacy notice was published. Show the patient the new version and ask again.',
      ),
    ).toBeInTheDocument();
    await waitFor(() => {
      expect(screen.getByRole('checkbox', { name: 'I agree to: Testing and reporting' })).not.toBeChecked();
    });
    await user.click(screen.getByRole('checkbox', { name: 'I agree to: Reports by SMS' }));
    await user.type(screen.getByRole('textbox', { name: 'Code from the message' }), '123456{Enter}');

    expect(await screen.findByText(/^Choices recorded on/)).toBeInTheDocument();
    expect(api.sentTo(RECORD)[1]?.body).toMatchObject({
      noticeVersion: 2,
      purposes: ['report-by-sms'],
      mobileCheckId: mobileCheck.id,
    });
    expect(api.sentTo(SEND)).toHaveLength(1);
  });

  it('says why no code was sent', async () => {
    fakeApi({ ...signedIn(), ...patientRecord(), [SEND]: problem(422, 'CONSENT_TOO_MANY_CODES') });
    const { user } = renderApp(PAGE);

    await user.click(await screen.findByRole('button', { name: 'Send code' }));

    expect(await screen.findByRole('alert')).toHaveTextContent(
      'This patient has been sent five codes in the last hour. Try again later.',
    );
    expect(screen.queryByRole('textbox', { name: 'Code from the message' })).not.toBeInTheDocument();
  });

  it('has a parent choose for a child, by name, with a code to their own number', async () => {
    const child = childPatient('parent');
    const api = fakeApi({
      ...signedIn(),
      ...patientRecord(child, { ...patientConsents(child), child: true }),
      [SEND]: json({ ...mobileCheck, mobileLastFour: '0001' }, 201),
      [RECORD]: json(
        { ...consentCapture(['testing-and-reporting']), guardian: { name: 'Test Parent', relationship: 'parent' } },
        201,
      ),
    });
    const { user } = renderApp(PAGE);

    expect(
      await screen.findByText(/^This patient may be under 18\. Their parent or guardian reads/),
    ).toBeInTheDocument();
    expect(screen.queryByRole('radio', { name: "98765 43210 (Patient's own)" })).not.toBeInTheDocument();
    await user.click(screen.getByRole('checkbox', { name: 'I agree to: Testing and reporting' }));
    await user.click(screen.getByRole('button', { name: 'Send code' }));
    expect(api.sentTo(SEND)[0]?.body).toMatchObject({ mobile: '9876500001' });

    await user.type(await screen.findByRole('textbox', { name: 'Code from the message' }), '123456{Enter}');
    const name = screen.getByRole('textbox', { name: "Parent's or guardian's name" });
    expect(name).toHaveFocus();
    expect(screen.getByText('Enter the name of the parent or guardian.')).toBeInTheDocument();
    expect(api.sentTo(RECORD)).toEqual([]);

    await user.type(name, ' Test Parent {Enter}');
    expect(await screen.findByText(/^Choices recorded on/)).toBeInTheDocument();
    expect(api.sentTo(RECORD)[0]?.body).toMatchObject({ guardianName: 'Test Parent', code: '123456' });
  });

  it("needs a parent's or guardian's number on a child's record", async () => {
    const child = childPatient();
    fakeApi({ ...signedIn(), ...patientRecord(child, { ...patientConsents(child), child: true }) });

    renderApp(PAGE);

    expect(
      await screen.findByText(/Add the parent's or guardian's mobile number to the record first\.$/),
    ).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Send code' })).not.toBeInTheDocument();
  });

  it('needs a mobile number on the record to send the code to', async () => {
    fakeApi({ ...signedIn(), ...patientRecord({ ...patient, contacts: [] }) });

    renderApp(PAGE);

    expect(await screen.findByText(/^This patient has no mobile number on their record/)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Send code' })).not.toBeInTheDocument();
  });

  it('needs the lab to have published its notice', async () => {
    fakeApi({ ...signedIn(), ...patientRecord(), [`GET ${NOTICE_PATH}`]: json(notice()) });

    renderApp(PAGE);

    expect(await screen.findByText("The lab hasn't published its privacy notice yet.")).toBeInTheDocument();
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
