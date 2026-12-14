import { screen, within } from '@testing-library/react';
import { fakeApi, problem } from '../../test/fake-api';
import { consentCapture, deskSession, patient, patientConsents, patientRecord, signedIn } from '../../test/fixtures';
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
