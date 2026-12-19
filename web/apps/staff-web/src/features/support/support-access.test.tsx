import type { StaffSession } from '@labos/api-client/platform';
import type { SupportSession } from '@labos/api-client/saas';
import { screen, within } from '@testing-library/react';
import { fakeApi, json, problem } from '../../test/fake-api';
import { adminSession, deskSession, signedIn, signedOut } from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const SESSIONS = '/api/v1/saas/support-sessions';
const SESSION_ID = '5d1e2f30-4a5b-4c6d-8e7f-90a1b2c3d4e5';

const requested: SupportSession = {
  id: SESSION_ID,
  operatorName: 'Omkar Operator',
  scope: 'read-only',
  reason: 'Printing fails at the front desk',
  minutes: 30,
  requestedAt: '2026-12-18T04:30:00Z',
  state: 'requested',
};
const active: SupportSession = {
  ...requested,
  state: 'active',
  decidedAt: '2026-12-18T04:35:00Z',
  endsAt: '2026-12-18T05:05:00Z',
};
const ended: SupportSession = { ...active, state: 'ended', endedAt: '2026-12-18T04:50:00Z', endedBy: 'user' };

/** Our support team inside the demo lab, read-only (ADR-089). */
const supportSession: StaffSession = {
  displayName: 'Omkar Operator',
  memberships: deskSession.memberships,
  current: { tenantId: '7a1f3c52-9d4e-4b8a-8c21-5e6f7a8b9c01', tenantName: 'Demo Diagnostics' },
  permissions: ['identity.patient.view', 'platform.site.view'],
  support: { sessionId: SESSION_ID, scope: 'read-only', endsAt: '2026-12-18T05:05:00Z' },
};

describe('support access', () => {
  afterEach(() => {
    sessionStorage.clear();
  });

  it('lets the lab admin approve a request, and end the session', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${SESSIONS}`]: [json({ items: [requested] }), json({ items: [active] }), json({ items: [ended] })],
      [`PUT ${SESSIONS}/${SESSION_ID}/approval`]: json(active),
      [`PUT ${SESSIONS}/${SESSION_ID}/end`]: json(ended),
    });
    const { user } = renderApp('/support-access');

    expect(await screen.findByRole('heading', { name: 'Support access' })).toBeInTheDocument();
    const row = within(await screen.findByRole('row', { name: /Printing fails at the front desk/ }));
    expect(row.getByText('Waiting for you')).toBeInTheDocument();
    expect(row.getByText('30 minutes')).toBeInTheDocument();
    expect(row.getByText('Read-only')).toBeInTheDocument();
    await user.click(row.getByRole('button', { name: 'Approve the request from Omkar Operator' }));

    expect(await screen.findByText('Omkar Operator can now see your lab, read-only.')).toBeInTheDocument();
    expect(api.sentTo(`PUT ${SESSIONS}/${SESSION_ID}/approval`)).toHaveLength(1);
    await user.click(await screen.findByRole('button', { name: 'End the session of Omkar Operator' }));

    expect(await screen.findByText('The session of Omkar Operator has ended.')).toBeInTheDocument();
    expect(await screen.findByText(/Ended by your lab/)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /End the session/ })).not.toBeInTheDocument();
  });

  it('refuses a request, and explains one decided elsewhere', async () => {
    fakeApi({
      ...signedIn(adminSession),
      [`GET ${SESSIONS}`]: json({ items: [requested] }),
      [`PUT ${SESSIONS}/${SESSION_ID}/refusal`]: problem(409, 'SAAS_SUPPORT_SESSION_SETTLED'),
    });
    const { user } = renderApp('/support-access');

    await user.click(await screen.findByRole('button', { name: 'Refuse the request from Omkar Operator' }));

    expect(
      await screen.findByText(
        'Someone already decided or ended this support session. The list now shows what happened.',
      ),
    ).toBeInTheDocument();
  });

  it('is in the navigation for the lab admin only', async () => {
    fakeApi({ ...signedIn(deskSession), [`GET ${SESSIONS}`]: json({ items: [] }) });
    renderApp('/patients');

    expect(await screen.findByRole('navigation', { name: 'Main' })).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Support access' })).not.toBeInTheDocument();
  });
});

describe('a support session', () => {
  afterEach(() => {
    sessionStorage.clear();
  });

  it('shows our support team that they see the lab read-only, and until when', async () => {
    fakeApi({ ...signedIn(supportSession) });
    renderApp('/patients');

    expect(
      await screen.findByText(/Support session: you are seeing Demo Diagnostics read-only until/),
    ).toBeInTheDocument();
    expect(screen.getByText('Signed in as Omkar Operator')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Sign out' })).toBeInTheDocument();
  });

  it('says it ended, instead of sending our support team to sign in to the lab', async () => {
    sessionStorage.setItem('labos.support-session', SESSION_ID);
    fakeApi({ ...signedOut() });
    const { leaveFor } = renderApp('/patients');

    expect(await screen.findByRole('heading', { name: 'The support session has ended' })).toBeInTheDocument();
    expect(leaveFor).not.toHaveBeenCalled();
  });

  it("says when an entry link didn't work", async () => {
    fakeApi({ ...signedOut() });
    const { leaveFor } = renderApp('/support-entry-failed');

    expect(await screen.findByRole('heading', { name: "The entry link didn't work" })).toBeInTheDocument();
    expect(leaveFor).not.toHaveBeenCalled();
  });
});
