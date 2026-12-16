import { screen, within } from '@testing-library/react';
import { fakeApi, json } from '../../test/fake-api';
import {
  adminSession,
  deskSession,
  draftReport,
  mainSite,
  pathologistSession,
  readyReport,
  REPORTS_PATH,
  reportSummaryOf,
  signedIn,
} from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const DRAFT = `${REPORTS_PATH}/${draftReport.id}`;

describe('the report queue', () => {
  it("is in the signatory's navigation, with the reports ready, and the drafts on asking", async () => {
    const api = fakeApi({
      ...signedIn(pathologistSession),
      [`GET ${REPORTS_PATH}`]: (request) =>
        json({
          items: [
            request.query.get('status') === 'draft' ? reportSummaryOf(draftReport) : reportSummaryOf(readyReport),
          ],
        }),
    });
    const { user } = renderApp('/');

    await user.click(await screen.findByRole('link', { name: 'Reports' }));

    expect(
      await screen.findByRole('row', {
        name: /^Asha Verma P00000043 MAIN-261214-0001 2 of 2 validated 1 flagged Ready /,
      }),
    ).toBeInTheDocument();
    expect(api.sentTo(`GET ${REPORTS_PATH}`)[0]?.query.get('status')).toBe('ready');

    await user.click(screen.getByRole('radio', { name: 'Drafts' }));
    expect(
      await screen.findByRole('row', { name: /^Asha Verma .* 1 of 2 validated 1 flagged Draft / }),
    ).toBeInTheDocument();
    expect(api.sentTo(`GET ${REPORTS_PATH}`).at(-1)?.query.get('status')).toBe('draft');
  });

  it("isn't open to the front desk", async () => {
    fakeApi(signedIn(deskSession));
    renderApp('/reports');

    expect(await screen.findByText(/permission/i)).toBeInTheDocument();
    expect(
      within(screen.getByRole('navigation', { name: 'Main' })).queryByRole('link', { name: 'Reports' }),
    ).toBeNull();
  });
});

describe('a report', () => {
  it('shows each validated test with its values, the tests still at the bench, and what the site lacks', async () => {
    fakeApi({ ...signedIn(pathologistSession), [`GET ${DRAFT}`]: json(draftReport) });
    renderApp(`/reports/${draftReport.id}`);

    expect(await screen.findByRole('heading', { name: 'Report for Asha Verma' })).toBeInTheDocument();
    expect(screen.getByText('F / 36 y')).toBeInTheDocument();
    const cbc = screen.getByRole('region', { name: 'Complete blood count CBC' });
    expect(within(cbc).getByText('Validated')).toBeInTheDocument();
    expect(within(cbc).getByText('Method: Fixture method')).toBeInTheDocument();
    expect(within(cbc).getByRole('row', { name: 'Haemoglobin 9.0 Low g/dL 12.0–15.5' })).toBeInTheDocument();
    expect(within(cbc).getByRole('row', { name: 'Total leucocyte count 7.50 10*3/uL 4.00–11.00' })).toBeInTheDocument();
    const abo = screen.getByRole('region', { name: 'ABO blood group ABO' });
    expect(within(abo).getByText('Not yet validated')).toBeInTheDocument();
    expect(within(abo).queryByRole('table')).toBeNull();

    expect(screen.getByText('The report lacks details the site must print')).toBeInTheDocument();
    expect(screen.getByText("The site's address")).toBeInTheDocument();
    expect(screen.getByText('Ask the lab admin to add them under Sites.')).toBeInTheDocument();

    const preview = screen.getByRole('link', { name: 'Preview the PDF' });
    expect(preview).toHaveAttribute('href', `${DRAFT}/preview`);
    expect(preview).toHaveAttribute('target', '_blank');
  });

  it('leads the lab admin to the site, to give what the report lacks', async () => {
    fakeApi({ ...signedIn(adminSession), [`GET ${DRAFT}`]: json(draftReport) });
    renderApp(`/reports/${draftReport.id}`);

    expect(await screen.findByRole('link', { name: "Add them on the site's page" })).toHaveAttribute(
      'href',
      `/sites/${mainSite.id}`,
    );
  });

  it('says nothing is missing once the site has given everything', async () => {
    fakeApi({
      ...signedIn(pathologistSession),
      [`GET ${REPORTS_PATH}/${readyReport.id}`]: json({ ...readyReport, missing: [] }),
    });
    renderApp(`/reports/${readyReport.id}`);

    const abo = await screen.findByRole('region', { name: 'ABO blood group ABO' });
    expect(within(abo).getByRole('row', { name: 'Blood group B' })).toBeInTheDocument();
    expect(screen.queryByText(/lacks details/)).toBeNull();
  });
});
