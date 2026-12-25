import type { Breach } from '@labos/api-client/consent';
import { screen } from '@testing-library/react';
import { fakeApi, json } from '../../test/fake-api';
import {
  adminSession,
  assessedBreach,
  BREACHES_PATH,
  deskSession,
  reportedBreach,
  signedIn,
} from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const LIST = `GET ${BREACHES_PATH}`;

/** A drill the lab became aware of earlier, its CERT-In report overdue. */
const overdueDrill: Breach = {
  ...reportedBreach,
  id: '6d7e8f9a-0b1c-4d2e-9f3a-4b5c6d7e8f9a',
  summary: 'Reports sent to the wrong doctor',
  drill: true,
  awareAt: '2026-12-13T04:30:00Z',
  obligations: [
    { type: 'cert_in', status: 'overdue', dueAt: '2026-12-13T10:30:00Z' },
    { type: 'board_intimation', status: 'due' },
    { type: 'patients', status: 'due' },
    { type: 'board_report', status: 'due', dueAt: '2026-12-16T04:30:00Z' },
  ],
};

/** Every duty done or not needed. */
const readyToClose: Breach = {
  ...assessedBreach,
  id: '7e8f9a0b-1c2d-4e3f-8a4b-5c6d7e8f9a0b',
  summary: 'A visitor saw the report screen',
  obligations: assessedBreach.obligations.map((obligation) =>
    obligation.status === 'not_required'
      ? obligation
      : { ...obligation, status: 'done', doneAt: '2026-12-14T07:00:00Z' },
  ),
};

describe('the breach register', () => {
  it('lists the open incidents, each with the duty to act on next, and the closed ones', async () => {
    fakeApi({
      ...signedIn(adminSession),
      [LIST]: [json({ items: [overdueDrill, reportedBreach, readyToClose] }), json({ items: [] })],
    });
    const { user } = renderApp('/breaches');

    expect(await screen.findByRole('heading', { level: 1, name: 'Breach register' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Breaches' })).toHaveAttribute('aria-current', 'page');
    const [, drill, laptop, visitor] = await screen.findAllByRole('row');
    expect(drill).toHaveTextContent(
      /^Reports sent to the wrong doctorDrill13-12-2026 10:00 AMCERT-InOverdue since 13-12-2026 04:00 PM$/,
    );
    expect(laptop).toHaveTextContent(
      /^A laptop was left on a train14-12-2026 10:00 AMBoard: intimationDue without delay$/,
    );
    expect(visitor).toHaveTextContent(/Ready to close$/);

    await user.click(screen.getByRole('radio', { name: 'Closed' }));
    expect(await screen.findByText('No incident has been closed yet.')).toBeInTheDocument();
  });

  it("isn't open to the desk, which only reports", async () => {
    fakeApi({ ...signedIn(deskSession) });
    renderApp('/breaches');

    expect(await screen.findByRole('alert')).toHaveTextContent("You don't have permission to do this.");
    expect(screen.queryByRole('heading', { name: 'Breach register' })).not.toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Report a breach' })).toBeInTheDocument();
  });
});
