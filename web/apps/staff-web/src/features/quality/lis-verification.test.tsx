import { screen, within } from '@testing-library/react';
import { fakeApi, json, problem } from '../../test/fake-api';
import {
  adminSession,
  LIS_VERIFICATIONS_PATH,
  lisVerificationOf,
  lisVerificationValueOf,
  mainSite,
  pathologistSession,
  signedIn,
  technologistSession,
} from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;
const RUN = lisVerificationOf();
const SITE = { id: mainSite.id, name: mainSite.name };
const DETAILS = `GET ${LIS_VERIFICATIONS_PATH}/${RUN.id}`;
const REVIEW = `PUT ${LIS_VERIFICATIONS_PATH}/${RUN.id}/review`;

function today(): string {
  const parts = new Intl.DateTimeFormat('en-GB', { timeZone: 'Asia/Kolkata' }).formatToParts(new Date());
  const part = (type: Intl.DateTimeFormatPartTypes) => parts.find((each) => each.type === type)?.value ?? '';
  return `${part('day')}-${part('month')}-${part('year')}`;
}

describe('the LIS verification page', () => {
  it('runs a verification of the six months to today, once, and opens it [REQ-QUAL-009]', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${LIS_VERIFICATIONS_PATH}`]: json({ items: [], sites: [{ site: SITE }] }),
      [`POST ${LIS_VERIFICATIONS_PATH}`]: json({ verification: RUN, values: [lisVerificationValueOf()] }, 201),
    });
    const { user } = renderApp('/');

    await user.click(await screen.findByRole('link', { name: 'LIS verification' }));
    expect(await screen.findByText(/^Demo Diagnostics, Main Road: no verification has passed yet/)).toBeInTheDocument();
    const form = within(screen.getByRole('form', { name: 'Run a verification' }));
    expect(form.getByLabelText(/^Until/)).toHaveValue(today());
    await user.clear(form.getByLabelText(/^Until/));
    await user.type(form.getByLabelText(/^Until/), '01-01-2020');
    await user.click(form.getByRole('button', { name: 'Run the verification' }));
    expect(form.getByText("Until can't be before from.")).toBeInTheDocument();
    expect(api.sentTo(`POST ${LIS_VERIFICATIONS_PATH}`)).toHaveLength(0);

    await user.clear(form.getByLabelText(/^From/));
    await user.type(form.getByLabelText(/^From/), '01-06-2026');
    await user.clear(form.getByLabelText(/^Until/));
    await user.type(form.getByLabelText(/^Until/), '01-12-2026');
    await user.click(form.getByRole('button', { name: 'Run the verification' }));

    expect(
      await screen.findByRole('heading', { name: `${mainSite.name}, 18-06-2026 to 18-12-2026` }),
    ).toBeInTheDocument();
    const [sent] = api.sentTo(`POST ${LIS_VERIFICATIONS_PATH}`);
    expect(sent?.body).toEqual({ siteId: mainSite.id, from: '2026-06-01', until: '2026-12-01' });
    expect(sent?.headers.get('Idempotency-Key')).toMatch(UUID);
    expect(screen.getByText(/^Fewer than 10 test types could be compared/)).toBeInTheDocument();
  });

  it('shows each value side by side, the analyzer, the stored and the printed', async () => {
    fakeApi({
      ...signedIn(pathologistSession),
      [DETAILS]: json({
        verification: lisVerificationOf({ outcome: 'failed', mismatched: 1 }),
        values: [
          lisVerificationValueOf({ printedValue: '9.9', outcome: 'mismatch' }),
          lisVerificationValueOf({
            parameterName: 'Total leucocyte count',
            reportVersion: undefined,
            signedAt: undefined,
            printedValue: undefined,
            printedUnit: undefined,
            outcome: 'not-printed',
          }),
        ],
      }),
    });
    renderApp(`/lis-verification/${RUN.id}`);

    const row = within(await screen.findByRole('row', { name: /^Complete blood count CBC 2612160001 Haemoglobin/ }));
    expect(row.getByText('9.9 g/dL')).toBeInTheDocument();
    expect(row.getByText('Version 1')).toBeInTheDocument();
    expect(row.getByText('Mismatch')).toBeInTheDocument();
    expect(
      within(screen.getByRole('row', { name: /Total leucocyte count/ })).getByText('Not printed'),
    ).toBeInTheDocument();
    // A signatory sees it, but reviewing is for the quality manager and the lab admin.
    expect(screen.queryByRole('form', { name: 'Review' })).not.toBeInTheDocument();
    expect(screen.getByText('Not reviewed yet')).toBeInTheDocument();
  });

  it('reviews a failed verification only with a note of what was found and done [REQ-QUAL-010]', async () => {
    const failed = lisVerificationOf({ outcome: 'failed', mismatched: 1 });
    const reviewed = {
      ...failed,
      reviewedAt: '2026-12-18T06:00:00Z',
      reviewNote: 'Rounding rule corrected.',
      version: 2,
    };
    const api = fakeApi({
      ...signedIn(adminSession),
      [DETAILS]: json({ verification: failed, values: [] }),
      [REVIEW]: json({ verification: reviewed, values: [] }),
      [`GET ${LIS_VERIFICATIONS_PATH}`]: json({ items: [reviewed], sites: [{ site: SITE }] }),
    });
    const { user } = renderApp(`/lis-verification/${RUN.id}`);

    const form = within(await screen.findByRole('form', { name: 'Review' }));
    await user.click(form.getByRole('button', { name: 'Record the review' }));
    expect(form.getByText('Record what was found and done.')).toBeInTheDocument();
    expect(api.sentTo(REVIEW)).toHaveLength(0);
    await user.type(form.getByLabelText(/^Note/), 'Rounding rule corrected.');
    await user.click(form.getByRole('button', { name: 'Record the review' }));

    expect(await screen.findByText('Reviewed 18-12-2026 11:30 AM: Rounding rule corrected.')).toBeInTheDocument();
    const [sent] = api.sentTo(REVIEW);
    expect(sent?.body).toEqual({ note: 'Rounding rule corrected.' });
    expect(sent?.headers.get('If-Match')).toBe('"1"');
  });

  it('says when the next verification is due, and when it is overdue', async () => {
    fakeApi({
      ...signedIn(pathologistSession),
      [`GET ${LIS_VERIFICATIONS_PATH}`]: json({
        items: [
          lisVerificationOf({ outcome: 'passed', testTypes: 12, reviewedAt: '2026-01-10T05:00:00Z', version: 2 }),
        ],
        sites: [{ site: SITE, lastPassed: '2026-01-10', nextDue: '2026-07-10' }],
      }),
    });
    renderApp('/lis-verification');

    expect(
      await screen.findByText(
        `${mainSite.name}: last passed 10-01-2026; the next was due by 10-07-2026 and is overdue.`,
      ),
    ).toBeInTheDocument();
    expect(screen.getByRole('link', { name: '18-12-2026 10:30 AM' })).toBeInTheDocument();
    expect(screen.getByText('12 of 10')).toBeInTheDocument();
    expect(screen.queryByRole('form', { name: 'Run a verification' })).not.toBeInTheDocument();
  });

  it('names the problem when the verification was already reviewed', async () => {
    fakeApi({
      ...signedIn(adminSession),
      [DETAILS]: json({ verification: RUN, values: [] }),
      [REVIEW]: problem(409, 'QUALITY_VERIFICATION_REVIEWED'),
    });
    const { user } = renderApp(`/lis-verification/${RUN.id}`);

    const form = within(await screen.findByRole('form', { name: 'Review' }));
    await user.click(form.getByRole('button', { name: 'Record the review' }));

    expect(await form.findByText('The LIS verification is already reviewed.')).toBeInTheDocument();
  });

  it("isn't in the bench's navigation", async () => {
    fakeApi({ ...signedIn(technologistSession) });
    renderApp('/');

    expect(await screen.findByRole('link', { name: 'QC' })).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'LIS verification' })).not.toBeInTheDocument();
  });
});
