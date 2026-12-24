import type { LegalHold, RetentionStanding } from '@labos/api-client/platform';
import { screen, waitFor, within } from '@testing-library/react';
import { fakeApi, json } from '../../test/fake-api';
import { adminSession, signedIn } from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const HOLDS_PATH = '/api/v1/platform/legal-holds';
const RETENTION_PATH = '/api/v1/platform/retention';

// Invented holds and counts.
const standing: RetentionStanding = {
  schedule: [
    {
      key: 'reports',
      confirmed: false,
      record: { en: 'Signed reports and result data', hi: 'हस्ताक्षरित रिपोर्ट' },
      period: { en: 'for 10 years', hi: '10 साल तक' },
      basis: { en: 'NABL 112A', hi: 'NABL 112A' },
    },
    {
      key: 'quality',
      confirmed: false,
      record: { en: 'QC records', hi: 'QC रिकॉर्ड' },
      period: { en: 'as NABL 112A requires', hi: 'NABL 112A के अनुसार' },
      basis: { en: 'NABL 112A', hi: 'NABL 112A' },
    },
  ],
  deleting: false,
  latestRun: {
    finishedAt: '2026-12-16T21:30:00Z',
    deleting: false,
    kinds: [
      { kind: 'reporting.reports', scheduleKey: 'reports', pastPeriod: 4, held: 1, deleted: 0 },
      { kind: 'results.test-results', scheduleKey: 'reports', pastPeriod: 3, held: 1, deleted: 0 },
    ],
  },
};

const onReports: LegalHold = {
  id: '5d6e7f80-91a2-4b3c-8d4e-5f60718293a4',
  scheduleKey: 'reports',
  reason: 'Court notice',
  reference: 'MLC-12',
  placedAt: '2026-12-15T05:00:00Z',
  placedByName: 'Fixture Admin',
};

describe('legal holds', () => {
  beforeEach(() => {
    document.cookie = 'XSRF-TOKEN=admin-token';
  });

  it('[REQ-PLAT-027] the lab admin holds a kind of record, with a reason and the case number', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${RETENTION_PATH}`]: json(standing),
      [`GET ${HOLDS_PATH}`]: [json({ items: [] }), json({ items: [onReports] })],
      [`POST ${HOLDS_PATH}`]: json(onReports, 201),
    });
    const { user } = renderApp('/legal-holds');

    expect(await screen.findByText('No legal holds.')).toBeInTheDocument();
    const submit = screen.getByRole('button', { name: 'Place the hold' });
    expect(submit).toBeDisabled();
    await user.selectOptions(screen.getByRole('combobox', { name: /Records/ }), 'Signed reports and result data');
    await user.type(screen.getByLabelText(/^Reason/), 'Court notice');
    await user.type(screen.getByLabelText(/Case or notice number/), 'MLC-12');
    await user.click(submit);

    expect(await screen.findByText('Reference: MLC-12')).toBeInTheDocument();
    const sent = api.sentTo(`POST ${HOLDS_PATH}`)[0];
    expect(sent?.body).toEqual({ scheduleKey: 'reports', reason: 'Court notice', reference: 'MLC-12' });
    expect(sent?.headers.get('Idempotency-Key')).toMatch(/^[0-9a-f-]{36}$/);
  });

  it('[REQ-PLAT-027] releasing a hold asks why', async () => {
    const released: LegalHold = {
      ...onReports,
      releasedAt: '2026-12-16T05:00:00Z',
      releasedByName: 'Fixture Admin',
      releaseReason: 'The case ended',
    };
    const path = `POST ${HOLDS_PATH}/${onReports.id}/release`;
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${RETENTION_PATH}`]: json(standing),
      [`GET ${HOLDS_PATH}`]: [json({ items: [onReports] }), json({ items: [released] })],
      [path]: json(released),
    });
    const { user } = renderApp('/legal-holds');

    await user.click(await screen.findByRole('button', { name: 'Release' }));
    expect(screen.getByRole('button', { name: 'Release the hold' })).toBeDisabled();
    await user.type(screen.getByLabelText(/Why is it released/), 'The case ended');
    await user.click(screen.getByRole('button', { name: 'Release the hold' }));

    await waitFor(() => {
      expect(api.sentTo(path)[0]?.body).toEqual({ reason: 'The case ended' });
    });
    expect(await screen.findByText('Released')).toBeInTheDocument();
  });

  it('[REQ-PLAT-026] the screen says nothing is deleted yet, and counts what is past its period', async () => {
    fakeApi({
      ...signedIn(adminSession),
      [`GET ${RETENTION_PATH}`]: json(standing),
      [`GET ${HOLDS_PATH}`]: json({ items: [] }),
    });
    renderApp('/legal-holds');

    expect(await screen.findByText(/Nothing is deleted yet/)).toBeInTheDocument();
    const reports = screen.getByRole('row', { name: /Signed reports and result data/ });
    expect(within(reports).getByText('Not confirmed')).toBeInTheDocument();
    expect(within(reports).getByRole('cell', { name: '7' })).toBeInTheDocument();
    expect(within(reports).getByRole('cell', { name: '2' })).toBeInTheDocument();
    expect(within(screen.getByRole('row', { name: /QC records/ })).getAllByRole('cell', { name: '–' })).toHaveLength(3);
  });
});
