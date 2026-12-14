import type { ConsentCoverage, PatientWithoutConsent } from '@labos/api-client/consent';
import { todayInIst } from '@labos/i18n';
import { screen, within } from '@testing-library/react';
import { fakeApi, json, problem } from '../../test/fake-api';
import { adminSession, deskSession, NOTICE_PATH, notice, signedIn } from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const COVERAGE = 'GET /api/v1/consent/coverage';
const WITHOUT_CONSENT = 'GET /api/v1/consent/coverage/patients-without-consent';
const DAY_MS = 24 * 60 * 60 * 1000;

const coverage: ConsentCoverage = {
  from: '2027-03-01',
  until: '2027-03-03',
  registered: 7,
  consented: 6,
  days: [
    { day: '2027-03-01', registered: 3, consented: 3, desk: 2, qr: 1, web: 0 },
    { day: '2027-03-02', registered: 0, consented: 0, desk: 0, qr: 0, web: 0 },
    { day: '2027-03-03', registered: 4, consented: 3, desk: 1, qr: 1, web: 1 },
  ],
};

function withoutConsent(number: number, overrides: Partial<PatientWithoutConsent> = {}): PatientWithoutConsent {
  return {
    patientId: `00000000-0000-4000-8000-${String(number).padStart(12, '0')}`,
    patientNumber: `P${String(number).padStart(8, '0')}`,
    fullName: `Invented Patient ${String(number)}`,
    registeredAt: '2027-03-03T05:30:00Z',
    ...overrides,
  };
}

