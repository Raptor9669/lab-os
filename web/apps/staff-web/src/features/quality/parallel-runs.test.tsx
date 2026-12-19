import { screen, within } from '@testing-library/react';
import { fakeApi, json, problem } from '../../test/fake-api';
import {
  adminSession,
  PARALLEL_RUNS_PATH,
  parallelRunDifferenceOf,
  parallelRunOf,
  pathologistSession,
  signedIn,
  technologistSession,
} from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;
const RUN = parallelRunOf();
const DIFFERENCE = parallelRunDifferenceOf();
const DETAILS = `GET ${PARALLEL_RUNS_PATH}/${RUN.id}`;
const EXPLAIN = `PUT ${PARALLEL_RUNS_PATH}/${RUN.id}/differences/${DIFFERENCE.id}/explanation`;
const CSV = 'sample_id,test_code,parameter_code,value\n2612160001,CBC,HB,9.9\n';

function oldResults(text = CSV): File {
  return new File([text], 'old-lis.csv', { type: 'text/csv' });
}

describe('the parallel-run page', () => {
  it('compares the old LIS export once and opens the comparison [REQ-QUAL-011]', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${PARALLEL_RUNS_PATH}`]: json({ items: [] }),
      [`POST ${PARALLEL_RUNS_PATH}`]: json(RUN, 201),
      [DETAILS]: json({ run: RUN, differences: [DIFFERENCE], more: false }),
    });
    const { user } = renderApp('/');

    await user.click(await screen.findByRole('link', { name: 'Parallel run' }));
    expect(await screen.findByText('No comparisons yet.')).toBeInTheDocument();
    await user.upload(screen.getByLabelText("The old LIS's results (CSV)"), oldResults());
    await user.click(screen.getByRole('button', { name: 'Compare' }));

    expect(await screen.findByRole('heading', { name: 'Comparison of 16-12-2026 10:30 AM' })).toBeInTheDocument();
    expect(screen.getByText('Rows: 3 · Samples: 2 · Matched: 1 · Differences: 2')).toBeInTheDocument();
    expect(screen.getByText('2 to explain')).toBeInTheDocument();
    const [sent] = api.sentTo(`POST ${PARALLEL_RUNS_PATH}`);
    expect(sent?.body).toEqual({ csv: CSV });
    expect(sent?.headers.get('Idempotency-Key')).toMatch(UUID);
    const row = within(screen.getByRole('row', { name: /2612160001/ }));
    expect(row.getByText('Value')).toBeInTheDocument();
    expect(row.getByText('9.9')).toBeInTheDocument();
    expect(row.getByText('9.8')).toBeInTheDocument();
  });

  it('names each row the server refused', async () => {
    fakeApi({
      ...signedIn(adminSession),
      [`GET ${PARALLEL_RUNS_PATH}`]: json({ items: [parallelRunOf({ unexplained: 0 })] }),
      [`POST ${PARALLEL_RUNS_PATH}`]: problem(400, 'QUALITY_PARALLEL_RUN_INVALID', [
        { field: 'rows[2].sample_id', code: 'Format' },
        { field: 'rows[3].parameter_code', code: 'Duplicate' },
      ]),
    });
    const { user } = renderApp('/parallel-runs');

    expect(await screen.findByText('All explained')).toBeInTheDocument();
    await user.upload(screen.getByLabelText("The old LIS's results (CSV)"), oldResults());
    await user.click(screen.getByRole('button', { name: 'Compare' }));

    expect(await screen.findByText("Row 2: sample_id isn't in the expected form.")).toBeInTheDocument();
    expect(screen.getByText('Row 3: this sample, test and parameter are on an earlier row.')).toBeInTheDocument();
  });

  it('lets a signatory explain a difference once, but not compare [REQ-QUAL-012]', async () => {
    let explained = false;
    const api = fakeApi({
      ...signedIn(pathologistSession),
      [`GET ${PARALLEL_RUNS_PATH}`]: json({ items: [RUN] }),
      [DETAILS]: () =>
        explained
          ? json({ run: { ...RUN, unexplained: 0 }, differences: [], more: false })
          : json({ run: RUN, differences: [DIFFERENCE], more: true }),
      [EXPLAIN]: () => {
        explained = true;
        return json({ ...DIFFERENCE, explanation: 'Rounding', explainedAt: '2026-12-16T06:00:00Z' });
      },
    });
    const { user } = renderApp('/parallel-runs');

    await user.click(await screen.findByRole('link', { name: '16-12-2026 10:30 AM' }));
    expect(screen.queryByRole('button', { name: 'Compare' })).not.toBeInTheDocument();
    expect(await screen.findByText('More differences follow; explain these to see them.')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Explain 2612160001 CBC HB' }));
    expect(screen.getByText('Say why they differ.')).toBeInTheDocument();
    expect(api.sentTo(EXPLAIN)).toHaveLength(0);

    await user.type(screen.getByLabelText('Explanation of 2612160001 CBC HB'), ' Rounding ');
    await user.click(screen.getByRole('button', { name: 'Explain 2612160001 CBC HB' }));
    // The last one explained, the list empties and says so, under the confirmation.
    expect(await screen.findByText('No differences to show.')).toBeInTheDocument();
    expect(screen.getByText('The difference is explained.')).toBeInTheDocument();
    expect(screen.getByText('All explained')).toBeInTheDocument();
    expect(api.sentTo(EXPLAIN)[0]?.body).toEqual({ explanation: 'Rounding' });
  });

  it("isn't open to a technologist", async () => {
    fakeApi({ ...signedIn(technologistSession) });
    renderApp('/');

    expect(await screen.findByRole('link', { name: 'QC' })).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Parallel run' })).not.toBeInTheDocument();
  });
});
