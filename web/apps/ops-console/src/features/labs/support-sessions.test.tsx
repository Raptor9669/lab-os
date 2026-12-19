import type { SupportSession } from '@labos/api-client/saas';
import { screen, within } from '@testing-library/react';
import { browser } from '../../app/browser';
import { fakeApi, json, problem } from '../../test/fake-api';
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

const LAB_PATH = `${LABS_PATH}/${sharmaDiagnostics.id}`;
const SESSIONS = `${LAB_PATH}/support-sessions`;
const SESSION_ID = '5d1e2f30-4a5b-4c6d-8e7f-90a1b2c3d4e5';
const ENTRY_URL = `https://app.example.invalid/support/enter?tenant=${sharmaDiagnostics.id}&session=${SESSION_ID}&code=abc`;

const requested: SupportSession = {
  id: SESSION_ID,
  operatorName: 'Omkar Operator',
  scope: 'read-only',
  reason: 'Printing fails at the front desk',
  minutes: 60,
  requestedAt: '2026-12-18T04:30:00Z',
  state: 'requested',
};
const active: SupportSession = {
  ...requested,
  state: 'active',
  decidedAt: '2026-12-18T04:35:00Z',
  endsAt: '2026-12-18T05:35:00Z',
};

function labReplies(sessions: Response | Response[]) {
  return {
    [`GET ${OPERATOR_SESSION_PATH}`]: signedIn(),
    [`GET ${LAB_PATH}`]: json(sharmaDiagnostics),
    [`GET ${PLANS_PATH}`]: json(plans),
    ...quietLab(sharmaDiagnostics.id),
    [`GET ${SESSIONS}`]: sessions,
  };
}

describe("a lab's support sessions", () => {
  it('are asked for with a reason and a duration, read-only', async () => {
    const api = fakeApi({
      ...labReplies([json({ items: [] }), json({ items: [requested] })]),
      [`POST ${SESSIONS}`]: json(requested, 201),
    });
    const { user } = renderApp(`/labs/${sharmaDiagnostics.id}`);

    const form = within(await screen.findByRole('form', { name: 'Ask for a session' }));
    await user.click(form.getByRole('button', { name: 'Ask for a session' }));
    expect(form.getByText('Give the reason for the session.')).toBeVisible();
    expect(api.sentTo(`POST ${SESSIONS}`)).toHaveLength(0);

    await user.type(form.getByRole('textbox', { name: 'Reason' }), 'Printing fails at the front desk');
    await user.selectOptions(form.getByRole('combobox', { name: 'For' }), '60 minutes');
    await user.click(form.getByRole('button', { name: 'Ask for a session' }));

    expect(await screen.findByText('Request sent. The lab admin sees it under Support access.')).toBeVisible();
    const sent = api.sentTo(`POST ${SESSIONS}`);
    expect(sent[0]?.body).toEqual({ scope: 'read-only', reason: 'Printing fails at the front desk', minutes: 60 });
    expect(sent[0]?.headers.get('Idempotency-Key')).toBeTruthy();
    expect(await screen.findByText('Waiting for the lab')).toBeVisible();
    expect(screen.getByRole('button', { name: 'Withdraw' })).toBeVisible();
  });

  it('open the lab in a new tab once the lab admin approves', async () => {
    const api = fakeApi({
      ...labReplies(json({ items: [active] })),
      [`PUT ${SESSIONS}/${SESSION_ID}/entry`]: json({ url: ENTRY_URL, expiresAt: '2026-12-18T04:41:00Z' }),
    });
    const tab = { go: vi.fn(), close: vi.fn() };
    vi.spyOn(browser, 'openTab').mockReturnValue(tab);
    const { user } = renderApp(`/labs/${sharmaDiagnostics.id}`);

    expect(await screen.findByText(/Ends at/)).toBeVisible();
    await user.click(screen.getByRole('button', { name: 'Open the lab' }));

    await vi.waitFor(() => {
      expect(tab.go).toHaveBeenCalledWith(ENTRY_URL);
    });
    expect(api.sentTo(`PUT ${SESSIONS}/${SESSION_ID}/entry`)).toHaveLength(1);
    expect(tab.close).not.toHaveBeenCalled();
  });

  it('close the new tab when the session is no longer active', async () => {
    fakeApi({
      ...labReplies(json({ items: [active] })),
      [`PUT ${SESSIONS}/${SESSION_ID}/entry`]: problem(422, 'SAAS_SUPPORT_SESSION_NOT_ACTIVE'),
    });
    const tab = { go: vi.fn(), close: vi.fn() };
    vi.spyOn(browser, 'openTab').mockReturnValue(tab);
    const { user } = renderApp(`/labs/${sharmaDiagnostics.id}`);

    await user.click(await screen.findByRole('button', { name: 'Open the lab' }));

    expect(
      await screen.findByText("The support session isn't active. It may not be approved yet, or it has ended."),
    ).toBeVisible();
    expect(tab.close).toHaveBeenCalled();
    expect(tab.go).not.toHaveBeenCalled();
  });
});
