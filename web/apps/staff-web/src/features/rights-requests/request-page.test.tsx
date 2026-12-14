import type { RightsRequest } from '@labos/api-client/consent';
import { screen } from '@testing-library/react';
import { fakeApi, json } from '../../test/fake-api';
import {
  adminSession,
  deskSession,
  erasureRequest,
  patient,
  patientRecord,
  RIGHTS_REQUESTS_PATH,
  retentionReasons,
  signedIn,
} from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const REQUEST = `GET ${RIGHTS_REQUESTS_PATH}/${erasureRequest.id}`;
const CLOSE = `POST ${RIGHTS_REQUESTS_PATH}/${erasureRequest.id}/closure`;
const CHECK = `POST ${RIGHTS_REQUESTS_PATH}/${erasureRequest.id}/identity-check`;
const REASONS = 'GET /api/v1/consent/retention-reasons';

/** A grievance by phone, its identity not checked, past its deadline. */
const overdue: RightsRequest = {
  ...erasureRequest,
  id: '0b1c2d3e-4f5a-4b6c-8d7e-8f9a0b1c2d3e',
  type: 'grievance',
  channel: 'phone',
  status: 'received',
  timer: 'overdue',
  identity: undefined,
};

describe("the lab admin's rights requests", () => {
  it('lists the open requests soonest due first, each showing where its deadline stands', async () => {
    fakeApi({ ...signedIn(adminSession), [`GET ${RIGHTS_REQUESTS_PATH}`]: json({ items: [overdue, erasureRequest] }) });
    const { user } = renderApp('/rights-requests');

    expect(await screen.findByRole('heading', { level: 1, name: 'Rights requests' })).toBeInTheDocument();
    const [, grievance, erasure] = await screen.findAllByRole('row');
    expect(grievance).toHaveTextContent(/^GrievanceA\. V\..*Overdue$/);
    expect(erasure).toHaveTextContent(/^ErasureA\. V\..*In progress$/);
    expect(screen.getByRole('link', { name: 'Rights requests' })).toHaveAttribute('aria-current', 'page');
    await user.click(screen.getByRole('radio', { name: 'Closed' }));
    expect(screen.getByRole('radio', { name: 'Closed' })).toBeChecked();
  });

  it('closes an erasure in part, naming each kind of record kept, and shows the answer', async () => {
    const closed: RightsRequest = {
      ...erasureRequest,
      status: 'closed',
      timer: undefined,
      closure: {
        outcome: 'partly-completed',
        response: 'Your other data is erased.',
        kept: ['reports'],
        closedAt: '2026-12-20T05:30:00Z',
      },
    };
    const api = fakeApi({
      ...signedIn(adminSession),
      [REQUEST]: json(erasureRequest),
      [REASONS]: json({ items: retentionReasons }),
      [CLOSE]: json(closed),
    });
    const { user } = renderApp(`/rights-requests/${erasureRequest.id}`);

    expect(await screen.findByRole('heading', { level: 1, name: 'Erasure request' })).toHaveFocus();
    expect(screen.getByText('Please erase what you hold about me.')).toBeInTheDocument();
    expect(screen.getByText('Checked on 14-12-2026 02:00 PM with an identity document: Aadhaar.')).toBeInTheDocument();
    await user.click(screen.getByRole('radio', { name: 'Partly completed' }));
    await user.type(screen.getByRole('textbox', { name: 'Answer to the patient' }), 'Your other data is erased.');
    await user.click(screen.getByRole('button', { name: 'Close request' }));
    expect(await screen.findByText('Tick each kind of record kept.')).toBeInTheDocument();
    const reports = screen.getByRole('checkbox', { name: /Signed reports and result data: kept for 10 years/ });
    expect(reports).toHaveFocus();
    expect(screen.getAllByText('Not yet confirmed by counsel')).toHaveLength(2);
    await user.click(reports);
    await user.click(screen.getByRole('button', { name: 'Close request' }));

    expect(
      await screen.findByRole('heading', { name: 'Closed on 20-12-2026 11:00 AM: Partly completed.' }),
    ).toBeInTheDocument();
    expect(
      screen.getByText('Signed reports and result data: kept for 10 years. Basis: NABL 112A.'),
    ).toBeInTheDocument();
    expect(api.sentTo(CLOSE)[0]?.body).toEqual({
      outcome: 'partly-completed',
      response: 'Your other data is erased.',
      kept: ['reports'],
    });
    expect(api.unexpected).toEqual([]);
  });

  it("offers only refusal until the patient's identity is checked, and records the document seen", async () => {
    const checked: RightsRequest = {
      ...overdue,
      status: 'in_progress',
      identity: { method: 'document', document: 'pan', checkedAt: '2026-12-15T04:30:00Z' },
    };
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${RIGHTS_REQUESTS_PATH}/${overdue.id}`]: json(overdue),
      [`GET /api/v1/identity/patients/${patient.id}`]: json(patient),
      [`POST ${RIGHTS_REQUESTS_PATH}/${overdue.id}/identity-check`]: json(checked),
    });
    const { user } = renderApp(`/rights-requests/${overdue.id}`);

    expect(await screen.findByRole('heading', { level: 1, name: 'Grievance request' })).toBeInTheDocument();
    expect(screen.getByText('Without an identity check, the request can only be refused.')).toBeInTheDocument();
    expect(screen.getByRole('radio', { name: 'Refused' })).toBeChecked();
    expect(screen.queryByRole('radio', { name: 'Completed' })).not.toBeInTheDocument();
    expect(screen.queryByRole('radio', { name: 'Not checked yet' })).not.toBeInTheDocument();

    await user.click(await screen.findByRole('radio', { name: 'Identity document' }));
    await user.selectOptions(screen.getByRole('combobox', { name: 'Document seen' }), 'PAN card');
    await user.click(screen.getByRole('button', { name: 'Record the check' }));

    expect(
      await screen.findByText('Checked on 15-12-2026 10:00 AM with an identity document: PAN card.'),
    ).toBeInTheDocument();
    expect(screen.getByRole('radio', { name: 'Completed' })).not.toBeChecked();
    expect(api.sentTo(CHECK.replace(erasureRequest.id, overdue.id))[0]?.body).toEqual({
      method: 'document',
      document: 'pan',
    });
    expect(api.unexpected).toEqual([]);
  });

  it("opens each request from the patient's record", async () => {
    fakeApi({
      ...signedIn(adminSession),
      ...patientRecord(undefined, undefined, { items: [erasureRequest] }),
      [REQUEST]: json(erasureRequest),
    });
    const { user } = renderApp(`/patients/${patient.id}`);

    await user.click(await screen.findByRole('link', { name: 'Erasure' }));
    expect(await screen.findByRole('heading', { level: 1, name: 'Erasure request' })).toBeInTheDocument();
  });

  it("isn't open to the desk, and isn't in the desk's navigation", async () => {
    fakeApi({ ...signedIn(deskSession) });
    renderApp('/rights-requests');

    expect(await screen.findByRole('alert')).toHaveTextContent("You don't have permission to do this.");
    expect(screen.queryByRole('heading', { name: 'Rights requests' })).not.toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Rights requests' })).not.toBeInTheDocument();
  });
});
