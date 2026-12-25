import { screen, within } from '@testing-library/react';
import type { UserEvent } from '@testing-library/user-event';
import { fakeApi, json, problem, unreachable } from '../../test/fake-api';
import { deskSession, likelyMatch, patient, patientRecord, signedIn } from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const REGISTER = 'POST /api/v1/identity/patients';
const MATCHES = 'POST /api/v1/identity/patient-matches';
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;

async function fillIn(user: UserEvent) {
  await user.type(await screen.findByRole('textbox', { name: 'Full name' }), '  Asha   Verma ');
  await user.click(screen.getByRole('radio', { name: 'Female' }));
  await user.type(screen.getByRole('textbox', { name: 'Date of birth' }), '04-02-1990');
  await user.type(screen.getByRole('textbox', { name: 'Mobile number 1' }), '+91 98765-43210');
}

describe('registering a patient', () => {
  it('warns of a likely duplicate, then registers the patient once', async () => {
    const api = fakeApi({
      ...signedIn(),
      [MATCHES]: json({ items: [likelyMatch] }),
      [REGISTER]: json(patient, 201),
      ...patientRecord(),
    });

    const { user } = renderApp('/patients/new');
    await fillIn(user);

    const panel = within(await screen.findByRole('status', { name: 'This patient may already be registered' }));
    expect(panel.getByText('Likely the same person')).toBeInTheDocument();
    expect(panel.getByText('Same mobile number')).toBeInTheDocument();
    expect(panel.getByRole('link', { name: 'Open P00000042' })).toBeInTheDocument();
    expect(api.sentTo(MATCHES).at(-1)?.body).toEqual({
      fullName: 'Asha Verma',
      sex: 'female',
      birth: { dateOfBirth: '1990-02-04' },
      contacts: [{ mobile: '9876543210', relationship: 'self' }],
    });

    await user.click(screen.getByRole('button', { name: 'Register patient' }));

    expect(await screen.findByText('Patient P00000043 registered.')).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'Asha Verma' })).toBeInTheDocument();
    const [sent] = api.sentTo(REGISTER);
    expect(api.sentTo(REGISTER)).toHaveLength(1);
    expect(sent?.headers.get('Idempotency-Key')).toMatch(UUID);
    expect(sent?.body).toEqual({
      fullName: 'Asha Verma',
      sex: 'female',
      birth: { dateOfBirth: '1990-02-04' },
      contacts: [{ mobile: '9876543210', relationship: 'self' }],
    });
    expect(api.unexpected).toEqual([]);
  });

  it('shows a match found only as the details are sent, and registers on the next press [REQ-IDEN-005]', async () => {
    let answer: (response: Response) => void = () => undefined;
    const api = fakeApi({
      ...signedIn(),
      // The search is still running when the desk presses the button.
      [MATCHES]: () => json({ items: [] }),
      [REGISTER]: json(patient, 201),
      ...patientRecord(),
    });
    const { user } = renderApp('/patients/new');
    await fillIn(user);
    const slow = new Promise<Response>((resolve) => {
      answer = resolve;
    });
    const later = fakeApi({
      ...signedIn(),
      [MATCHES]: () => slow,
      [REGISTER]: json(patient, 201),
      ...patientRecord(),
    });
    await user.type(screen.getByRole('textbox', { name: 'Full name' }), 'Rao');
    await user.click(screen.getByRole('button', { name: 'Register patient' }));
    expect(await screen.findByRole('button', { name: 'Checking…' })).toBeDisabled();
    answer(json({ items: [likelyMatch] }));

    expect(
      await screen.findByText(/^Someone already registered may be this patient, so nothing was saved/),
    ).toBeVisible();
    expect(screen.getByRole('link', { name: 'Open P00000042' })).toBeInTheDocument();
    expect([...api.sentTo(REGISTER), ...later.sentTo(REGISTER)]).toHaveLength(0);

    await user.click(screen.getByRole('button', { name: 'Register patient' }));
    expect(await screen.findByText('Patient P00000043 registered.')).toBeInTheDocument();
    expect(later.sentTo(REGISTER)).toHaveLength(1);
  });

  it('registers no one while it cannot check who is registered already [REQ-IDEN-005]', async () => {
    const api = fakeApi({ ...signedIn(), [MATCHES]: problem(500, 'INTERNAL_ERROR'), [REGISTER]: json(patient, 201) });
    const { user } = renderApp('/patients/new');
    await fillIn(user);
    await user.click(screen.getByRole('button', { name: 'Register patient' }));

    expect(await screen.findByRole('alert')).toHaveTextContent('Reference test-request-1');
    expect(screen.getByRole('button', { name: 'Register patient' })).toBeEnabled();
    expect(api.sentTo(REGISTER)).toHaveLength(0);
  });

  it('drops the warning once the details no longer describe the patient', async () => {
    fakeApi({ ...signedIn(), [MATCHES]: json({ items: [likelyMatch] }) });

    const { user } = renderApp('/patients/new');
    await fillIn(user);
    expect(await screen.findByRole('status', { name: 'This patient may already be registered' })).toBeInTheDocument();

    await user.clear(screen.getByRole('textbox', { name: 'Date of birth' }));

    expect(screen.queryByRole('status', { name: 'This patient may already be registered' })).not.toBeInTheDocument();
  });

  it('points out what to fix before sending anything', async () => {
    const api = fakeApi(signedIn());

    const { user } = renderApp('/patients/new');
    await user.click(await screen.findByRole('button', { name: 'Register patient' }));

    expect(await screen.findByText("Enter the patient's name, in letters.")).toBeInTheDocument();
    expect(screen.getByText("Choose the patient's sex.")).toBeInTheDocument();
    expect(screen.getByText('Enter a real date as DD-MM-YYYY.')).toBeInTheDocument();
    expect(screen.getByRole('textbox', { name: 'Full name' })).toHaveFocus();
    expect(screen.getByRole('textbox', { name: 'Full name' })).toBeInvalid();
    expect(api.sentTo(REGISTER)).toHaveLength(0);
  });

  it("doesn't call the field it opened on a mistake before anyone types in it", async () => {
    fakeApi(signedIn());

    const { user } = renderApp('/patients/new');
    const name = await screen.findByRole('textbox', { name: 'Full name' });
    expect(name).toHaveFocus();
    await user.click(screen.getByRole('radio', { name: 'Female' }));

    expect(screen.queryByText("Enter the patient's name, in letters.")).not.toBeInTheDocument();
    await user.type(name, '7');
    await user.tab();
    expect(await screen.findByText("Enter the patient's name, in letters.")).toBeInTheDocument();
  });

  it('refuses a mobile number listed twice', async () => {
    fakeApi({ ...signedIn(), [MATCHES]: json({ items: [] }) });

    const { user } = renderApp('/patients/new');
    await fillIn(user);
    await user.click(screen.getByRole('button', { name: 'Add another number' }));
    await user.type(screen.getByRole('textbox', { name: 'Mobile number 2' }), '09876543210');
    await user.click(screen.getByRole('button', { name: 'Register patient' }));

    expect(await screen.findByText('This number is already listed.')).toBeInTheDocument();
  });

  it('retries with the same idempotency key after a lost response', async () => {
    const api = fakeApi({
      ...signedIn(),
      [MATCHES]: json({ items: [] }),
      [REGISTER]: [unreachable(), json(patient, 201)],
      ...patientRecord(),
    });

    const { user } = renderApp('/patients/new');
    await fillIn(user);
    await user.click(screen.getByRole('button', { name: 'Register patient' }));
    expect(await screen.findByRole('alert')).toHaveTextContent("Can't reach Lab OS.");

    await user.click(screen.getByRole('button', { name: 'Register patient' }));

    expect(await screen.findByText('Patient P00000043 registered.')).toBeInTheDocument();
    const [first, retry] = api.sentTo(REGISTER);
    expect(retry?.headers.get('Idempotency-Key')).toBe(first?.headers.get('Idempotency-Key'));
  });

  it('takes an age instead of a date of birth', async () => {
    const api = fakeApi({
      ...signedIn(),
      [MATCHES]: json({ items: [] }),
      [REGISTER]: json(patient, 201),
      ...patientRecord(),
    });

    const { user } = renderApp('/patients/new');
    await user.type(await screen.findByRole('textbox', { name: 'Full name' }), 'Ravi Kumar');
    await user.click(screen.getByRole('radio', { name: 'Male' }));
    await user.click(screen.getByRole('radio', { name: 'Age' }));
    await user.type(screen.getByRole('textbox', { name: 'Age' }), '8');
    await user.selectOptions(screen.getByRole('combobox', { name: 'In' }), 'months');
    await user.click(screen.getByRole('button', { name: 'Register patient' }));

    await screen.findByText('Patient P00000043 registered.');
    expect(api.sentTo(REGISTER)[0]?.body).toEqual({
      fullName: 'Ravi Kumar',
      sex: 'male',
      birth: { age: { value: 8, unit: 'months' } },
    });
  });

  it('explains what the server refused', async () => {
    fakeApi({
      ...signedIn(),
      [MATCHES]: json({ items: [] }),
      [REGISTER]: problem(422, 'IDENTITY_AADHAAR_NOT_ALLOWED'),
    });

    const { user } = renderApp('/patients/new');
    await fillIn(user);
    await user.click(screen.getByRole('button', { name: 'Register patient' }));

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent("Aadhaar numbers can't be stored.");
    expect(alert).toHaveTextContent('Reference test-request-1');
  });

  it('is refused to staff who may not register patients', async () => {
    fakeApi(signedIn({ ...deskSession, permissions: ['identity.patient.view'] }));

    renderApp('/patients/new');

    expect(await screen.findByRole('alert')).toHaveTextContent("You don't have permission to do this.");
    expect(screen.queryByRole('textbox', { name: 'Full name' })).not.toBeInTheDocument();
  });
});
