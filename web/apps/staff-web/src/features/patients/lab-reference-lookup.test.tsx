import { screen, within } from '@testing-library/react';
import { fakeApi, json, problem } from '../../test/fake-api';
import {
  complyEntitlements,
  complyPatient,
  deskSession,
  patientRecord,
  signedIn,
  summaryOf,
} from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const LOOKUP = 'POST /api/v1/identity/patient-lookups';
const REGISTER = 'POST /api/v1/identity/patients';
const MATCHES = 'POST /api/v1/identity/patient-matches';

describe('patients in a lab that keeps its own LIS', () => {
  it('finds a patient by the ID the LIS gave them', async () => {
    const api = fakeApi({
      ...signedIn(deskSession, complyEntitlements),
      [LOOKUP]: json({ items: [summaryOf(complyPatient)] }),
    });

    const { user } = renderApp('/patients');
    const input = await screen.findByRole('textbox', { name: /Patient's ID in your LIS/ });
    expect(screen.getByRole('heading', { level: 1, name: 'Find a patient by their LIS ID' })).toBeInTheDocument();
    expect(input).toHaveFocus();
    await user.type(input, ' lab/2027/0451 ');
    await user.click(screen.getByRole('button', { name: 'Find' }));

    const row = within(await screen.findByRole('row', { name: /LAB\/2027\/0451/ }));
    expect(row.getByRole('link', { name: complyPatient.patientNumber })).toHaveAttribute(
      'href',
      `/patients/${complyPatient.id}`,
    );
    expect(row.getByText(complyPatient.fullName)).toBeInTheDocument();
    expect(api.sentTo(LOOKUP).map((request) => request.body)).toEqual([{ labReference: 'lab/2027/0451' }]);
    expect(api.unexpected).toEqual([]);
  });

  it('says what an ID needs before asking the server', async () => {
    const api = fakeApi(signedIn(deskSession, complyEntitlements));

    const { user } = renderApp('/patients');
    await user.type(await screen.findByRole('textbox', { name: /Patient's ID in your LIS/ }), 'LAB 12');
    await user.click(screen.getByRole('button', { name: 'Find' }));

    expect(
      await screen.findByText('Enter the ID as your LIS shows it: up to 40 letters, digits and / . _ -'),
    ).toBeInTheDocument();
    expect(api.sentTo(LOOKUP)).toEqual([]);
  });

  it('adds a patient the LIS has just registered, with that ID, and never checks for duplicates', async () => {
    const api = fakeApi({
      ...signedIn(deskSession, complyEntitlements),
      [LOOKUP]: json({ items: [] }),
      [REGISTER]: json(complyPatient, 201),
      ...patientRecord(complyPatient),
    });

    const { user } = renderApp('/patients');
    await user.type(await screen.findByRole('textbox', { name: /Patient's ID in your LIS/ }), 'LAB/2027/0451');
    await user.click(screen.getByRole('button', { name: 'Find' }));
    expect(await screen.findByText('No patient has the LIS ID LAB/2027/0451.')).toBeInTheDocument();
    await user.click(screen.getByRole('link', { name: 'Add this patient' }));

    // The ID comes along, and the form starts at the name.
    expect(await screen.findByRole('textbox', { name: /Patient's ID in your LIS/ })).toHaveValue('LAB/2027/0451');
    expect(screen.getByRole('textbox', { name: 'Full name' })).toHaveFocus();
    await user.type(screen.getByRole('textbox', { name: 'Full name' }), 'Asha Verma');
    await user.click(screen.getByRole('radio', { name: 'Female' }));
    await user.type(screen.getByRole('textbox', { name: 'Date of birth' }), '04-02-1990');
    await user.click(screen.getByRole('button', { name: 'Register patient' }));

    expect(await screen.findByText('Patient P00000043 registered.')).toBeInTheDocument();
    expect(screen.getByText('ID in your LIS')).toBeInTheDocument();
    expect(screen.getByText('LAB/2027/0451')).toBeInTheDocument();
    expect(api.sentTo(REGISTER).map((request) => request.body)).toEqual([
      { labReference: 'LAB/2027/0451', fullName: 'Asha Verma', sex: 'female', birth: { dateOfBirth: '1990-02-04' } },
    ]);
    expect(api.sentTo(MATCHES)).toEqual([]);
    expect(screen.queryByRole('status', { name: 'This patient may already be registered' })).not.toBeInTheDocument();
  });

  it('asks for the ID, and when another patient has it, opens them instead', async () => {
    fakeApi({
      ...signedIn(deskSession, complyEntitlements),
      [REGISTER]: problem(422, 'IDENTITY_LAB_REFERENCE_TAKEN'),
      [LOOKUP]: json({ items: [summaryOf(complyPatient)] }),
    });

    const { user } = renderApp('/patients/new');
    const reference = await screen.findByRole('textbox', { name: /Patient's ID in your LIS/ });
    expect(reference).toHaveFocus();
    await user.type(screen.getByRole('textbox', { name: 'Full name' }), 'Asha Verma');
    await user.click(screen.getByRole('radio', { name: 'Female' }));
    await user.type(screen.getByRole('textbox', { name: 'Date of birth' }), '04-02-1990');
    await user.click(screen.getByRole('button', { name: 'Register patient' }));
    expect(
      await screen.findByText('Enter the ID as your LIS shows it: up to 40 letters, digits and / . _ -'),
    ).toBeInTheDocument();

    await user.type(reference, 'LAB/2027/0451');
    await user.click(screen.getByRole('button', { name: 'Register patient' }));
    expect(await screen.findByText('Another patient has this ID.')).toBeInTheDocument();
    await user.click(screen.getByRole('link', { name: 'Open the patient with this ID' }));

    expect(await screen.findByRole('row', { name: /LAB\/2027\/0451/ })).toBeInTheDocument();
    expect(screen.getByRole('textbox', { name: /Patient's ID in your LIS/ })).toHaveValue('LAB/2027/0451');
  });
});
