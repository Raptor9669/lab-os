import { screen, within } from '@testing-library/react';
import { lastDays } from '../../app/period-form';
import { fakeApi, json, problem } from '../../test/fake-api';
import {
  adminSession,
  collectionCentre,
  deskSession,
  mainSite,
  MIS_PATH,
  misOf,
  signedIn,
  SITES_PATH,
  TAT_BOARD_PATH,
  tatBoardOf,
  technologistSession,
} from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const SITES = { [`GET ${SITES_PATH}`]: json({ items: [mainSite] }) };

function section(name: string) {
  return within(screen.getByRole('region', { name }));
}

describe('the TAT board', () => {
  it('lists the tests not yet signed, the late ones first, with the time each has left [REQ-ANLY-001]', async () => {
    const api = fakeApi({ ...signedIn(technologistSession), ...SITES, [`GET ${TAT_BOARD_PATH}`]: json(tatBoardOf()) });
    const { user } = renderApp('/');

    await user.click(await screen.findByRole('link', { name: 'TAT board' }));

    expect(
      await screen.findByText('2 tests not yet signed, 1 past due. Read at 18-12-2026 11:30 AM.'),
    ).toBeInTheDocument();
    const late = within(screen.getByRole('row', { name: /^2612180002 / }));
    const inTime = within(screen.getByRole('row', { name: /^2612180001 / }));
    expect(late.getByText('2612180002')).toBeInTheDocument();
    expect(late.getByText('Urgent')).toBeInTheDocument();
    expect(late.getByText('To validate')).toBeInTheDocument();
    expect(late.getByText('Late by 1 h 0 min')).toBeInTheDocument();
    expect(inTime.getByText('Routine')).toBeInTheDocument();
    expect(inTime.getByText('4 h 30 min')).toBeInTheDocument();
    expect(inTime.getByText('18-12-2026 04:00 PM')).toBeInTheDocument();
    const [sent] = api.sentTo(`GET ${TAT_BOARD_PATH}`);
    expect(sent?.query.get('siteId')).toBe(mainSite.id);
  });

  it('shows another site when it is chosen, and says when it shows only the first due', async () => {
    const api = fakeApi({
      ...signedIn(technologistSession),
      [`GET ${SITES_PATH}`]: json({ items: [mainSite, collectionCentre] }),
      [`GET ${TAT_BOARD_PATH}`]: [json(tatBoardOf()), json(tatBoardOf({ total: 450, breached: 20 }))],
    });
    const { user } = renderApp('/tat');

    await screen.findByText(/^2 tests not yet signed/);
    await user.selectOptions(screen.getByLabelText('Site'), collectionCentre.id);

    expect(
      await screen.findByText(/^450 tests not yet signed, 20 past due\. .* Showing the 2 due first\.$/),
    ).toBeInTheDocument();
    expect(api.sentTo(`GET ${TAT_BOARD_PATH}`).at(-1)?.query.get('siteId')).toBe(collectionCentre.id);
  });

  it('says so when every test is signed', async () => {
    fakeApi({
      ...signedIn(technologistSession),
      ...SITES,
      [`GET ${TAT_BOARD_PATH}`]: json(tatBoardOf({ total: 0, breached: 0, items: [] })),
    });
    renderApp('/tat');

    expect(await screen.findByText('Every test accepted at this site is signed.')).toBeInTheDocument();
  });

  it("isn't in the front desk's navigation", async () => {
    fakeApi({ ...signedIn(deskSession) });
    renderApp('/');

    expect(await screen.findByRole('link', { name: 'Patients' })).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'TAT board' })).not.toBeInTheDocument();
  });
});

