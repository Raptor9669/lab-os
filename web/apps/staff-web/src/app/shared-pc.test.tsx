import type { ThisDevice } from '@labos/api-client/platform';
import { act, screen, waitFor } from '@testing-library/react';
import { fakeApi, json, problem } from '../test/fake-api';
import {
  deskSession,
  ENTITLEMENTS_PATH,
  lisEntitlements,
  SESSION_PATH,
  signedIn,
  THIS_DEVICE_PATH,
} from '../test/fixtures';
import { renderApp } from '../test/render-app';

// An invented shared PC, and the invented staff on shift at it.
const PC: ThisDevice = { id: '6e7f8091-a2b3-4c4d-9e5f-708192a3b405', name: 'Front desk PC 1', shifts: [] };
const DESK_SHIFT = {
  shiftId: '7f8091a2-b3c4-4d5e-8f60-8192a3b4c506',
  displayName: deskSession.displayName,
  triesLeft: 5,
};
const LOCKED_SHIFT = { shiftId: '8091a2b3-c4d5-4e6f-9071-92a3b4c5d607', displayName: 'Other Tester', triesLeft: 0 };
const YOUR_SHIFT = { shiftId: DESK_SHIFT.shiftId, endsAt: '2026-12-17T14:30:00Z', fromThisSignIn: true };
const KEYCLOAK_SIGN_OUT = 'https://auth.example.in/realms/staff/protocol/openid-connect/logout?id_token_hint=x';

const signedOutAt = (device: ThisDevice | ThisDevice[]) => ({
  [`GET ${SESSION_PATH}`]: problem(401, 'PLATFORM_NOT_SIGNED_IN'),
  [`GET ${ENTITLEMENTS_PATH}`]: json(lisEntitlements),
  [`GET ${THIS_DEVICE_PATH}`]: Array.isArray(device) ? device.map((each) => json(each)) : json(device),
});

