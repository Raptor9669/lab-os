import { screen, within } from '@testing-library/react';
import { fakeApi, json, problem } from '../../test/fake-api';
import {
  consentCapture,
  deskSession,
  patient,
  patientConsents,
  patientRecord,
  signedIn,
  technologistSession,
} from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

describe('a patient record', () => {
  it('shows the patient in Indian formats', async () => {
    fakeApi({
      ...signedIn(),
      ...patientRecord({
        ...patient,
        nameScript: 'Deva',
        fullName: 'आशा वर्मा',
        contacts: [...patient.contacts, { mobile: '9123456780', relationship: 'spouse' }],
      }),
    });

    renderApp(`/patients/${patient.id}`);

    const heading = await screen.findByRole('heading', { name: 'आशा वर्मा' });
    expect(heading).toHaveAttribute('lang', 'hi');
    expect(heading).toHaveFocus();
    expect(screen.getByText('Female, 36 years')).toBeInTheDocument();
    expect(screen.getByText('Born 04-02-1990')).toBeInTheDocument();
    expect(screen.getByText('14-12-2026 01:35 PM')).toBeInTheDocument();
    expect(screen.getByText('98765 43210')).toBeInTheDocument();
    expect(screen.getByText('(Spouse)')).toBeInTheDocument();
    expect(document.title).toBe('P00000043 · Lab OS');
  });

  it('says when there is no such patient to see', async () => {
    fakeApi({
      ...signedIn(),
      [`GET /api/v1/identity/patients/${patient.id}`]: problem(404, 'PLATFORM_NOT_FOUND'),
    });

    renderApp(`/patients/${patient.id}`);

    expect(await screen.findByRole('alert')).toHaveTextContent("It doesn't exist, or you can't see it.");
  });
});

describe('correcting a record', () => {
  const path = `PUT /api/v1/identity/patients/${patient.id}/identity`;

  it('takes the name, sex and a birth date only if it changes, with a reason [REQ-IDEN-014]', async () => {
    const corrected = { ...patient, fullName: 'Asha Varma', sex: 'male' as const, version: 2 };
    const api = fakeApi({
      ...signedIn(),
      ...patientRecord(),
      // The record is read again once it is corrected.
      [`GET /api/v1/identity/patients/${patient.id}`]: [json(patient), json(corrected)],
      [path]: json(corrected),
    });
    const { user } = renderApp(`/patients/${patient.id}`);

    await user.click(await screen.findByRole('button', { name: 'Correct name, sex or birth date' }));
    const form = within(screen.getByRole('form', { name: 'Correct this record' }));
    expect(form.getByText(/A signed report keeps what was signed until a signatory amends it\./)).toBeInTheDocument();
    expect(form.getByRole('radio', { name: 'Keep: Born 04-02-1990' })).toBeChecked();

    await user.click(form.getByRole('button', { name: 'Correct record' }));
    expect(await form.findByText('Say why the record is corrected.')).toBeInTheDocument();
    expect(api.sentTo(path)).toHaveLength(0);

    const name = form.getByRole('textbox', { name: /Full name/ });
    await user.clear(name);
    await user.type(name, ' Asha  Varma ');
    await user.click(form.getByRole('radio', { name: 'Male' }));
    await user.type(form.getByRole('textbox', { name: /Why was the record wrong/ }), ' Sex chosen wrongly ');
    await user.click(form.getByRole('button', { name: 'Correct record' }));

    expect(await screen.findByText('Record corrected.')).toBeInTheDocument();
    expect(await screen.findByRole('heading', { name: 'Asha Varma' })).toBeInTheDocument();
    expect(api.sentTo(path)[0]?.body).toEqual({ fullName: 'Asha Varma', sex: 'male', reason: 'Sex chosen wrongly' });
  });

  it('checks a new birth date before sending it', async () => {
    const api = fakeApi({ ...signedIn(), ...patientRecord(), [path]: json({ ...patient, version: 2 }) });
    const { user } = renderApp(`/patients/${patient.id}`);

    await user.click(await screen.findByRole('button', { name: 'Correct name, sex or birth date' }));
    const form = within(screen.getByRole('form', { name: 'Correct this record' }));
    await user.click(form.getByRole('radio', { name: 'Date of birth' }));
    await user.type(form.getByRole('textbox', { name: /Why was the record wrong/ }), 'Wrong date taken down');
    await user.type(form.getByRole('textbox', { name: /Date of birth/ }), '31-02-1984');
    await user.click(form.getByRole('button', { name: 'Correct record' }));
    expect(await form.findByText('Enter a real date as DD-MM-YYYY.')).toBeInTheDocument();

    await user.clear(form.getByRole('textbox', { name: /Date of birth/ }));
    await user.type(form.getByRole('textbox', { name: /Date of birth/ }), '09-03-1984');
    await user.click(form.getByRole('button', { name: 'Correct record' }));
    expect(await screen.findByText('Record corrected.')).toBeInTheDocument();
    expect(api.sentTo(path)[0]?.body).toEqual({
      fullName: patient.fullName,
      sex: patient.sex,
      birth: { dateOfBirth: '1984-03-09' },
      reason: 'Wrong date taken down',
    });
  });

  it("isn't offered to staff who may not correct records", async () => {
    fakeApi({ ...signedIn(technologistSession), ...patientRecord() });
    renderApp(`/patients/${patient.id}`);

    await screen.findByRole('heading', { name: patient.fullName });
    expect(screen.queryByRole('button', { name: 'Correct name, sex or birth date' })).not.toBeInTheDocument();
  });
});