describe('MIS', () => {
  it("shows a site's figures for the last seven days by default [REQ-ANLY-002]", async () => {
    const api = fakeApi({ ...signedIn(adminSession), ...SITES, [`GET ${MIS_PATH}`]: json(misOf()) });
    const { user } = renderApp('/');

    await user.click(await screen.findByRole('link', { name: 'MIS' }));

    const pending = await screen.findByRole('region', { name: 'Reports pending now' });
    expect(within(pending).getByText('Awaiting signature').nextSibling).toHaveTextContent('4');
    expect(section('Visits registered').getByRole('row', { name: 'Total 75 5 80' })).toBeInTheDocument();
    expect(section('Collections').getByRole('row', { name: 'Cash ₹12,500 ₹450 ₹12,050' })).toBeInTheDocument();
    expect(section('Collections').getByRole('row', { name: 'Total ₹32,500.50 ₹450 ₹32,050.50' })).toBeInTheDocument();
    expect(
      section('Turnaround by test').getByRole('row', {
        name: 'Complete blood count CBC Routine 60 57 (95%) 2 h 30 min 5 h 30 min 45 min',
      }),
    ).toBeInTheDocument();
    expect(section('Patient turnaround').getByRole('row', { name: 'Routine 75 70 1 d 1 h' })).toBeInTheDocument();
    expect(section('Patient turnaround').getByRole('row', { name: 'Urgent 5 0 —' })).toBeInTheDocument();
    expect(section('Rejected samples').getByRole('row', { name: 'Clotted 2' })).toBeInTheDocument();
    expect(section('Critical calls').getByText('Called late').nextSibling).toHaveTextContent('1');
    expect(section('QC violations').getByText('At every site of the lab.')).toBeInTheDocument();

    const [sent] = api.sentTo(`GET ${MIS_PATH}`);
    const week = lastDays(7);
    expect(sent?.query.get('siteId')).toBe(mainSite.id);
    expect(sent?.query.get('from')).toBe(week.from);
    expect(sent?.query.get('until')).toBe(week.until);
  });

  it('takes a period of 93 days at most, and names what the server refuses', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      ...SITES,
      [`GET ${MIS_PATH}`]: [json(misOf()), problem(400, 'ANALYTICS_PERIOD_INVALID')],
    });
    const { user } = renderApp('/mis');
    await screen.findByRole('region', { name: 'Reports pending now' });
    const period = within(screen.getByRole('form', { name: 'Period' }));

    await user.clear(period.getByLabelText(/^From/));
    await user.type(period.getByLabelText(/^From/), '01-01-2026');
    await user.clear(period.getByLabelText(/^Until/));
    await user.type(period.getByLabelText(/^Until/), '30-06-2026');
    await user.click(period.getByRole('button', { name: 'Show' }));
    expect(period.getByText('Choose a period of 93 days or fewer.')).toBeInTheDocument();
    expect(api.sentTo(`GET ${MIS_PATH}`)).toHaveLength(1);

    await user.clear(period.getByLabelText(/^Until/));
    await user.type(period.getByLabelText(/^Until/), '31-03-2026');
    await user.click(period.getByRole('button', { name: 'Show' }));

    expect(
      await screen.findByText('Check the period: it must end by today, after it starts, and span 93 days at most.'),
    ).toBeInTheDocument();
    expect(api.sentTo(`GET ${MIS_PATH}`).at(-1)?.query.get('until')).toBe('2026-03-31');
  });

  it('says when a figure has nothing in the period', async () => {
    fakeApi({
      ...signedIn(adminSession),
      ...SITES,
      [`GET ${MIS_PATH}`]: json(misOf({ registrations: [], collections: [], turnaround: [], rejections: [] })),
    });
    renderApp('/mis');

    const visits = await screen.findByRole('region', { name: 'Visits registered' });
    expect(within(visits).getByText('None in this period.')).toBeInTheDocument();
    expect(section('Collections').getByText('None in this period.')).toBeInTheDocument();
  });

  it("isn't in the bench's navigation", async () => {
    fakeApi({ ...signedIn(technologistSession) });
    renderApp('/');

    expect(await screen.findByRole('link', { name: 'TAT board' })).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'MIS' })).not.toBeInTheDocument();
  });
});
