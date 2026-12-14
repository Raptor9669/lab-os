import { OPS_SIGN_IN_AFRESH_PATH, OPS_SIGN_IN_PATH } from '@labos/api-client';
import { screen } from '@testing-library/react';
import { fakeApi, json, problem } from '../test/fake-api';
import { firstPage, LABS_PATH, OPERATOR_SESSION_PATH, signedIn } from '../test/fixtures';
import { renderApp } from '../test/render-app';

describe('the ops console', () => {
  it('sends someone not signed in to the ops realm, and back to the screen they asked for', async () => {
    fakeApi({ [`GET ${OPERATOR_SESSION_PATH}`]: problem(401, 'PLATFORM_NOT_SIGNED_IN') });

    const { leaveFor } = renderApp('/labs/new');

    await vi.waitFor(() => {
      expect(leaveFor).toHaveBeenCalledWith(OPS_SIGN_IN_PATH);
    });
    expect(sessionStorage.getItem('labos.ops.returnPath')).toBe('/labs/new');
  });

  it('explains a sign-in without a second factor, and signs in again with every factor', async () => {
    fakeApi({ [`GET ${OPERATOR_SESSION_PATH}`]: problem(401, 'PLATFORM_NOT_SIGNED_IN') });

    const { user, leaveFor } = renderApp('/?sign-in=second-factor');
    await user.click(await screen.findByRole('button', { name: 'Sign in again' }));

    expect(screen.getByRole('heading', { name: 'Sign in again with your authenticator' })).toBeVisible();
    expect(leaveFor).toHaveBeenCalledWith(OPS_SIGN_IN_AFRESH_PATH);
    expect(leaveFor).not.toHaveBeenCalledWith(OPS_SIGN_IN_PATH);
  });

  it('opens on the labs for a signed-in operator', async () => {
    fakeApi({ [`GET ${OPERATOR_SESSION_PATH}`]: signedIn(), [`GET ${LABS_PATH}`]: json(firstPage) });

    renderApp('/');

    expect(await screen.findByRole('heading', { level: 1, name: 'Labs' })).toBeVisible();
    expect(screen.getByText('Signed in as Omkar Operator')).toBeVisible();
    const navigation = screen.getByRole('navigation', { name: 'Main' });
    expect(navigation).toHaveTextContent('Set up a lab');
  });
});
