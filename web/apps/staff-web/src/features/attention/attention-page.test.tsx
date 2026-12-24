import { screen, within } from '@testing-library/react';
import { fakeApi, json, problem } from '../../test/fake-api';
import { adminSession, deskSession, signedIn } from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const ATTENTION = 'GET /api/v1/platform/attention';

describe('what needs attention', () => {
  it('says on every screen how many things wait, and lists each with its time limit and its screen', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [ATTENTION]: json({
        items: [
          { kind: 'breach-open', count: 1, dueAt: '2026-12-01T04:30:00Z' },
          { kind: 'certificate-ending', count: 2, dueAt: '2099-01-12T04:30:00Z' },
          { kind: 'set-up-prices', count: 1 },
        ],
      }),
    });

    const { user } = renderApp('/attention');

    expect(await screen.findByRole('heading', { name: 'Needs attention' })).toBeVisible();
    const items = await within(screen.getByRole('main')).findAllByRole('listitem');
    expect(items).toHaveLength(3);
    const [breach, certificate, prices] = items as [HTMLElement, HTMLElement, HTMLElement];
    expect(within(breach).getByRole('link', { name: '1 breach is open' })).toHaveAttribute('href', '/breaches');
    expect(within(breach).getByText(/^Limit passed: 01-12-2026/)).toBeVisible();
    expect(within(certificate).getByRole('link')).toHaveTextContent('2 signing certificates end soon');
    expect(within(certificate).getByText(/^By 12-01-2099/)).toBeVisible();
    expect(within(prices).getByRole('link')).toHaveAttribute('href', '/rates');

    await user.click(within(screen.getByRole('navigation', { name: 'Main' })).getByRole('link', { name: 'Patients' }));
    expect(await screen.findByRole('link', { name: '3 things need attention' })).toHaveAttribute('href', '/attention');
    expect(api.unexpected).toEqual([]);
  });

  it('shows nothing in the header while nothing waits, or while it cannot tell', async () => {
    fakeApi({ ...signedIn(deskSession), [ATTENTION]: problem(500, 'PLATFORM_UNEXPECTED') });

    renderApp('/patients');

    expect(await screen.findByRole('navigation', { name: 'Main' })).toBeVisible();
    expect(screen.queryByRole('link', { name: /need/ })).toBeNull();
  });

  it('says when nothing waits', async () => {
    fakeApi(signedIn(deskSession));

    renderApp('/attention');

    expect(await screen.findByText('Nothing needs your attention.')).toBeVisible();
  });
});
