import { screen, within } from '@testing-library/react';
import { fakeApi, json, problem } from '../../test/fake-api';
import { patient, patientRecord, signedIn } from '../../test/fixtures';
import { renderApp } from '../../test/render-app';
import { isAbhaAddress, isAbhaNumber } from './registration-form';

const PATH = `PUT /api/v1/identity/patients/${patient.id}/abha`;
// Invented: no ABHA number or address of anyone's.
const NUMBER = '12345678901234';

describe("a patient's ABHA", () => {
  it('[REQ-IDEN-016] adds the number and address, and says when another patient has them', async () => {
    const api = fakeApi({
      ...signedIn(),
      ...patientRecord(),
      [PATH]: [
        problem(422, 'IDENTITY_ABHA_TAKEN'),
        json({ ...patient, abhaNumber: NUMBER, abhaAddress: 'invented.patient@abdm', version: 2 }),
      ],
    });
    const { user } = renderApp(`/patients/${patient.id}`);

    await user.click(await screen.findByRole('button', { name: 'Add ABHA' }));
    const form = screen.getByRole('form', { name: 'ABHA number and address' });
    const number = within(form).getByRole('textbox', { name: /ABHA number/ });
    await user.type(number, '1234 5678 9012');
    await user.click(within(form).getByRole('button', { name: 'Save the ABHA' }));
    expect(within(form).getByText('An ABHA number has 14 digits.')).toBeVisible();
    expect(api.sentTo(PATH)).toHaveLength(0);

    await user.clear(number);
    await user.type(number, '12-3456-7890-1234');
    await user.type(within(form).getByRole('textbox', { name: /ABHA address/ }), 'invented.patient@abdm');
    await user.click(within(form).getByRole('button', { name: 'Save the ABHA' }));
    expect(await within(form).findByText(/Another patient has this ABHA/)).toBeVisible();
    await user.click(within(form).getByRole('button', { name: 'Save the ABHA' }));

    expect(await screen.findByText('The ABHA is saved.')).toBeVisible();
    expect(screen.getByText('12-3456-7890-1234')).toBeVisible();
    expect(screen.getByText('invented.patient@abdm')).toBeVisible();
    expect(api.sentTo(PATH)[1]?.body).toEqual({
      abhaNumber: '12-3456-7890-1234',
      abhaAddress: 'invented.patient@abdm',
    });
  });

  it('[REQ-IDEN-016] reads a number with or without separators, and an address in any letter case', () => {
    expect(['12345678901234', '12-3456-7890-1234', ' 12 3456 7890 1234 '].every(isAbhaNumber)).toBe(true);
    expect(['123456789012', '1234567890123a', ''].some(isAbhaNumber)).toBe(false);
    expect(['name@abdm', 'Name.2@ABDM'].every(isAbhaAddress)).toBe(true);
    expect(['name', '@abdm', '.name@abdm', 'name@abdm.in'].some(isAbhaAddress)).toBe(false);
  });
});
