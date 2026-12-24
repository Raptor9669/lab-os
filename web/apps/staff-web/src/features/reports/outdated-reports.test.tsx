import { screen, within } from '@testing-library/react';
import { fakeApi, json, problem } from '../../test/fake-api';
import { pathologistSession, readyReport, signedIn } from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const OUTDATED = '/api/v1/reporting/outdated-reports';
const signatory = {
  ...pathologistSession,
  permissions: [...pathologistSession.permissions, 'reporting.report.amend'],
};
const outdated = {
  versionId: '0a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d',
  reportId: readyReport.id,
  visitId: readyReport.visitId,
  visitNumber: readyReport.visitNumber,
  patientName: readyReport.patientName,
  patientNumber: readyReport.patientNumber,
  versionNumber: 1,
  signedAt: '2026-12-14T06:10:00Z',
  reasons: ['patient_details', 'earlier_results'],
  foundAt: '2026-12-15T04:00:00Z',
  version: 2,
};
const keepPath = `POST ${OUTDATED}/${outdated.versionId}/keep`;
const keepName = `Keep as signed: the report of visit ${outdated.visitNumber}`;
const formName = `Keep the report of visit ${outdated.visitNumber} as signed`;

describe('signed reports that no longer say what the records say', () => {
  it('lists each with what changed, opens it to amend, and keeps it as signed with a reason [REQ-REPT-033]', async () => {
    const api = fakeApi({
      ...signedIn(signatory),
      [`GET ${OUTDATED}`]: [json({ items: [outdated] }), json({ items: [] })],
      [keepPath]: new Response(null, { status: 204 }),
    });
    const { user } = renderApp('/');
    await user.click(await screen.findByRole('link', { name: 'Signed reports to check' }));

    expect(await screen.findByText("The patient's name, sex or date of birth was corrected")).toBeInTheDocument();
    expect(
      screen.getByText("It shows earlier results from a record that is no longer this patient's"),
    ).toBeInTheDocument();
    expect(screen.getByRole('link', { name: `Open report of visit ${outdated.visitNumber}` })).toHaveAttribute(
      'href',
      `/reports/${outdated.reportId}`,
    );

    await user.click(screen.getByRole('button', { name: keepName }));
    const form = within(screen.getByRole('form', { name: formName }));
    await user.click(form.getByRole('button', { name: 'Keep as signed' }));
    expect(form.getByText('Say why the report stands as signed.')).toBeInTheDocument();
    expect(api.sentTo(keepPath)).toHaveLength(0);

    await user.type(form.getByRole('textbox', { name: /Why it needs no amendment/ }), ' Spelling only ');
    await user.click(form.getByRole('button', { name: 'Keep as signed' }));

    expect(
      await screen.findByText(`The report of visit ${outdated.visitNumber} stands as signed.`),
    ).toBeInTheDocument();
    expect(await screen.findByText('Every signed report agrees with the records.')).toBeInTheDocument();
    const [sent] = api.sentTo(keepPath);
    expect(sent?.body).toEqual({ reason: 'Spelling only' });
    expect(sent?.headers.get('If-Match')).toBe('"2"');
  });

  it('reads the list again when the records changed meanwhile', async () => {
    const api = fakeApi({
      ...signedIn(signatory),
      [`GET ${OUTDATED}`]: json({ items: [outdated] }),
      [keepPath]: problem(412, 'PLATFORM_STALE_VERSION'),
    });
    const { user } = renderApp('/outdated-reports');
    await user.click(await screen.findByRole('button', { name: keepName }));
    await user.type(screen.getByRole('textbox', { name: /Why it needs no amendment/ }), 'Spelling only');
    await user.click(screen.getByRole('button', { name: 'Keep as signed' }));

    expect(await screen.findByRole('alert')).toBeInTheDocument();
    expect(api.sentTo(`GET ${OUTDATED}`).length).toBeGreaterThan(1);
  });

  it("isn't open to staff who don't amend reports", async () => {
    fakeApi(signedIn(pathologistSession));
    renderApp('/outdated-reports');

    expect(await screen.findByText("You don't have permission to do this. Ask your lab admin.")).toBeInTheDocument();
  });
});
