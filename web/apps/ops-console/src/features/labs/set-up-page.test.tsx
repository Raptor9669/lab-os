import { screen } from '@testing-library/react';
import type { UserEvent } from '@testing-library/user-event';
import { fakeApi, json, problem, unreachable } from '../../test/fake-api';
import { LABS_PATH, OPERATOR_SESSION_PATH, plans, PLANS_PATH, sharmaDiagnostics, signedIn } from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const LAB_PATH = `${LABS_PATH}/${sharmaDiagnostics.id}`;

async function fillIn(user: UserEvent) {
  await user.type(await screen.findByLabelText('Address'), 'sharma-diagnostics');
  await user.type(screen.getByLabelText('Registered name'), 'Sharma Diagnostics Private Limited');
  await user.type(screen.getByLabelText('Name staff and patients see'), 'Sharma Diagnostics');
  await user.type(screen.getByLabelText('Site name'), 'Sharma Diagnostics, Main Road');
  await user.type(screen.getByLabelText('State or union territory'), 'IN-MH');
  await user.type(screen.getByLabelText('PIN code'), '411001');
  await user.type(screen.getByLabelText('Full name'), 'Asha Admin');
  await user.type(screen.getByLabelText('Email'), 'asha@sharma.example');
}

describe('setting up a lab', () => {
  it('points out what to fix before sending anything', async () => {
    const api = fakeApi({ [`GET ${OPERATOR_SESSION_PATH}`]: signedIn(), [`GET ${PLANS_PATH}`]: json(plans) });

    const { user } = renderApp('/labs/new');
    await user.type(await screen.findByLabelText('Address'), 'Sharma Diagnostics');
    await user.type(screen.getByLabelText('PIN code'), '011001');
    await user.click(screen.getByRole('button', { name: 'Set up the lab' }));

    expect(screen.getByLabelText('Address')).toHaveFocus();
    expect(screen.getByLabelText('Address')).toHaveAccessibleDescription(
      expect.stringContaining('Use lower-case letters, digits and hyphens') as string,
    );
    expect(screen.getByLabelText('PIN code')).toHaveAccessibleDescription('Enter the 6-digit PIN code.');
    expect(screen.getByLabelText('Registered name')).toHaveAccessibleDescription(
      expect.stringContaining('Fill this in.') as string,
    );
    expect(api.sentTo(`POST ${LABS_PATH}`)).toHaveLength(0);
  });

  it('sends the lab once per attempt, the same key on a retry, and opens it when it is set up', async () => {
    const api = fakeApi({
      [`GET ${OPERATOR_SESSION_PATH}`]: signedIn(),
      [`GET ${PLANS_PATH}`]: json(plans),
      [`POST ${LABS_PATH}`]: [unreachable(), json(sharmaDiagnostics, 201)],
      [`GET ${LAB_PATH}`]: json(sharmaDiagnostics),
    });

    const { user } = renderApp('/labs/new');
    await fillIn(user);
    await user.selectOptions(screen.getByLabelText('Plan'), 'growth, tier 2');
    expect(screen.getByLabelText('Plan')).toHaveAccessibleDescription('Includes: identity.patients');
    await user.click(screen.getByRole('button', { name: 'Set up the lab' }));
    expect(await screen.findByText(/Can't reach Lab OS/)).toBeVisible();
    await user.click(screen.getByRole('button', { name: 'Set up the lab' }));

    expect(await screen.findByRole('heading', { level: 1, name: 'Sharma Diagnostics' })).toBeVisible();
    expect(screen.getByText(/is set up\. Its lab admin has been invited/)).toBeVisible();
    const [first, retry] = api.sentTo(`POST ${LABS_PATH}`);
    expect(retry?.headers.get('Idempotency-Key')).toBe(first?.headers.get('Idempotency-Key'));
    expect(first?.body).toMatchObject({
      slug: 'sharma-diagnostics',
      site: { code: 'MAIN', stateCode: 'IN-MH', pincode: '411001' },
      admin: { displayName: 'Asha Admin', email: 'asha@sharma.example' },
      plan: 'growth',
    });
  });

  it('shows a taken address at the address, for the operator to change', async () => {
    fakeApi({
      [`GET ${OPERATOR_SESSION_PATH}`]: signedIn(),
      [`GET ${PLANS_PATH}`]: json(plans),
      [`POST ${LABS_PATH}`]: problem(422, 'PLATFORM_TENANT_SLUG_TAKEN'),
    });

    const { user } = renderApp('/labs/new');
    await fillIn(user);
    await user.click(screen.getByRole('button', { name: 'Set up the lab' }));

    await vi.waitFor(() => {
      expect(screen.getByLabelText('Address')).toHaveFocus();
    });
    expect(screen.getByLabelText('Address')).toHaveAccessibleDescription(
      expect.stringContaining('That lab address is already taken.') as string,
    );
    expect(screen.queryByRole('alert')).toBeNull();
  });
});
