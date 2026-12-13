import { screen } from '@testing-library/react';
import { fakeApi, json, problem } from '../../test/fake-api';
import { deskSession, patient, SESSION_PATH } from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

describe('a patient record', () => {
  it('shows the patient in Indian formats', async () => {
    fakeApi({
      [`GET ${SESSION_PATH}`]: json(deskSession),
      [`GET /api/v1/identity/patients/${patient.id}`]: json({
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
      [`GET ${SESSION_PATH}`]: json(deskSession),
      [`GET /api/v1/identity/patients/${patient.id}`]: problem(404, 'PLATFORM_NOT_FOUND'),
    });

    renderApp(`/patients/${patient.id}`);

    expect(await screen.findByRole('alert')).toHaveTextContent("It doesn't exist, or you can't see it.");
  });
});
