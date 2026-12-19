import type { TenantExport } from '@labos/api-client/saas';
import { screen, within } from '@testing-library/react';
import { fakeApi, json } from '../../test/fake-api';
import { adminSession, deskSession, signedIn } from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const EXPORTS = '/api/v1/saas/exports';
const EXPORT_ID = '0b9c8d7e-6f5a-4b3c-9d2e-1f0a9b8c7d6e';
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;

const preparing: TenantExport = { id: EXPORT_ID, requestedAt: '2026-12-18T04:30:00Z', state: 'preparing' };
const ready: TenantExport = {
  ...preparing,
  state: 'ready',
  readyAt: '2026-12-18T04:32:00Z',
  expiresAt: '2026-12-25T04:32:00Z',
  sizeBytes: 3_670_016,
  sha256: 'ab'.repeat(32),
  files: 214,
  rows: 5120,
};

describe('data export', () => {
  it('lets the lab admin ask for an export, and download it once it is ready', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${EXPORTS}`]: [json({ items: [] }), json({ items: [ready] })],
      [`POST ${EXPORTS}`]: json(preparing, 201),
    });
    const { user } = renderApp('/data-export');

    expect(await screen.findByRole('heading', { name: 'Data export' })).toBeInTheDocument();
    expect(await screen.findByText("Your lab hasn't exported its data yet.")).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: "Export the lab's data" }));

    expect(await screen.findByText(/The export is being prepared/)).toBeInTheDocument();
    const sent = api.sentTo(`POST ${EXPORTS}`);
    expect(sent).toHaveLength(1);
    expect(sent[0]?.headers.get('Idempotency-Key')).toMatch(UUID);
    const row = within(await screen.findByRole('row', { name: /Ready/ }));
    expect(row.getByText('3.5 MB, 214 files')).toBeInTheDocument();
    expect(row.getByText(`SHA-256 ${'ab'.repeat(32)}`)).toBeInTheDocument();
    expect(row.getByRole('link', { name: /Download the export asked/ })).toHaveAttribute(
      'href',
      `${EXPORTS}/${EXPORT_ID}/file`,
    );
  });

  it('asks for no second export while one is being prepared', async () => {
    fakeApi({ ...signedIn(adminSession), [`GET ${EXPORTS}`]: json({ items: [preparing] }) });
    renderApp('/data-export');

    expect(await screen.findByText('Being prepared')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: "Export the lab's data" })).toBeDisabled();
    expect(screen.queryByRole('link', { name: /Download/ })).not.toBeInTheDocument();
  });

  it('is in the navigation for the lab admin only', async () => {
    fakeApi({ ...signedIn(deskSession) });
    renderApp('/patients');

    expect(await screen.findByRole('navigation', { name: 'Main' })).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Data export' })).not.toBeInTheDocument();
  });
});
