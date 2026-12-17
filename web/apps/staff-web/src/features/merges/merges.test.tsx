import type { Patient, PatientMerge } from '@labos/api-client/identity';
import { screen, within } from '@testing-library/react';
import { fakeApi, json, problem } from '../../test/fake-api';
import { adminSession, deskSession, patient, patientRecord, signedIn, summaryOf } from '../../test/fixtures';
import { renderApp } from '../../test/render-app';
import { reasonProblem } from './merge-reason';

const MERGES = '/api/v1/identity/patient-merges';
const duplicate: Patient = {
  ...patient,
  id: '0b4f6c1e-3a52-4d8e-9a77-2f1d5c8e6b91',
  patientNumber: 'P00000051',
  fullName: 'Asha Varma',
  registeredAt: '2026-12-15T09:10:00Z',
};
const merge: PatientMerge = {
  id: '7e8f9a0b-1c2d-4e3f-8a4b-5c6d7e8f9a01',
  kept: { patientId: patient.id, patientNumber: patient.patientNumber, fullName: patient.fullName },
  merged: { patientId: duplicate.id, patientNumber: duplicate.patientNumber, fullName: duplicate.fullName },
  reason: 'Same mobile and birth date',
  mergedAt: '2026-12-16T05:00:00Z',
  mergedByName: 'Admin Tester',
};

describe('merging a duplicate record', () => {
  it('finds the duplicate, shows the two side by side, and merges it in with a reason', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      ...patientRecord(),
      [`GET /api/v1/identity/patients/${duplicate.id}`]: json(duplicate),
      'POST /api/v1/identity/patient-searches': json({ items: [summaryOf(patient), summaryOf(duplicate)] }),
      [`POST ${MERGES}`]: json(merge, 201),
    });
    const { user } = renderApp(`/patients/${patient.id}`);

    await user.click(await screen.findByRole('link', { name: 'Merge a duplicate into this record' }));
    await user.type(await screen.findByLabelText('Name, mobile number or patient ID'), 'asha{Enter}');
    expect(await screen.findByRole('button', { name: /P00000051 Asha Varma/ })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /P00000043/ })).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: /P00000051 Asha Varma/ }));

    const compared = within(await screen.findByRole('table'));
    expect(compared.getByRole('row', { name: /Patient ID P00000043 P00000051/ })).toBeInTheDocument();
    const confirm = screen.getByRole('button', { name: 'Merge P00000051 into P00000043' });
    await user.click(confirm);
    expect(screen.getByLabelText('Why they are one person')).toHaveAccessibleDescription(/Give the reason\./);
    expect(api.sentTo(`POST ${MERGES}`)).toEqual([]);

    await user.type(screen.getByLabelText('Why they are one person'), '  Same mobile and birth date ');
    await user.click(confirm);
    expect(await screen.findByText(/P00000051 is merged into this record/)).toBeInTheDocument();
    const [sent] = api.sentTo(`POST ${MERGES}`);
    expect(sent?.body).toEqual({
      keptPatientId: patient.id,
      mergedPatientId: duplicate.id,
      reason: 'Same mobile and birth date',
    });
    expect(sent?.headers.get('Idempotency-Key')).toMatch(/^[0-9a-f-]{36}$/);
  });

  it('says why the server would not merge them', async () => {
    fakeApi({
      ...signedIn(adminSession),
      ...patientRecord(),
      [`GET /api/v1/identity/patients/${duplicate.id}`]: json(duplicate),
      'POST /api/v1/identity/patient-searches': json({ items: [summaryOf(duplicate)] }),
      [`POST ${MERGES}`]: problem(400, 'IDENTITY_MERGE_INVALID', [{ field: 'mergedPatientId', code: 'HasMerges' }]),
    });
    const { user } = renderApp(`/patients/${patient.id}/merge`);
    await user.type(await screen.findByLabelText('Name, mobile number or patient ID'), 'asha{Enter}');
    await user.click(await screen.findByRole('button', { name: /P00000051/ }));
    await user.type(await screen.findByLabelText('Why they are one person'), 'Same person');
    await user.click(screen.getByRole('button', { name: 'Merge P00000051 into P00000043' }));
    expect(await screen.findByText(/Undo those merges first/)).toBeInTheDocument();
  });

  it('is the lab admin’s alone', async () => {
    fakeApi({ ...signedIn(deskSession), ...patientRecord() });
    renderApp(`/patients/${patient.id}`);
    expect(await screen.findByRole('heading', { level: 1, name: patient.fullName })).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Merge a duplicate into this record' })).not.toBeInTheDocument();
  });
});

describe('merged records', () => {
  it('sends a merged record to the one kept, with no new visit or advance on it', async () => {
    fakeApi({
      ...signedIn(deskSession),
      ...patientRecord({
        ...duplicate,
        mergedInto: {
          mergeId: merge.id,
          patientId: patient.id,
          patientNumber: patient.patientNumber,
          fullName: patient.fullName,
          mergedAt: merge.mergedAt,
        },
      }),
    });
    renderApp(`/patients/${duplicate.id}`);

    expect(
      await screen.findByText(/This record was merged into another one on 16-12-2026 10:30 AM/),
    ).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Open P00000043 Asha Verma' })).toHaveAttribute(
      'href',
      `/patients/${patient.id}`,
    );
    expect(await screen.findByRole('region', { name: 'Visits' })).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'New visit' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Take an advance' })).not.toBeInTheDocument();
  });

  it('lists the records merged in, and the lab admin undoes one with a reason', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      ...patientRecord(),
      [`GET /api/v1/identity/patients/${patient.id}/merges`]: [
        json({ items: [merge] }),
        json({
          items: [
            { ...merge, undoneAt: '2026-12-16T06:00:00Z', undoneByName: 'Admin Tester', undoReason: 'Two people' },
          ],
        }),
      ],
      [`POST ${MERGES}/${merge.id}/undo`]: json({
        ...merge,
        undoneAt: '2026-12-16T06:00:00Z',
        undoneByName: 'Admin Tester',
        undoReason: 'Two people',
      }),
    });
    const { user } = renderApp(`/patients/${patient.id}`);

    const merges = within(await screen.findByRole('region', { name: 'Records merged into this one' }));
    expect(merges.getByRole('link', { name: 'P00000051' })).toHaveAttribute('href', `/patients/${duplicate.id}`);
    expect(
      merges.getByText(/Merged 16-12-2026 10:30 AM by Admin Tester · Same mobile and birth date/),
    ).toBeInTheDocument();
    await user.click(merges.getByRole('button', { name: 'Undo merge' }));
    const undo = within(merges.getByRole('form', { name: 'Undo the merge of P00000051' }));
    await user.click(undo.getByRole('button', { name: 'Undo merge' }));
    expect(api.sentTo(`POST ${MERGES}/${merge.id}/undo`)).toEqual([]);
    await user.type(undo.getByLabelText('Why the merge is undone'), 'Two people');
    await user.click(undo.getByRole('button', { name: 'Undo merge' }));

    expect(await merges.findByText('Undone 16-12-2026 11:30 AM by Admin Tester: Two people')).toBeInTheDocument();
    expect(api.sentTo(`POST ${MERGES}/${merge.id}/undo`)[0]?.body).toEqual({ reason: 'Two people' });
  });
});

describe("a merge's reason", () => {
  it.each([
    ['', 'Required'],
    ['   ', 'Required'],
    ['x'.repeat(501), 'Size'],
    ['Same person', undefined],
  ])('%j is %s', (entered, problem) => {
    expect(reasonProblem(entered)).toBe(problem);
  });
});
