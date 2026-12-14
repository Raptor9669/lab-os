import { screen } from '@testing-library/react';
import { fakeApi, json, problem } from '../../test/fake-api';
import { adminSession, complyEntitlements, deskSession, signedIn } from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const IMPORT = 'POST /api/v1/identity/patient-imports';
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;
const CSV = 'lab_reference,full_name,sex,age_years\nLAB-1,Asha Verma,F,36\n';

function patientList(text = CSV): File {
  return new File([text], 'patients.csv', { type: 'text/csv' });
}

describe("importing patients from the lab's LIS", () => {
  it("is the lab admin's, from the patients screen, and says what it added", async () => {
    const api = fakeApi({
      ...signedIn(adminSession, complyEntitlements),
      [IMPORT]: json({ added: 1, known: 2 }),
    });

    const { user } = renderApp('/patients');
    await user.click(await screen.findByRole('link', { name: 'Import patients' }));
    expect(await screen.findByRole('heading', { level: 1, name: 'Import patients from your LIS' })).toBeInTheDocument();
    expect(screen.getByText("Required. The patient's ID in your LIS.")).toBeInTheDocument();
    await user.upload(screen.getByLabelText('Patient list (CSV)'), patientList());
    await user.click(screen.getByRole('button', { name: 'Import' }));

    expect(await screen.findByText('1 patient added.')).toBeInTheDocument();
    expect(screen.getByText('2 patients were in Lab OS already, and are left as they are.')).toBeInTheDocument();
    const [sent] = api.sentTo(IMPORT);
    expect(sent?.body).toEqual({ csv: CSV });
    expect(sent?.headers.get('Idempotency-Key')).toMatch(UUID);
  });

  it('imports nothing from a file with invalid rows, and names each row and column to fix', async () => {
    fakeApi({
      ...signedIn(adminSession, complyEntitlements),
      [IMPORT]: problem(400, 'IDENTITY_PATIENT_IMPORT_INVALID', [
        { field: 'rows[3].sex', code: 'Format' },
        { field: 'rows[4].birth', code: 'OneOf' },
        { field: 'rows[5].lab_reference', code: 'Duplicate' },
        { field: 'mobile', code: 'Required' },
      ]),
    });

    const { user } = renderApp('/patients/import');
    await user.upload(await screen.findByLabelText('Patient list (CSV)'), patientList());
    await user.click(screen.getByRole('button', { name: 'Import' }));

    expect(
      await screen.findByText('Some rows of the patient list are invalid, so nothing was imported.'),
    ).toBeInTheDocument();
    expect(screen.getByText('Nothing was imported. Fix these and import the file again:')).toBeInTheDocument();
    expect(screen.getByText('Row 3: check sex.')).toBeInTheDocument();
    expect(screen.getByText('Row 4: give only one of date_of_birth, birth_year and age_years.')).toBeInTheDocument();
    expect(screen.getByText('Row 5: this lab_reference is in an earlier row.')).toBeInTheDocument();
    expect(screen.getByText('The header row needs a column named mobile.')).toBeInTheDocument();
  });

  it('keeps a file too large for the server', async () => {
    const api = fakeApi(signedIn(adminSession, complyEntitlements));

    const { user } = renderApp('/patients/import');
    await user.upload(await screen.findByLabelText('Patient list (CSV)'), patientList('x'.repeat(5_000_001)));

    expect(screen.getByText('The file is too large. Keep it under 5 MB, or import it in parts.')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Import' })).toBeDisabled();
    expect(api.sentTo(IMPORT)).toEqual([]);
  });

  it('is not for the desk', async () => {
    fakeApi(signedIn(deskSession, complyEntitlements));

    renderApp('/patients/import');

    expect(await screen.findByText("You don't have permission to do this. Ask your lab admin.")).toBeInTheDocument();
  });
});