describe('a shared PC (ADR-060)', () => {
  beforeEach(() => {
    document.cookie = 'XSRF-TOKEN=desk-token';
  });

  it('[REQ-SEC-009] shows who is on shift when nobody is signed in, and switches back to them with their PIN alone', async () => {
    const api = fakeApi({
      ...signedOutAt([
        { ...PC, shifts: [DESK_SHIFT, LOCKED_SHIFT] },
        {
          ...PC,
          shifts: [DESK_SHIFT, LOCKED_SHIFT],
          yourShift: { ...YOUR_SHIFT, fromThisSignIn: false },
          pinSession: true,
        },
      ]),
      [`POST ${THIS_DEVICE_PATH}/unlock`]: json(deskSession),
    });

    const { user, leaveFor } = renderApp('/patients');

    expect(await screen.findByRole('heading', { name: 'Who is working?' })).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Other Tester' }));
    expect(screen.getByText(/Too many wrong PINs for Other Tester/)).toBeInTheDocument();
    expect(screen.queryByLabelText(/^PIN for/)).not.toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: deskSession.displayName }));
    await user.type(screen.getByLabelText(`PIN for ${deskSession.displayName}`), '48a0317');
    await user.click(screen.getByRole('button', { name: `Switch to ${deskSession.displayName}` }));

    expect(await screen.findByText(`Signed in as ${deskSession.displayName}`)).toBeInTheDocument();
    expect(api.sentTo(`POST ${THIS_DEVICE_PATH}/unlock`)[0]?.body).toEqual({
      shiftId: DESK_SHIFT.shiftId,
      pin: '480317',
    });
    expect(api.sentTo(`POST ${THIS_DEVICE_PATH}/unlock`)[0]?.headers.get('X-XSRF-TOKEN')).toBe('desk-token');
    expect(await screen.findByRole('button', { name: 'Switch user' })).toBeInTheDocument();
    // A PIN session can't set a PIN, so nothing asks for one.
    expect(screen.queryByRole('heading', { name: /is a shared PC/ })).not.toBeInTheDocument();
    expect(leaveFor).not.toHaveBeenCalled();
  });

  it('[REQ-SEC-009] says how many tries a wrong PIN leaves', async () => {
    fakeApi({
      ...signedOutAt([
        { ...PC, shifts: [{ ...DESK_SHIFT, triesLeft: 4 }] },
        { ...PC, shifts: [{ ...DESK_SHIFT, triesLeft: 1 }] },
      ]),
      [`POST ${THIS_DEVICE_PATH}/unlock`]: problem(400, 'PLATFORM_PIN_WRONG', [{ field: 'pin', code: 'Wrong' }]),
    });

    const { user } = renderApp('/');
    const pin = await screen.findByLabelText(`PIN for ${deskSession.displayName}`);
    await user.type(pin, '111112');
    await user.click(screen.getByRole('button', { name: `Switch to ${deskSession.displayName}` }));

    expect(await screen.findByText('That PIN is wrong. 1 try left before it locks.')).toBeInTheDocument();
    expect(pin).toHaveValue('');
  });

  it('goes to sign in when nobody is on shift, and signs someone else in afresh', async () => {
    fakeApi(signedOutAt({ ...PC, shifts: [] }));
    const { leaveFor } = renderApp('/');
    await waitFor(() => {
      expect(leaveFor).toHaveBeenCalledWith('/oauth2/authorization/staff');
    });
  });

  it('asks Keycloak for every factor when someone else signs in', async () => {
    fakeApi(signedOutAt({ ...PC, shifts: [DESK_SHIFT] }));
    const { user, leaveFor } = renderApp('/');
    await user.click(await screen.findByRole('button', { name: 'Sign in as someone else' }));
    expect(leaveFor).toHaveBeenCalledWith('/oauth2/authorization/staff?prompt=login');
  });

  it('[REQ-SEC-009] asks for a PIN after a full sign-in there, and then offers to switch user', async () => {
    const api = fakeApi({
      ...signedIn(),
      [`GET ${THIS_DEVICE_PATH}`]: [
        json({ ...PC, pinSession: false }),
        json({ ...PC, shifts: [DESK_SHIFT], yourShift: YOUR_SHIFT, pinSession: false }),
      ],
      [`PUT ${THIS_DEVICE_PATH}/shift`]: [
        problem(400, 'PLATFORM_PIN_INVALID', [{ field: 'pin', code: 'Weak' }]),
        json(YOUR_SHIFT),
      ],
    });

    const { user } = renderApp('/patients');
    expect(await screen.findByRole('heading', { name: 'Front desk PC 1 is a shared PC' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Switch user' })).not.toBeInTheDocument();

    await user.type(screen.getByLabelText('New PIN'), '123456');
    await user.type(screen.getByLabelText('Type it again'), '123457');
    await user.click(screen.getByRole('button', { name: 'Set PIN' }));
    expect(screen.getByText('The two PINs are different.')).toBeInTheDocument();
    expect(api.sentTo(`PUT ${THIS_DEVICE_PATH}/shift`)).toHaveLength(0);

    await user.clear(screen.getByLabelText('Type it again'));
    await user.type(screen.getByLabelText('Type it again'), '123456');
    await user.click(screen.getByRole('button', { name: 'Set PIN' }));
    expect(await screen.findByText('Choose a PIN that is harder to guess.')).toBeInTheDocument();

    for (const label of ['New PIN', 'Type it again']) {
      await user.clear(screen.getByLabelText(label));
      await user.type(screen.getByLabelText(label), '480317');
    }
    await user.click(screen.getByRole('button', { name: 'Set PIN' }));

    expect(await screen.findByText(/^PIN set\./)).toBeInTheDocument();
    act(() => {
      window.history.pushState(null, '', '/patients/new');
    });
    expect(await screen.findByRole('heading', { name: 'Register a patient' })).toBeInTheDocument();
    expect(screen.queryByText(/^PIN set\./)).not.toBeInTheDocument();
    expect(api.sentTo(`PUT ${THIS_DEVICE_PATH}/shift`)[1]?.body).toEqual({ pin: '480317' });
    expect(await screen.findByRole('button', { name: 'Switch user' })).toBeInTheDocument();
  });

  it('[REQ-SEC-009] switching user keeps the shift, and signing out ends it first', async () => {
    const api = fakeApi({
      ...signedIn(),
      [`GET ${THIS_DEVICE_PATH}`]: json({ ...PC, shifts: [DESK_SHIFT], yourShift: YOUR_SHIFT, pinSession: false }),
      'POST /logout': json({ redirectUrl: KEYCLOAK_SIGN_OUT }),
      [`DELETE ${THIS_DEVICE_PATH}/shift`]: new Response(null, { status: 204 }),
    });

    const { user, leaveFor } = renderApp('/patients');
    await user.click(await screen.findByRole('button', { name: 'Switch user' }));
    await waitFor(() => {
      expect(leaveFor).toHaveBeenCalledWith(KEYCLOAK_SIGN_OUT);
    });
    expect(api.sentTo(`DELETE ${THIS_DEVICE_PATH}/shift`)).toHaveLength(0);

    await user.click(screen.getByRole('button', { name: 'Sign out' }));
    await waitFor(() => {
      expect(api.sentTo('POST /logout')).toHaveLength(2);
    });
    expect(api.sentTo(`DELETE ${THIS_DEVICE_PATH}/shift`)).toHaveLength(1);
    const order = api.sent.map((request) => `${request.method} ${request.path}`);
    expect(order.lastIndexOf(`DELETE ${THIS_DEVICE_PATH}/shift`)).toBeLessThan(order.lastIndexOf('POST /logout'));
  });

  it('[REQ-SEC-009] ends the shift on signing out even before the PC has answered', async () => {
    let answer: (reply: Response) => void = () => undefined;
    const api = fakeApi({
      ...signedIn(),
      [`GET ${THIS_DEVICE_PATH}`]: () =>
        new Promise<Response>((resolve) => {
          answer = resolve;
        }),
      'POST /logout': json({ redirectUrl: KEYCLOAK_SIGN_OUT }),
      [`DELETE ${THIS_DEVICE_PATH}/shift`]: new Response(null, { status: 204 }),
    });

    const { user, leaveFor } = renderApp('/patients');
    await user.click(await screen.findByRole('button', { name: 'Sign out' }));
    answer(json({ ...PC, shifts: [DESK_SHIFT], yourShift: YOUR_SHIFT, pinSession: true }));

    await waitFor(() => {
      expect(leaveFor).toHaveBeenCalledWith(KEYCLOAK_SIGN_OUT);
    });
    expect(api.sentTo(`DELETE ${THIS_DEVICE_PATH}/shift`)).toHaveLength(1);
  });
});
