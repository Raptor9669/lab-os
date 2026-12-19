import type { HistoryImport } from '@labos/api-client/results';
import { screen, within } from '@testing-library/react';
import { fakeApi, json, problem } from '../../test/fake-api';
import { adminSession, signedIn, technologistSession } from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const IMPORTS = '/api/v1/results/history-imports';
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;
const CSV =
  'lab_reference,source_reference,collected_at,test_code,parameter_code,value,unit\nOLD-1,ACC-1,2026-06-02 09:15,CBC,HB,11.2,g/dL\n';

/** An invented import of earlier results. */
const lastWeek: HistoryImport = {
  id: 'c1d2e3f4-a5b6-4c7d-8e9f-0a1b2c3d4e5f',
  rows: 1200,
  added: 1200,
  known: 0,
  importedAt: '2026-12-12T05:30:00Z',
  importedBy: 'Admin Tester',
};

function earlierResults(text = CSV): File {
  return new File([text], 'earlier-results.csv', { type: 'text/csv' });
}

describe("importing the lab's earlier results", () => {
  it("is the lab admin's, lists the imports, and says what an import added", async () => {
    const today = { ...lastWeek, id: 'd2e3f4a5-b6c7-4d8e-9f0a-1b2c3d4e5f60', rows: 3, added: 1, known: 2 };
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${IMPORTS}`]: [json({ items: [lastWeek] }), json({ items: [today, lastWeek] })],
      [`POST ${IMPORTS}`]: json({ ...today, importedBy: undefined }),
    });

    const { user } = renderApp('/');
    await user.click(await screen.findByRole('link', { name: 'Earlier results' }));
    expect(await screen.findByRole('heading', { level: 1, name: 'Import earlier results' })).toBeInTheDocument();
    expect(
      await screen.findByRole('row', { name: '12-12-2026 11:00 AM Admin Tester 1200 1200 0' }),
    ).toBeInTheDocument();
    expect(screen.getByText(/Required\. When the sample was collected/)).toBeInTheDocument();
    await user.upload(screen.getByLabelText('Earlier results (CSV)'), earlierResults());
    await user.click(screen.getByRole('button', { name: 'Import' }));

    expect(await screen.findByText('1 value added.')).toBeInTheDocument();
    expect(screen.getByText('2 values were imported already, and are left as they are.')).toBeInTheDocument();
    expect(await screen.findAllByRole('row')).toHaveLength(3);
    const [sent] = api.sentTo(`POST ${IMPORTS}`);
    expect(sent?.body).toEqual({ csv: CSV });
    expect(sent?.headers.get('Idempotency-Key')).toMatch(UUID);
  });

  it('imports nothing from a file with invalid rows, and names each row and column to fix', async () => {
    fakeApi({
      ...signedIn(adminSession),
      [`GET ${IMPORTS}`]: json({ items: [] }),
      [`POST ${IMPORTS}`]: problem(400, 'RESULTS_HISTORY_IMPORT_INVALID', [
        { field: 'rows[2].lab_reference', code: 'Unknown' },
        { field: 'rows[3].unit', code: 'Unit' },
        { field: 'rows[4].value', code: 'NotInList' },
        { field: 'rows[5].source_reference', code: 'Duplicate' },
        { field: 'parameter_code', code: 'Required' },
      ]),
    });

    const { user } = renderApp('/earlier-results');
    expect(await screen.findByText('No earlier results have been imported.')).toBeInTheDocument();
    await user.upload(screen.getByLabelText('Earlier results (CSV)'), earlierResults());
    await user.click(screen.getByRole('button', { name: 'Import' }));

    const problems = within(await screen.findByRole('main'));
    expect(
      problems.getByText("Some rows of the earlier results can't be imported, so nothing was."),
    ).toBeInTheDocument();
    expect(problems.getByText('Row 2: Lab OS has no such lab_reference.')).toBeInTheDocument();
    expect(problems.getByText("Row 3: unit doesn't fit the parameter's unit.")).toBeInTheDocument();
    expect(problems.getByText("Row 4: value isn't one of the parameter's answers.")).toBeInTheDocument();
    expect(
      problems.getByText('Row 5: this source_reference, test and parameter are in an earlier row.'),
    ).toBeInTheDocument();
    expect(problems.getByText('The header row needs a column named parameter_code.')).toBeInTheDocument();
  });

  it('is not for the bench', async () => {
    fakeApi(signedIn(technologistSession));

    renderApp('/earlier-results');

    expect(await screen.findByText("You don't have permission to do this. Ask your lab admin.")).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Earlier results' })).not.toBeInTheDocument();
  });
});
