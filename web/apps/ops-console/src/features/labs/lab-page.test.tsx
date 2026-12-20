import type { Lab } from '@labos/api-client/saas';
import { screen } from '@testing-library/react';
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

const LAB_PATH = `${LABS_PATH}/${sharmaDiagnostics.id}`;

describe('a lab', () => {
  it('shows the plan it is on, and moves it to another', async () => {
    const onGrowth: Lab = {
      ...sharmaDiagnostics,
      plan: { plan: 'growth', version: 3, effectiveFrom: '2026-12-14T06:00:00Z', renewsOn: '2027-12-14' },
    };
    const api = fakeApi({
      [`GET ${OPERATOR_SESSION_PATH}`]: signedIn(),
      [`GET ${LAB_PATH}`]: json(sharmaDiagnostics),
      [`GET ${PLANS_PATH}`]: json(plans),
      ...quietLab(sharmaDiagnostics.id),
      [`PUT ${LAB_PATH}/plan`]: json(onGrowth),
    });

    const { user } = renderApp(`/labs/${sharmaDiagnostics.id}`);

    expect(await screen.findByText(/On starter, version 1, since/)).toBeVisible();
    expect(screen.getByText('Renews on 14-12-2027.')).toBeVisible();
    expect(screen.getByText('Sharma Diagnostics Private Limited')).toBeVisible();
    await user.selectOptions(await screen.findByLabelText('Move to'), 'growth, tier 2');
    await user.click(screen.getByRole('button', { name: 'Change the plan' }));

    expect(await screen.findByText(/On growth, version 3, since/)).toBeVisible();
    expect(screen.getByText('The plan is changed.')).toBeVisible();
    expect(api.sentTo(`PUT ${LAB_PATH}/plan`)[0]?.body).toEqual({ plan: 'growth' });
  });

  it('records a renewal, and says when the paid term has ended [REQ-SAAS-012]', async () => {
    const plan = { plan: 'starter', version: 1, effectiveFrom: '2025-12-14T06:00:00Z', renewsOn: '2026-01-31' };
    const ended: Lab = { ...sharmaDiagnostics, plan };
    const renewed: Lab = { ...sharmaDiagnostics, plan: { ...plan, renewsOn: '2031-01-31' } };
    const api = fakeApi({
      [`GET ${OPERATOR_SESSION_PATH}`]: signedIn(),
      [`GET ${LAB_PATH}`]: json(ended),
      [`GET ${PLANS_PATH}`]: json(plans),
      ...quietLab(sharmaDiagnostics.id),
      [`PUT ${LAB_PATH}/renewal`]: json(renewed),
    });
    const { user } = renderApp(`/labs/${sharmaDiagnostics.id}`);

    expect(await screen.findByText(/^The paid term ended on 31-01-2026\./)).toBeVisible();
    await user.type(screen.getByLabelText(/Paid until/), '31-01-2026');
    await user.click(screen.getByRole('button', { name: 'Record renewal' }));
    expect(
      await screen.findByText('Enter a date after today and after the current term, as DD-MM-YYYY.'),
    ).toBeVisible();
    expect(api.sentTo(`PUT ${LAB_PATH}/renewal`)).toHaveLength(0);

    await user.clear(screen.getByLabelText(/Paid until/));
    await user.type(screen.getByLabelText(/Paid until/), '31-01-2031');
    await user.click(screen.getByRole('button', { name: 'Record renewal' }));

    expect(await screen.findByText('The renewal is recorded.')).toBeVisible();
    expect(screen.getByText('Renews on 31-01-2031.')).toBeVisible();
    expect(api.sentTo(`PUT ${LAB_PATH}/renewal`)[0]?.body).toEqual({ renewsOn: '2031-01-31' });
  });

  it('shows a move waiting for renewal', async () => {
    const moving: Lab = {
      ...sharmaDiagnostics,
      plan: {
        plan: 'growth',
        version: 3,
        effectiveFrom: '2026-12-14T06:00:00Z',
        renewsOn: '2027-12-14',
        next: { plan: 'starter', version: 1, effectiveFrom: '2027-12-13T18:30:00Z' },
      },
    };
    fakeApi({
      [`GET ${OPERATOR_SESSION_PATH}`]: signedIn(),
      [`GET ${LAB_PATH}`]: json(moving),
      [`GET ${PLANS_PATH}`]: json(plans),
      ...quietLab(sharmaDiagnostics.id),
    });

    renderApp(`/labs/${sharmaDiagnostics.id}`);

    expect(await screen.findByText(/Moves to starter, version 1, on 14-12-2027/)).toBeVisible();
  });
});