describe("a patient's privacy choices", () => {
  const since = '2026-12-14T08:05:00Z';

  it('shows what the patient agreed to and declined, and lets the desk ask again', async () => {
    fakeApi({
      ...signedIn(),
      ...patientRecord(
        patient,
        patientConsents(
          patient,
          [
            { purpose: 'testing-and-reporting', status: 'given', since, noticeVersion: 1 },
            { purpose: 'report-by-sms', status: 'declined', since, noticeVersion: 1 },
          ],
          consentCapture(['testing-and-reporting']),
        ),
      ),
    });
    const { user } = renderApp(`/patients/${patient.id}`);

    const choices = await screen.findByRole('region', { name: 'Privacy choices' });
    expect(await within(choices).findByText('Testing and reporting')).toBeInTheDocument();
    expect(within(choices).getByText('Reports by SMS')).toBeInTheDocument();
    expect(within(choices).getByText('Agreed')).toBeInTheDocument();
    expect(within(choices).getByText('Declined')).toBeInTheDocument();
    expect(within(choices).getAllByText('Since 14-12-2026 01:35 PM, under notice version 1')).toHaveLength(2);
    expect(
      within(choices).getByText(
        'Last recorded on 14-12-2026 01:35 PM, confirmed with a code sent to the number ending 3210.',
      ),
    ).toBeInTheDocument();

    expect(within(choices).getByRole('link', { name: "On the patient's phone" })).toHaveAttribute(
      'href',
      `/patients/${patient.id}/consent/phone`,
    );
    expect(within(choices).getByRole('link', { name: 'Withdraw consent' })).toHaveAttribute(
      'href',
      `/patients/${patient.id}/consent/withdraw`,
    );
    await user.click(within(choices).getByRole('link', { name: 'Record new choices' }));
    expect(await screen.findByRole('heading', { level: 1, name: 'Privacy choices' })).toBeInTheDocument();
    expect(window.location.pathname).toBe(`/patients/${patient.id}/consent`);
  });

  it('shows staff who only view them what is still to ask', async () => {
    fakeApi({
      ...signedIn({ ...deskSession, permissions: ['consent.record.view', 'identity.patient.view'] }),
      ...patientRecord(),
    });

    renderApp(`/patients/${patient.id}`);

    const choices = await screen.findByRole('region', { name: 'Privacy choices' });
    expect(await within(choices).findAllByText('Not asked')).toHaveLength(2);
    expect(within(choices).queryByRole('link')).not.toBeInTheDocument();
  });

  it('are not shown to staff without the permission to see them', async () => {
    fakeApi({ ...signedIn({ ...deskSession, permissions: ['identity.patient.view'] }), ...patientRecord() });

    renderApp(`/patients/${patient.id}`);

    expect(await screen.findByRole('heading', { level: 1, name: 'Asha Verma' })).toBeInTheDocument();
    expect(screen.queryByRole('region', { name: 'Privacy choices' })).not.toBeInTheDocument();
  });
});
