import type { SharedDevice } from '@labos/api-client/platform';
import { screen, waitFor, within } from '@testing-library/react';
import { fakeApi, json } from '../../test/fake-api';
import { adminSession, collectionCentre, mainSite, signedIn, SITES_PATH, THIS_DEVICE_PATH } from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const DEVICES_PATH = '/api/v1/platform/shared-devices';

// An invented shared PC.
const frontDesk: SharedDevice = {
  id: '6e7f8091-a2b3-4c4d-9e5f-708192a3b405',
  name: 'Front desk PC 1',
  siteId: mainSite.id,
  enrolledAt: '2026-12-16T03:30:00Z',
  openShifts: 2,
};

describe('shared PCs', () => {
  beforeEach(() => {
    document.cookie = 'XSRF-TOKEN=admin-token';
  });

  it('[REQ-SEC-009] the lab admin enrols the PC they are at, once, with a name and a site', async () => {
    const counter: SharedDevice = {
      ...frontDesk,
      id: '7f8091a2-b3c4-4d5e-8f60-8192a3b4c506',
      name: 'Counter PC',
      openShifts: 0,
    };
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${DEVICES_PATH}`]: [json({ items: [frontDesk] }), json({ items: [counter, frontDesk] })],
      [`GET ${SITES_PATH}`]: json({ items: [mainSite, collectionCentre] }),
      [`POST ${DEVICES_PATH}`]: json(counter, 201),
    });

    const { user } = renderApp('/shared-pcs');

    const row = await screen.findByRole('row', { name: /Front desk PC 1/ });
    expect(within(row).getByText(mainSite.name)).toBeInTheDocument();
    expect(within(row).getByRole('cell', { name: '2' })).toBeInTheDocument();
    expect(screen.queryByText('This PC')).not.toBeInTheDocument();

    await user.type(screen.getByLabelText(/Name of this PC/), 'Counter PC');
    await user.selectOptions(screen.getByLabelText(/Site/), collectionCentre.name);
    await user.click(screen.getByRole('button', { name: 'Enrol this PC' }));

    await waitFor(() => {
      expect(api.sentTo(`POST ${DEVICES_PATH}`)).toHaveLength(1);
    });
    const sent = api.sentTo(`POST ${DEVICES_PATH}`)[0];
    expect(sent?.body).toEqual({ name: 'Counter PC', siteId: collectionCentre.id });
    expect(sent?.headers.get('Idempotency-Key')).toMatch(/^[0-9a-f-]{36}$/);
    expect(await screen.findByRole('row', { name: /Counter PC/ })).toBeInTheDocument();
  });

  it('[REQ-SEC-009] retiring a PC takes a second press, which says who must sign in again', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${DEVICES_PATH}`]: [json({ items: [frontDesk] }), json({ items: [] })],
      [`GET ${SITES_PATH}`]: json({ items: [mainSite] }),
      [`GET ${THIS_DEVICE_PATH}`]: json({ id: frontDesk.id, name: frontDesk.name, shifts: [] }),
      [`POST ${DEVICES_PATH}/${frontDesk.id}/retire`]: json({
        ...frontDesk,
        retiredAt: '2026-12-17T05:00:00Z',
        openShifts: 0,
      }),
    });

    const { user } = renderApp('/shared-pcs');

    expect(await screen.findByText('This PC is the shared PC Front desk PC 1.')).toBeInTheDocument();
    expect(screen.getByText('This PC')).toBeInTheDocument();
    // On a shared PC already, there is nothing to enrol.
    expect(screen.queryByRole('heading', { name: 'Enrol this PC' })).not.toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /^Front desk PC 1: ?Retire$/ }));
    expect(screen.getByText('2 people are on shift there, and must sign in fully again.')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Retire Front desk PC 1' }));

    expect(await screen.findByText('No PC is shared yet.')).toBeInTheDocument();
    expect(api.sentTo(`POST ${DEVICES_PATH}/${frontDesk.id}/retire`)).toHaveLength(1);
  });
});
