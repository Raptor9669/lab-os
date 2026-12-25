import { screen, within } from '@testing-library/react';
import { fakeApi, json, problem } from '../../test/fake-api';
import { patient, patientRecord, signedIn, summaryOf } from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const SEARCH = 'POST /api/v1/identity/patient-searches';
const second = summaryOf(patient, {
  id: '9c8b7a65-4321-4fed-8cba-987654321012',
  patientNumber: 'P00000044',
  fullName: 'Asha Varma',
});

describe('finding a patient', () => {
  it('searches what the desk types, in the request body, and shows more on request', async () => {
    const api = fakeApi({
      ...signedIn(),
      [SEARCH]: [json({ items: [summaryOf(patient)], nextCursor: 'next-1' }), json({ items: [second] })],
    });

    const { user } = renderApp('/patients');
    await user.type(
      await screen.findByRole('textbox', { name: 'Patient ID, mobile number, ABHA or name' }),
      'asha{Enter}',
    );

    const table = await screen.findByRole('table');
    const row = within(table).getByRole('row', { name: /P00000043/ });
    expect(row).toHaveTextContent('Asha Verma');
    expect(row).toHaveTextContent('F / 36 y');
    expect(row).toHaveTextContent('ends 3210');
    expect(row).toHaveTextContent('411001');
    expect(api.sentTo(SEARCH)[0]?.body).toEqual({ query: 'asha', limit: 20 });

    await user.click(screen.getByRole('button', { name: 'Show more' }));
    expect(await screen.findByRole('row', { name: /P00000044/ })).toBeInTheDocument();
    expect(api.sentTo(SEARCH)[1]?.body).toEqual({ query: 'asha', limit: 20, cursor: 'next-1' });
    expect(screen.queryByRole('button', { name: 'Show more' })).not.toBeInTheDocument();
    expect(screen.getByText('2 patients shown')).toBeInTheDocument();
  });

  it('says when nobody matches', async () => {
    fakeApi({ ...signedIn(), [SEARCH]: json({ items: [] }) });

    const { user } = renderApp('/patients');
    await user.type(
      await screen.findByRole('textbox', { name: 'Patient ID, mobile number, ABHA or name' }),
      'zz{Enter}',
    );

    expect(await screen.findByText('No patient matches “zz”.')).toBeInTheDocument();
  });

  it('explains a search the server refuses', async () => {
    fakeApi({ ...signedIn(), [SEARCH]: problem(400, 'IDENTITY_SEARCH_QUERY_INVALID') });

    const { user } = renderApp('/patients');
    await user.type(
      await screen.findByRole('textbox', { name: 'Patient ID, mobile number, ABHA or name' }),
      'a{Enter}',
    );

    // Said at the field: nothing failed, so there is no reference to give support.
    await screen.findByText(
      'Search by patient ID, a 10-digit mobile number, an ABHA number or address, or at least two letters of a name.',
    );
    expect(screen.getByRole('textbox', { name: 'Patient ID, mobile number, ABHA or name' })).toBeInvalid();
    expect(screen.queryByText(/Reference test-request-1/)).not.toBeInTheDocument();
  });

  it('remembers the search while the desk looks at a patient', async () => {
    fakeApi({
      ...signedIn(),
      [SEARCH]: json({ items: [summaryOf(patient)] }),
      ...patientRecord(),
    });

    const { user } = renderApp('/patients');
    await user.type(
      await screen.findByRole('textbox', { name: 'Patient ID, mobile number, ABHA or name' }),
      'asha{Enter}',
    );
    await user.click(await screen.findByRole('link', { name: 'P00000043' }));
    await screen.findByRole('heading', { name: 'Asha Verma' });
    await user.click(screen.getByRole('link', { name: 'Find a patient' }));

    expect(await screen.findByRole('textbox', { name: 'Patient ID, mobile number, ABHA or name' })).toHaveValue('asha');
    expect(await screen.findByRole('row', { name: /P00000043/ })).toBeInTheDocument();
    expect(window.location.search).toBe('');
  });
});
