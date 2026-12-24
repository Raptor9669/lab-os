import type { ReportEvidence } from '@labos/api-client/reporting';
import { screen } from '@testing-library/react';
import { fakeApi, json } from '../../test/fake-api';
import { adminSession, signedIn, technologistSession } from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const REPORT = '1a2b3c4d-5e6f-4a7b-8c9d-0e1f2a3b4c5d';
const VERSION = '2b3c4d5e-6f7a-4b8c-9d0e-1f2a3b4c5d6e';
const PAGE = `/reports/${REPORT}/versions/${VERSION}/evidence`;
const API = `GET /api/v1/reporting/reports/${REPORT}/versions/${VERSION}/evidence`;

// Invented hashes, certificate and events.
const evidence: ReportEvidence = {
  labName: 'Demo Diagnostics',
  siteName: 'Main Road',
  visitNumber: 'MAIN-261214-0001',
  versionNumber: 1,
  signatory: 'Dr Invented Signatory',
  signedAt: '2026-12-14T08:00:00Z',
  template: 'standard 3',
  fileName: `${VERSION}.pdf`,
  sizeBytes: 81234,
  algorithm: 'SHA256',
  hashAtSigning: 'a'.repeat(64),
  hashNow: 'a'.repeat(64),
  unchanged: true,
  certificate: {
    subject: 'CN=Dr Invented Signatory',
    issuer: 'CN=Invented CA',
    serialNumber: '1f',
    validFrom: '2026-01-01T00:00:00Z',
    validUntil: '2028-01-01T00:00:00Z',
    fingerprint: 'c'.repeat(64),
  },
  events: [
    {
      occurredAt: '2026-12-14T08:00:00Z',
      action: 'reporting.report.authorised',
      actorName: 'Dr Invented Signatory',
      seq: 41,
      hash: 'd'.repeat(64),
      intact: true,
    },
    { occurredAt: '2026-12-14T08:05:00Z', action: 'reporting.report.printed' },
  ],
  drawnAt: '2026-12-15T05:00:00Z',
  drawnByName: 'Admin Tester',
};

describe('evidence data', () => {
  it('[REQ-REPT-036] shows the hash at signing and now, the certificate and every event', async () => {
    fakeApi({ ...signedIn(adminSession), [API]: json(evidence) });
    renderApp(PAGE);

    expect(await screen.findByText(/The file in storage now is the file that was signed/)).toBeVisible();
    expect(screen.getAllByText('a'.repeat(64))).toHaveLength(2);
    expect(screen.getByText('CN=Invented CA')).toBeVisible();
    const rows = screen.getAllByRole('row').slice(1);
    expect(rows[0]).toHaveTextContent('reporting.report.authorised');
    expect(rows[1]).toHaveTextContent('Not in the chain yet');
    expect(screen.getByText(/draw this again tomorrow/)).toBeVisible();
    expect(screen.getByText(/not the certificate/)).toBeVisible();
  });

  it('[REQ-REPT-036] says when the file or an event no longer matches its hash', async () => {
    const [first] = evidence.events;
    fakeApi({
      ...signedIn(adminSession),
      [API]: json({
        ...evidence,
        hashNow: 'b'.repeat(64),
        unchanged: false,
        events: [{ ...first, intact: false }],
        anchor: { seq: 50, hash: 'e'.repeat(64), anchoredAt: '2026-12-15T20:30:00Z' },
      }),
    });
    renderApp(PAGE);

    expect(await screen.findByText(/isn't the file that was signed/)).toBeVisible();
    expect(screen.getByText("Doesn't match its hash")).toBeVisible();
    expect(screen.getByText('e'.repeat(64))).toBeVisible();
  });

  it('[REQ-REPT-036] is for the lab admin', async () => {
    fakeApi(signedIn(technologistSession));
    renderApp(PAGE);

    expect(await screen.findByText("You don't have permission to do this. Ask your lab admin.")).toBeVisible();
  });
});
