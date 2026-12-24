import type { EmergencyAccess } from '@labos/api-client/platform';
import { screen, waitFor } from '@testing-library/react';
import { fakeApi, json, problem } from '../../test/fake-api';
import { adminSession, signedIn } from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const ACCESSES_PATH = '/api/v1/platform/emergency-accesses';
const RESULT_ID = '3c4d5e6f-7081-4a2b-9c3d-4e5f60718293';

// An invented access.
const access: EmergencyAccess = {
  id: '2b3c4d5e-6f70-4819-8a2b-3c4d5e6f7081',
  recordKind: 'report',
  recordId: '3c4d5e6f-7081-4a2b-9c3d-4e5f60718293',
  visitNumber: 'V-000012',
  reason: 'A doctor needs the result for surgery now',
  openedAt: '2026-12-16T05:00:00Z',
  openedByName: 'Fixture Admin',
  expiresAt: '2026-12-16T06:00:00Z',
  reviewable: true,
};

describe('emergency access', () => {
  beforeEach(() => {
    document.cookie = 'XSRF-TOKEN=admin-token';
  });

  it('[REQ-PLAT-028] a colleague reviews an access, with a note', async () => {
    const reviewed: EmergencyAccess = {
      ...access,
      reviewable: false,
      reviewedAt: '2026-12-16T07:00:00Z',
      reviewedByName: 'Fixture Manager',
      justified: false,
      reviewNote: 'No call on the log',
    };
    const path = `POST ${ACCESSES_PATH}/${access.id}/review`;
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${ACCESSES_PATH}`]: [json({ items: [access] }), json({ items: [reviewed] })],
      [path]: json(reviewed),
    });
    const { user } = renderApp('/emergency-access');

    expect(await screen.findByText('Report of visit V-000012')).toBeInTheDocument();
    const refuse = screen.getByRole('button', { name: "It wasn't justified" });
    expect(refuse).toBeDisabled();
    await user.type(screen.getByLabelText(/What did you find/), 'No call on the log');
    await user.click(refuse);

    await waitFor(() => {
      expect(api.sentTo(path)[0]?.body).toEqual({ justified: false, note: 'No call on the log' });
    });
    expect(await screen.findByText('Not justified')).toBeInTheDocument();
  });

  it('[REQ-PLAT-028] nobody is offered the review of their own access', async () => {
    fakeApi({
      ...signedIn(adminSession),
      [`GET ${ACCESSES_PATH}`]: json({ items: [{ ...access, reviewable: false }] }),
    });
    renderApp('/emergency-access');

    expect(await screen.findByText('You opened this one, so someone else reviews it.')).toBeInTheDocument();
    expect(screen.queryByLabelText(/What did you find/)).toBeNull();
  });

  it('[REQ-PLAT-028] a withheld result opens with a written reason', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET /api/v1/results/test-results/${RESULT_ID}`]: problem(403, 'PLATFORM_PERMISSION_DENIED'),
      [`POST ${ACCESSES_PATH}`]: json({ ...access, recordKind: 'test-result' }, 201),
    });
    const { user } = renderApp(`/results/${RESULT_ID}`);

    await user.click(await screen.findByRole('button', { name: 'Open in an emergency' }));
    const submit = screen.getByRole('button', { name: 'Open for one hour' });
    await user.type(screen.getByLabelText(/Why must you see this now/), 'Surgery');
    expect(submit).toBeDisabled();
    await user.type(screen.getByLabelText(/Why must you see this now/), ' is waiting for it');
    await user.click(submit);

    await waitFor(() => {
      expect(api.sentTo(`POST ${ACCESSES_PATH}`)[0]?.body).toEqual({
        recordKind: 'test-result',
        recordId: RESULT_ID,
        reason: 'Surgery is waiting for it',
      });
    });
  });
});