describe('consent coverage', () => {
  it('shows the last 30 days: the totals, each day with registrations, and who has no consent', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [COVERAGE]: json(coverage),
      [WITHOUT_CONSENT]: json({ items: [withoutConsent(12, { labReference: 'LIS/2027/0012' })] }),
    });

    renderApp('/consent-coverage');

    expect(await screen.findByRole('heading', { level: 1, name: 'Consent coverage' })).toBeInTheDocument();
    const today = todayInIst();
    const from = new Date(Date.parse(today) - 29 * DAY_MS).toISOString().slice(0, 10);
    const asked = api.sentTo(COVERAGE).map((request) => Object.fromEntries(request.query));
    expect(asked).toEqual([{ from, until: today }]);
    expect(screen.getByRole('textbox', { name: /From/ })).toHaveValue(from.split('-').reverse().join('-'));

    expect(await screen.findByText('Registered', { selector: 'dt' })).toBeInTheDocument();
    expect(screen.getByText('Registered', { selector: 'dt' }).nextSibling).toHaveTextContent('7');
    expect(screen.getByText('With consent', { selector: 'dt' }).nextSibling).toHaveTextContent('6');
    // 6 of 7 is 85.7%: never rounded up.
    expect(screen.getByText('Covered', { selector: 'dt' }).nextSibling).toHaveTextContent('85%');

    // Newest first, and a day without registrations is left out.
    const rows = within(screen.getByRole('table', { name: 'Day by day' }))
      .getAllByRole('row')
      .slice(1);
    expect(
      rows.map((row) =>
        within(row)
          .getAllByRole('cell')
          .map((cell) => cell.textContent),
      ),
    ).toEqual([
      ['03-03-2027', '4', '3', '1', '1', '1', '75%'],
      ['01-03-2027', '3', '3', '2', '1', '0', '100%'],
    ]);

    const list = within(await screen.findByRole('table', { name: 'Registered without consent' }));
    const missing = within(list.getByRole('row', { name: /P00000012/ }));
    expect(missing.getByRole('link', { name: 'P00000012' })).toHaveAttribute(
      'href',
      '/patients/00000000-0000-4000-8000-000000000012',
    );
    expect(missing.getByText('LIS/2027/0012')).toBeInTheDocument();
    expect(missing.getByText('Invented Patient 12')).toBeInTheDocument();
    expect(api.unexpected).toEqual([]);
  });

  it('shows the period chosen, and says what a period needs before asking', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [COVERAGE]: json(coverage),
      [WITHOUT_CONSENT]: json({ items: [] }),
    });

    const { user } = renderApp('/consent-coverage');
    const from = await screen.findByRole('textbox', { name: /From/ });
    const until = screen.getByRole('textbox', { name: /Until/ });
    const show = screen.getByRole('button', { name: 'Show' });

    await user.clear(from);
    await user.type(from, '31-02-2027');
    await user.click(show);
    expect(await screen.findByText('Enter the date as DD-MM-YYYY.')).toBeInTheDocument();
    expect(from).toHaveFocus();

    await user.clear(from);
    await user.type(from, '05-03-2027');
    await user.clear(until);
    await user.type(until, '04-03-2027');
    await user.click(show);
    expect(await screen.findByText('This is before the first day.')).toBeInTheDocument();

    await user.clear(until);
    await user.type(until, '05-03-2028');
    await user.click(show);
    expect(await screen.findByText('Choose a period of a year or less.')).toBeInTheDocument();
    expect(api.sentTo(COVERAGE)).toHaveLength(1);

    await user.clear(until);
    await user.type(until, '04-03-2028');
    await user.click(show);
    expect(await screen.findByText('Every patient registered in this period has consent.')).toBeInTheDocument();
    const asked = api.sentTo(COVERAGE).map((request) => Object.fromEntries(request.query));
    expect(asked.at(-1)).toEqual({ from: '2027-03-05', until: '2028-03-04' });
    expect(Object.fromEntries(api.sentTo(WITHOUT_CONSENT).at(-1)?.query ?? [])).toEqual({
      from: '2027-03-05',
      until: '2028-03-04',
      limit: '50',
    });
  });

  it('shows more patients without consent, a page at a time', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [COVERAGE]: json(coverage),
      [WITHOUT_CONSENT]: [
        json({ items: [withoutConsent(2)], nextCursor: 'next-page' }),
        json({ items: [withoutConsent(1)] }),
      ],
    });

    const { user } = renderApp('/consent-coverage');
    await screen.findByRole('row', { name: /P00000002/ });
    expect(screen.queryByRole('columnheader', { name: 'ID in your LIS' })).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Show more' }));

    expect(await screen.findByRole('row', { name: /P00000001/ })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Show more' })).not.toBeInTheDocument();
    expect(api.sentTo(WITHOUT_CONSENT)[1]?.query.get('cursor')).toBe('next-page');
  });

  it('says when no one was registered in the period', async () => {
    fakeApi({
      ...signedIn(adminSession),
      [COVERAGE]: json({ ...coverage, registered: 0, consented: 0, days: [] }),
      [WITHOUT_CONSENT]: json({ items: [] }),
    });

    renderApp('/consent-coverage');

    expect(await screen.findByText('No patients were registered in this period.')).toBeInTheDocument();
    expect(screen.getByText('Covered', { selector: 'dt' }).nextSibling).toHaveTextContent('None registered');
  });

  it('shows a problem the server finds with the period', async () => {
    fakeApi({
      ...signedIn(adminSession),
      [COVERAGE]: problem(400, 'CONSENT_COVERAGE_PERIOD_INVALID'),
      [WITHOUT_CONSENT]: json({ items: [] }),
    });

    renderApp('/consent-coverage');

    expect(await screen.findByRole('alert')).toHaveTextContent(
      'Choose a period that ends on or after its first day, a year at most.',
    );
  });

  it('opens from the privacy notice for the lab admin, and is refused to the desk', async () => {
    fakeApi({
      ...signedIn(adminSession),
      [`GET ${NOTICE_PATH}`]: json(notice(1)),
      [COVERAGE]: json(coverage),
      [WITHOUT_CONSENT]: json({ items: [] }),
    });
    const { user, unmount } = renderApp('/privacy-notice');

    await user.click(await screen.findByRole('link', { name: 'Consent coverage' }));
    expect(await screen.findByRole('heading', { level: 1, name: 'Consent coverage' })).toBeInTheDocument();
    unmount();

    fakeApi({ ...signedIn(deskSession), [`GET ${NOTICE_PATH}`]: json(notice(1)) });
    const desk = renderApp('/privacy-notice');
    expect(await screen.findByRole('heading', { level: 1, name: 'Privacy notice' })).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Consent coverage' })).not.toBeInTheDocument();
    desk.unmount();

    fakeApi(signedIn(deskSession));
    renderApp('/consent-coverage');
    expect(await screen.findByRole('alert')).toHaveTextContent("You don't have permission to do this.");
  });
});
