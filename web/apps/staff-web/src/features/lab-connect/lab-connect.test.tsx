import type { Device } from '@labos/api-client/connect';
import { screen, within } from '@testing-library/react';
import { fakeApi, json, problem } from '../../test/fake-api';
import {
  adminSession,
  collectionCentre,
  deskPc,
  deskPrinter,
  deskReportPrinter,
  deskSession,
  DEVICES_PATH,
  ENROLMENT_CODES_PATH,
  enrolmentCode,
  mainSite,
  PRINTERS_PATH,
  signedIn,
  SITES_PATH,
} from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;

/** A PC at the collection centre that last connected with its clock 45 seconds slow, now off. */
const roomPc: Device = {
  ...deskPc,
  id: '28c9d0e1-f2a3-4b4c-9d5e-6f708192a3b5',
  name: 'Collection room PC',
  site: { id: collectionCentre.id, code: collectionCentre.code, name: collectionCentre.name },
  status: 'offline',
  clockOffsetSeconds: 45,
  printers: [],
};

function card(name: string) {
  return within(screen.getByRole('region', { name }));
}

describe('Lab Connect', () => {
  it("is in the lab admin's navigation, with each PC, how it is and its printers", async () => {
    fakeApi({ ...signedIn(adminSession), [`GET ${DEVICES_PATH}`]: json({ items: [deskPc, roomPc] }) });
    const { user } = renderApp('/');

    await user.click(await screen.findByRole('link', { name: 'Lab Connect' }));

    const desk = within(await screen.findByRole('region', { name: 'Front desk PC' }));
    expect(desk.getByText('Online')).toBeInTheDocument();
    expect(desk.getByText(mainSite.name)).toBeInTheDocument();
    expect(desk.getByText('0.1.0')).toBeInTheDocument();
    expect(
      desk.getByRole('row', { name: 'Desk label printer Labels, in ZPL 192.168.1.50:9100 Remove' }),
    ).toBeInTheDocument();
    expect(desk.queryByText(/clock/)).not.toBeInTheDocument();
    const room = card('Collection room PC');
    expect(room.getByText('Offline')).toBeInTheDocument();
    expect(
      room.getByText("This PC's clock is 45 seconds slow. Set it right in the PC's date and time settings."),
    ).toBeInTheDocument();
    expect(room.getByText('No printers yet.')).toBeInTheDocument();
  });

  it('makes a one-time code for a new PC, and shows it once with the command that enrols it', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${DEVICES_PATH}`]: json({ items: [] }),
      [`GET ${SITES_PATH}`]: json({ items: [mainSite, collectionCentre] }),
      [`POST ${ENROLMENT_CODES_PATH}`]: json(enrolmentCode, 201),
    });
    const { user } = renderApp('/lab-connect');

    expect(await screen.findByText('No PCs yet. Add one at a site to print its labels there.')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Add a PC' }));
    const form = within(await screen.findByRole('region', { name: 'Add a PC' }));
    const name = await form.findByRole('textbox', { name: "The PC's name" });
    expect(name).toHaveFocus();
    await user.click(form.getByRole('button', { name: 'Make a code' }));
    expect(form.getByText('Enter a name.')).toBeInTheDocument();
    expect(api.sentTo(`POST ${ENROLMENT_CODES_PATH}`)).toHaveLength(0);

    await user.selectOptions(form.getByRole('combobox', { name: 'Site' }), collectionCentre.name);
    await user.type(name, ' Collection room PC ');
    await user.click(form.getByRole('button', { name: 'Make a code' }));

    const code = within(await screen.findByRole('region', { name: 'Enrol Collection room PC' }));
    expect(code.getByText('demo')).toBeInTheDocument();
    expect(code.getByText('K7QM-2XPA-9F4D')).toBeInTheDocument();
    expect(code.getByText(/^Use it by .+\. It works once\.$/)).toBeInTheDocument();
    expect(
      code.getByText(`lab-connect enrol --server ${window.location.origin} --lab demo --code K7QM-2XPA-9F4D`),
    ).toBeInTheDocument();
    const sent = api.sentTo(`POST ${ENROLMENT_CODES_PATH}`);
    expect(sent).toHaveLength(1);
    expect(sent[0]?.body).toEqual({ siteId: collectionCentre.id, deviceName: 'Collection room PC' });
    expect(sent[0]?.headers.get('Idempotency-Key')).toMatch(UUID);

    await user.click(code.getByRole('button', { name: 'Done' }));
    expect(screen.queryByText('K7QM-2XPA-9F4D')).not.toBeInTheDocument();
    expect(api.sentTo(`GET ${DEVICES_PATH}`).length).toBeGreaterThan(1);
  });

  it('adds a printer to a PC, checking its address first, and removes one', async () => {
    const counter = { ...deskPrinter, id: '39d0e1f2-a3b4-4c5d-8e6f-708192a3b4c6', name: 'Counter printer' };
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${DEVICES_PATH}`]: json({ items: [deskPc] }),
      [`POST ${DEVICES_PATH}/${deskPc.id}/printers`]: json({ ...counter, language: 'tspl', host: '192.168.1.51' }, 201),
      [`PUT ${PRINTERS_PATH}/${deskPrinter.id}/removal`]: json({ ...deskPrinter, status: 'removed' }),
    });
    const { user } = renderApp('/lab-connect');

    await user.click(await screen.findByRole('button', { name: 'Add a printer to Front desk PC' }));
    const form = within(screen.getByRole('form', { name: 'Add a printer to Front desk PC' }));
    await user.type(form.getByRole('textbox', { name: "The printer's name" }), 'Counter printer');
    await user.selectOptions(form.getByRole('combobox', { name: 'Language' }), 'TSPL');
    await user.type(form.getByRole('textbox', { name: "Address on the lab's network" }), 'printer 2');
    await user.click(form.getByRole('button', { name: 'Add the printer' }));
    expect(form.getByText('Enter an IP address or a host name.')).toBeInTheDocument();
    expect(api.sentTo(`POST ${DEVICES_PATH}/${deskPc.id}/printers`)).toHaveLength(0);

    const host = form.getByRole('textbox', { name: "Address on the lab's network" });
    await user.clear(host);
    await user.type(host, '192.168.1.51');
    await user.click(form.getByRole('button', { name: 'Add the printer' }));

    const desk = card('Front desk PC');
    expect(await desk.findByText('Counter printer added.')).toBeInTheDocument();
    expect(
      desk.getByRole('row', { name: /^Counter printer Labels, in TSPL 192\.168\.1\.51:9100/ }),
    ).toBeInTheDocument();
    const sent = api.sentTo(`POST ${DEVICES_PATH}/${deskPc.id}/printers`);
    expect(sent[0]?.body).toEqual({
      name: 'Counter printer',
      kind: 'label',
      language: 'tspl',
      host: '192.168.1.51',
      port: 9100,
    });
    expect(sent[0]?.headers.get('Idempotency-Key')).toMatch(UUID);

    await user.click(desk.getByRole('button', { name: 'Remove Desk label printer' }));

    expect(await desk.findByText('Desk label printer removed.')).toBeInTheDocument();
    expect(desk.queryByRole('row', { name: /^Desk label printer/ })).not.toBeInTheDocument();
  });

  it("adds a report printer by the PC's print queue and tray [REQ-CONN-010]", async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${DEVICES_PATH}`]: json({ items: [deskPc] }),
      [`POST ${DEVICES_PATH}/${deskPc.id}/printers`]: json(deskReportPrinter, 201),
    });
    const { user } = renderApp('/lab-connect');

    await user.click(await screen.findByRole('button', { name: 'Add a printer to Front desk PC' }));
    const form = within(screen.getByRole('form', { name: 'Add a printer to Front desk PC' }));
    await user.type(form.getByRole('textbox', { name: "The printer's name" }), 'Reception laser');
    await user.click(form.getByRole('radio', { name: 'Reports, on a printer installed on this PC' }));
    expect(form.queryByRole('textbox', { name: "Address on the lab's network" })).not.toBeInTheDocument();
    await user.click(form.getByRole('button', { name: 'Add the printer' }));
    expect(form.getByText("Enter the printer's name as the PC shows it.")).toBeInTheDocument();
    expect(api.sentTo(`POST ${DEVICES_PATH}/${deskPc.id}/printers`)).toHaveLength(0);

    await user.type(form.getByRole('textbox', { name: /^Printer on the PC/ }), 'Reception laser');
    await user.type(form.getByRole('textbox', { name: /^Tray/ }), 'Tray 2');
    await user.click(form.getByRole('button', { name: 'Add the printer' }));

    const desk = card('Front desk PC');
    expect(await desk.findByText('Reception laser added.')).toBeInTheDocument();
    expect(desk.getByRole('row', { name: /^Reception laser Reports Reception laser, Tray 2/ })).toBeInTheDocument();
    expect(api.sentTo(`POST ${DEVICES_PATH}/${deskPc.id}/printers`)[0]?.body).toEqual({
      name: 'Reception laser',
      kind: 'report',
      queue: 'Reception laser',
      tray: 'Tray 2',
    });
  });

  it('revokes a PC only after a check, and then offers nothing more for it', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${DEVICES_PATH}`]: json({ items: [deskPc] }),
      [`PUT ${DEVICES_PATH}/${deskPc.id}/revocation`]: json({
        ...deskPc,
        status: 'revoked',
        revokedAt: '2026-12-15T05:00:00Z',
      }),
    });
    const { user } = renderApp('/lab-connect');

    await user.click(await screen.findByRole('button', { name: 'Revoke Front desk PC' }));
    const desk = card('Front desk PC');
    expect(desk.getByText(/^Revoke Front desk PC\? It disconnects at once/)).toBeInTheDocument();
    expect(api.sentTo(`PUT ${DEVICES_PATH}/${deskPc.id}/revocation`)).toHaveLength(0);
    await user.click(desk.getByRole('button', { name: 'Revoke the PC' }));

    expect(await desk.findByText('Front desk PC is revoked.')).toBeInTheDocument();
    expect(desk.getByText('Revoked')).toBeInTheDocument();
    expect(desk.queryByRole('button', { name: /Revoke|Remove|Add a printer/ })).not.toBeInTheDocument();
  });

  it("says why a printer can't be added", async () => {
    fakeApi({
      ...signedIn(adminSession),
      [`GET ${DEVICES_PATH}`]: json({ items: [deskPc] }),
      [`POST ${DEVICES_PATH}/${deskPc.id}/printers`]: problem(409, 'CONNECT_PRINTER_NAME_TAKEN'),
    });
    const { user } = renderApp('/lab-connect');

    await user.click(await screen.findByRole('button', { name: 'Add a printer to Front desk PC' }));
    await user.type(screen.getByRole('textbox', { name: "The printer's name" }), 'Desk label printer');
    await user.type(screen.getByRole('textbox', { name: "Address on the lab's network" }), '192.168.1.50');
    await user.click(screen.getByRole('button', { name: 'Add the printer' }));

    expect(await screen.findByText('This PC already has a printer of that name.')).toBeInTheDocument();
  });

  it("isn't for the front desk", async () => {
    fakeApi(signedIn(deskSession));
    renderApp('/lab-connect');

    expect(await screen.findByRole('alert')).toBeInTheDocument();
    expect(
      within(screen.getByRole('navigation', { name: 'Main' })).queryByRole('link', { name: 'Lab Connect' }),
    ).toBeNull();
  });
});
