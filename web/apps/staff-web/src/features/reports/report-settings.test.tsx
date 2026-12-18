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
    expect(sent?.body).toEqual({ earlierResults: 2, departments: 'together' });
    expect(sent?.headers.get('If-Match')).toBe('"0"');
  });

  it('let the lab admin give the room their pre-printed letterhead takes [REQ-REPT-018]', async () => {
    const api = fakeApi({
      ...signedIn(admin),
      [`GET ${SETTINGS}`]: json({ earlierResults: 1, version: 3 }),
      [`PUT ${SETTINGS}`]: json({ earlierResults: 1, version: 4, letterhead: { topMm: 45, bottomMm: 25 } }),
    });
    const { user } = renderApp('/report-settings');

    const paper = await screen.findByRole('radiogroup', { name: 'Paper the lab prints reports on' });
    expect(within(paper).getByRole('radio', { name: 'Plain paper only' })).toBeChecked();
    expect(screen.queryByRole('textbox', { name: /Room at the top/ })).toBeNull();
    await user.click(within(paper).getByRole('radio', { name: 'Also pre-printed letterhead' }));
    await user.type(screen.getByRole('textbox', { name: /Room at the top/ }), '10');
    await user.type(screen.getByRole('textbox', { name: /Room at the bottom/ }), '25');
    await user.click(screen.getByRole('button', { name: 'Save' }));
    expect(await screen.findByText('Enter a whole number of millimetres from 20 to 120.')).toBeInTheDocument();
    expect(api.sentTo(`PUT ${SETTINGS}`)).toHaveLength(0);

    const top = screen.getByRole('textbox', { name: /Room at the top/ });
    await user.clear(top);
    await user.type(top, '45');
    await user.click(screen.getByRole('button', { name: 'Save' }));

    expect(await screen.findByText('The report settings are saved.')).toBeInTheDocument();
    expect(api.sentTo(`PUT ${SETTINGS}`)[0]?.body).toEqual({
      earlierResults: 1,
      departments: 'together',
      letterhead: { topMm: 45, bottomMm: 25 },
    });
  });

  it('let the lab admin print each department on a page of its own [REQ-REPT-019]', async () => {
    const api = fakeApi({
      ...signedIn(admin),
      [`GET ${SETTINGS}`]: json({ earlierResults: 0, version: 2, departments: 'together' }),
      [`PUT ${SETTINGS}`]: json({ earlierResults: 0, version: 3, departments: 'own-page' }),
    });
    const { user } = renderApp('/report-settings');

    const layout = await screen.findByRole('radiogroup', { name: 'How reports lay out their tests' });
    expect(within(layout).getByRole('radio', { name: "All together, in the visit's order" })).toBeChecked();
    await user.click(within(layout).getByRole('radio', { name: 'By department, each on a page of its own' }));
    await user.click(screen.getByRole('button', { name: 'Save' }));

    expect(await screen.findByText('The report settings are saved.')).toBeInTheDocument();
    expect(api.sentTo(`PUT ${SETTINGS}`)[0]?.body).toEqual({ earlierResults: 0, departments: 'own-page' });
  });

  it("aren't in the navigation of anyone but the lab admin", async () => {
    fakeApi(signedIn(pathologistSession));
    renderApp('/');

    expect(await screen.findByRole('link', { name: 'Reports' })).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Report settings' })).toBeNull();
  });
});
