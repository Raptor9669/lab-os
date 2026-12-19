import type { Device } from '@labos/api-client/connect';
import type { FailedMessage } from '@labos/api-client/integration';
import { screen, within } from '@testing-library/react';
import { fakeApi, json } from '../../test/fake-api';
import {
  LABS_PATH,
  OPERATOR_SESSION_PATH,
  plans,
  PLANS_PATH,
  quietLab,
  sharmaDiagnostics,
  signedIn,
} from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const LAB = sharmaDiagnostics.id;

const frontDesk: Device = {
  id: '8a7b6c5d-4e3f-4a1b-9c8d-7e6f5a4b3c2d',
  name: 'Front desk PC',
  site: { id: '1f2e3d4c-5b6a-4978-8a9b-0c1d2e3f4a5b', code: 'MAIN', name: 'Main Road' },
  status: 'offline',
  agentVersion: '2027.05.1',
  lastSeenAt: '2026-12-18T04:30:00Z',
  clockOffsetSeconds: 95,
  enrolledAt: '2026-12-01T04:30:00Z',
  printers: [
    {
      id: '2a3b4c5d-6e7f-4801-9a2b-3c4d5e6f7a8b',
      deviceId: '8a7b6c5d-4e3f-4a1b-9c8d-7e6f5a4b3c2d',
      name: 'Desk labels',
      kind: 'label',
      status: 'active',
      online: false,
    },
  ],
};

const failed: FailedMessage = {
  id: '3c4d5e6f-7a8b-4c9d-8e0f-1a2b3c4d5e6f',
  channel: 'whatsapp',
  template: 'reporting.report-ready',
  attempts: 6,
  lastError: 'java.net.ConnectException',
  queuedAt: '2026-12-18T04:00:00Z',
  failedAt: '2026-12-18T05:10:00Z',
};

describe("a lab's services", () => {
  it('show its Lab Connect PCs and its messages that failed for good', async () => {
    fakeApi({
      [`GET ${OPERATOR_SESSION_PATH}`]: signedIn(),
      [`GET ${LABS_PATH}/${LAB}`]: json(sharmaDiagnostics),
      [`GET ${PLANS_PATH}`]: json(plans),
      ...quietLab(LAB),
      [`GET /ops/v1/connect/labs/${LAB}/devices`]: json({ items: [frontDesk] }),
      [`GET /ops/v1/integration/labs/${LAB}/failed-messages`]: json({ items: [failed] }),
    });
    renderApp(`/labs/${LAB}`);

    const devices = within(await screen.findByRole('region', { name: 'Lab Connect devices' }));
    const pc = within(await devices.findByRole('row', { name: /Front desk PC/ }));
    expect(pc.getByText('Offline')).toBeVisible();
    expect(pc.getByText('Main Road')).toBeVisible();
    expect(pc.getByText('2027.05.1')).toBeVisible();
    expect(pc.getByText('Clock 95 seconds out')).toBeVisible();
    expect(pc.getByText('Desk labels')).toBeVisible();

    const messages = within(screen.getByRole('region', { name: 'Failed messages' }));
    const row = within(await messages.findByRole('row', { name: /reporting\.report-ready/ }));
    expect(row.getByText('WhatsApp')).toBeVisible();
    expect(row.getByText('6')).toBeVisible();
    expect(row.getByText('java.net.ConnectException')).toBeVisible();
  });

  it('say when the lab has neither', async () => {
    fakeApi({
      [`GET ${OPERATOR_SESSION_PATH}`]: signedIn(),
      [`GET ${LABS_PATH}/${LAB}`]: json(sharmaDiagnostics),
      [`GET ${PLANS_PATH}`]: json(plans),
      ...quietLab(LAB),
    });
    renderApp(`/labs/${LAB}`);

    expect(await screen.findByText("The lab hasn't added a Lab Connect PC yet.")).toBeVisible();
    expect(await screen.findByText('No messages have failed for good.')).toBeVisible();
  });
});
