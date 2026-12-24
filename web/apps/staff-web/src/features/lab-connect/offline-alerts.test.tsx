import type { SiteOfflineAlerts } from '@labos/api-client/connect';
import { screen, within } from '@testing-library/react';
import { fakeApi, json, problem } from '../../test/fake-api';
import { adminSession, collectionCentre, deskPc, DEVICES_PATH, mainSite, signedIn } from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const ALERTS_PATH = '/api/v1/connect/offline-alerts';
const main = { id: mainSite.id, code: mainSite.code, name: mainSite.name };
const centre = { id: collectionCentre.id, code: collectionCentre.code, name: collectionCentre.name };
const told: SiteOfflineAlerts = {
  site: main,
  alert: { email: 'it@lab.example', days: ['mon', 'tue'], opensAt: '08:00', closesAt: '20:00' },
};

describe('[REQ-CONN-012] offline alerts', () => {
  it('say who hears for each site, and when the lab was told of a PC', async () => {
    fakeApi({
      ...signedIn(adminSession),
      [`GET ${DEVICES_PATH}`]: json({
        items: [{ ...deskPc, status: 'offline', offlineAlertedAt: '2026-12-14T04:40:00Z' }],
      }),
      [`GET ${ALERTS_PATH}`]: json({ items: [told, { site: centre }] }),
    });
    renderApp('/lab-connect');

    const alerts = within(await screen.findByRole('region', { name: 'Offline alerts' }));
    expect(await alerts.findByText('it@lab.example, on Mon, Tue from 08:00 to 20:00')).toBeInTheDocument();
    expect(alerts.getByText('No one is told.')).toBeInTheDocument();
    const pc = within(await screen.findByRole('region', { name: deskPc.name }));
    expect(pc.getByText(/^The lab was emailed that this PC is offline/)).toBeInTheDocument();
  });

  it('are set for a site, with a wrong address shown at its field, and turned off by clearing it', async () => {
    const path = `PUT ${ALERTS_PATH}/${centre.id}`;
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${DEVICES_PATH}`]: json({ items: [] }),
      [`GET ${ALERTS_PATH}`]: json({ items: [told, { site: centre }] }),
      [path]: [
        problem(400, 'CONNECT_OFFLINE_ALERTS_INVALID', [{ field: 'alert.email', code: 'Format' }]),
        json({ site: centre, alert: { ...told.alert, email: 'room@lab.example' } }),
        json({ site: centre }),
      ],
    });
    const { user } = renderApp('/lab-connect');

    const change = `Change who hears for ${centre.name}`;
    await user.click(await screen.findByRole('button', { name: change }));
    const form = within(screen.getByRole('form', { name: `Offline alerts for ${centre.name}` }));
    const email = form.getByRole('textbox', { name: 'Email address' });
    await user.type(email, 'room@lab');
    await user.click(form.getByRole('checkbox', { name: 'Sat' }));
    await user.click(form.getByRole('button', { name: 'Save' }));
    expect(await form.findByText('Enter one email address.')).toBeInTheDocument();
    await user.clear(email);
    await user.type(email, 'room@lab.example');
    await user.click(form.getByRole('button', { name: 'Save' }));

    expect(await screen.findByText(`Alerts for ${centre.name} are saved.`)).toBeInTheDocument();
    expect(api.sentTo(path)[1]?.body).toEqual({
      alert: {
        email: 'room@lab.example',
        days: ['mon', 'tue', 'wed', 'thu', 'fri'],
        opensAt: '08:00',
        closesAt: '20:00',
      },
    });

    await user.click(screen.getByRole('button', { name: change }));
    await user.clear(screen.getByRole('textbox', { name: 'Email address' }));
    await user.click(screen.getByRole('button', { name: 'Save' }));
    expect(await screen.findByText('No one is told.')).toBeInTheDocument();
    expect(api.sentTo(path)[2]?.body).toEqual({});
  });
});
