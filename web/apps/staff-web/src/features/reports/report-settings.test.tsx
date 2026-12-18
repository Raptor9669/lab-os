import { screen, within } from '@testing-library/react';
import { fakeApi, json } from '../../test/fake-api';
import { adminSession, pathologistSession, signedIn } from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const SETTINGS = '/api/v1/reporting/report-settings';
const admin = { ...adminSession, permissions: [...adminSession.permissions, 'reporting.report.configure'] };

describe('the report settings', () => {
  it('let the lab admin show the last results of each test beside the current one [REQ-REPT-016]', async () => {
    const api = fakeApi({
      ...signedIn(admin),
      [`GET ${SETTINGS}`]: json({ earlierResults: 0, version: 0 }),
      [`PUT ${SETTINGS}`]: json({ earlierResults: 2, version: 1 }),
    });
    const { user } = renderApp('/');

    await user.click(await screen.findByRole('link', { name: 'Report settings' }));
    const earlier = await screen.findByRole('radiogroup', { name: 'Earlier results shown beside each test' });
    expect(within(earlier).getByRole('radio', { name: 'None' })).toBeChecked();
    expect(screen.getByText(/A value in another unit is left blank/)).toBeInTheDocument();
    await user.click(within(earlier).getByRole('radio', { name: 'The last 2' }));
    await user.click(screen.getByRole('button', { name: 'Save' }));

    expect(await screen.findByText('The report settings are saved.')).toBeInTheDocument();
    const [sent] = api.sentTo(`PUT ${SETTINGS}`);
    expect(sent?.body).toEqual({ earlierResults: 2 });
    expect(sent?.headers.get('If-Match')).toBe('"0"');
  });

  it("aren't in the navigation of anyone but the lab admin", async () => {
    fakeApi(signedIn(pathologistSession));
    renderApp('/');

    expect(await screen.findByRole('link', { name: 'Reports' })).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Report settings' })).toBeNull();
  });
});
