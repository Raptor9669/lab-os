import { screen, waitFor, within } from '@testing-library/react';
import { fakeApi, json } from '../test/fake-api';
import {
  adminSession,
  deskSession,
  ENTITLEMENTS_PATH,
  lisEntitlements,
  patient,
  patientRecord,
  SESSION_PATH,
  signedIn,
  signedOut,
} from '../test/fixtures';
import { renderApp } from '../test/render-app';

const twoLabs = {
  ...deskSession,
  memberships: [
    { tenantId: '11111111-1111-4111-8111-111111111111', tenantName: 'North Lab' },
    { tenantId: '22222222-2222-4222-8222-222222222222', tenantName: 'South Lab' },
  ],
  permissions: [],
};

const noPatientIndex = { features: [], limits: [{ key: 'platform.users', value: 3 }] };
const NOT_IN_PLAN = "Your lab's plan doesn't include this. Ask your lab admin about upgrading.";

describe('signing in', () => {
  it('sends someone signed out to sign in, remembering the screen they wanted', async () => {
    fakeApi(signedOut());

    const { leaveFor } = renderApp(`/patients/${patient.id}`);

    await waitFor(() => {
      expect(leaveFor).toHaveBeenCalledWith('/oauth2/authorization/staff');
    });
    expect(screen.getByText('Taking you to sign in…')).toBeInTheDocument();
    expect(sessionStorage.getItem('labos.returnPath')).toBe(`/patients/${patient.id}`);
  });

  it('returns to that screen once signed in', async () => {
    sessionStorage.setItem('labos.returnPath', `/patients/${patient.id}`);
    fakeApi({
      ...signedIn(),
      ...patientRecord(),
    });

    renderApp('/');

    expect(await screen.findByRole('heading', { name: 'Asha Verma' })).toBeInTheDocument();
    expect(window.location.pathname).toBe(`/patients/${patient.id}`);
  });

  it('explains a failed sign-in instead of sending the browser round again', async () => {
    fakeApi(signedOut());

    const { user, leaveFor } = renderApp('/?sign-in=failed');

    expect(await screen.findByRole('heading', { name: "Sign-in didn't work" })).toBeInTheDocument();
    expect(leaveFor).not.toHaveBeenCalled();

    await user.click(screen.getByRole('button', { name: 'Sign in again' }));
    expect(leaveFor).toHaveBeenCalledWith('/oauth2/authorization/staff?prompt=login');
  });

  it('asks for the authenticator when a sign-in had no second factor', async () => {
    fakeApi(signedOut());

    const { user, leaveFor } = renderApp('/?sign-in=second-factor');

    expect(await screen.findByRole('heading', { name: 'Sign in again with your authenticator' })).toBeInTheDocument();
    expect(leaveFor).not.toHaveBeenCalled();

    await user.click(screen.getByRole('button', { name: 'Sign in again' }));
    expect(leaveFor).toHaveBeenCalledWith('/oauth2/authorization/staff?prompt=login');
  });

  it('treats an unknown sign-in problem as no problem at all', async () => {
    fakeApi(signedOut());

    const { leaveFor } = renderApp('/?sign-in=anything');

    await waitFor(() => {
      expect(leaveFor).toHaveBeenCalledWith('/oauth2/authorization/staff');
    });
  });

  it('asks which lab to work for, then works for it', async () => {
    const api = fakeApi({
      ...signedIn({ ...twoLabs, current: undefined }),
      [`PUT ${SESSION_PATH}/tenant`]: json({
        ...twoLabs,
        current: { tenantId: '22222222-2222-4222-8222-222222222222', tenantName: 'South Lab', userId: 'u' },
        permissions: deskSession.permissions,
      }),
    });

    const { user } = renderApp('/');
    await user.click(await screen.findByRole('button', { name: 'South Lab' }));

    expect(await screen.findByRole('heading', { name: 'Find a patient' })).toBeInTheDocument();
    expect(screen.getByText('South Lab')).toBeInTheDocument();
    expect(api.sentTo(`GET ${ENTITLEMENTS_PATH}`)).toHaveLength(1);
    expect(api.sentTo(`PUT ${SESSION_PATH}/tenant`)[0]?.body).toEqual({
      tenantId: '22222222-2222-4222-8222-222222222222',
    });
    expect(api.sentTo(`PUT ${SESSION_PATH}/tenant`)[0]?.headers.get('X-XSRF-TOKEN')).toBe('desk-token');
  });

  beforeEach(() => {
    document.cookie = 'XSRF-TOKEN=desk-token';
  });
});

describe('the shell', () => {
  it('signs out at Keycloak too, so the next person must sign in', async () => {
    const keycloak = 'https://auth.example.in/realms/staff/protocol/openid-connect/logout?id_token_hint=x';
    const api = fakeApi({
      ...signedIn(),
      'POST /logout': json({ redirectUrl: keycloak }),
    });

    const { user, leaveFor } = renderApp('/patients');
    await user.click(await screen.findByRole('button', { name: 'Sign out' }));

    await waitFor(() => {
      expect(leaveFor).toHaveBeenCalledWith(keycloak);
    });
    expect(api.sentTo('POST /logout')).toHaveLength(1);
  });

  it('offers only what the user may do', async () => {
    fakeApi(signedIn({ ...deskSession, permissions: ['identity.patient.view'] }));

    const { user } = renderApp('/patients');

    expect(await screen.findByRole('link', { name: /Patients/ })).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: /New patient/ })).not.toBeInTheDocument();
    await user.keyboard('{F2}');
    expect(window.location.pathname).toBe('/patients');
  });

  it('groups the navigation by the work it belongs to, and opens it from a menu on a narrow screen', async () => {
    fakeApi(signedIn(adminSession));

    const { user } = renderApp('/patients');

    const navigation = within(await screen.findByRole('navigation', { name: 'Main' }));
    expect(
      within(navigation.getByRole('list', { name: 'Front desk' })).getByRole('link', { name: /Patients/ }),
    ).toBeVisible();
    expect(
      within(navigation.getByRole('list', { name: 'Lab setup' })).getByRole('link', { name: 'Staff' }),
    ).toBeVisible();
    const menu = screen.getByRole('button', { name: 'Menu' });
    expect(menu).toHaveAttribute('aria-expanded', 'false');
    await user.click(menu);
    expect(menu).toHaveAttribute('aria-expanded', 'true');
    await user.click(navigation.getByRole('link', { name: 'Staff' }));
    expect(menu).toHaveAttribute('aria-expanded', 'false');
    expect(navigation.getByRole('link', { name: 'Staff' })).toHaveAttribute('aria-current', 'page');
  });

  it('opens screens from the keyboard', async () => {
    fakeApi(signedIn());

    const { user } = renderApp('/patients');
    await screen.findByRole('heading', { name: 'Find a patient' });

    await user.keyboard('{F2}');
    expect(await screen.findByRole('heading', { name: 'Register a patient' })).toBeInTheDocument();
    expect(screen.getByRole('textbox', { name: 'Full name' })).toHaveFocus();

    await user.click(document.body);
    await user.keyboard('/');
    expect(await screen.findByRole('heading', { name: 'Find a patient' })).toBeInTheDocument();
    expect(screen.getByRole('textbox', { name: 'Patient ID, mobile number, ABHA or name' })).toHaveFocus();
  });

  it("hides what the lab's plan leaves out, and says so on its screens", async () => {
    fakeApi(signedIn(adminSession, noPatientIndex));

    renderApp('/catalogue');

    expect(await screen.findByText(NOT_IN_PLAN)).toBeInTheDocument();
    const navigation = within(screen.getByRole('navigation', { name: 'Main' }));
    expect(navigation.queryByRole('link', { name: 'Test catalogue' })).not.toBeInTheDocument();
    // The privacy kit's patients are in every plan, found by the ID the lab's own LIS gave them (ADR-036).
    expect(navigation.getByRole('link', { name: /Patients/ })).toBeInTheDocument();
  });

  it("reads the lab's entitlements once, and afresh for another lab", async () => {
    const north = { tenantId: '11111111-1111-4111-8111-111111111111', tenantName: 'North Lab', userId: 'u' };
    const south = { tenantId: '22222222-2222-4222-8222-222222222222', tenantName: 'South Lab', userId: 'u' };
    const inNorth = { ...twoLabs, current: north, permissions: deskSession.permissions };
    const api = fakeApi({
      ...signedIn(inNorth),
      [`GET ${ENTITLEMENTS_PATH}`]: [json(lisEntitlements), json(noPatientIndex)],
      [`PUT ${SESSION_PATH}/tenant`]: json({ ...inNorth, current: south }),
    });

    const { user } = renderApp('/patients');
    await screen.findByRole('heading', { name: 'Find a patient' });
    await user.keyboard('{F2}');
    await screen.findByRole('heading', { name: 'Register a patient' });
    expect(api.sentTo(`GET ${ENTITLEMENTS_PATH}`)).toHaveLength(1);

    await user.click(screen.getByRole('button', { name: 'Switch lab' }));
    await user.click(await screen.findByRole('button', { name: 'South Lab' }));

    // Without the patient index, registering asks for the patient's ID in the lab's own LIS.
    expect(await screen.findByRole('textbox', { name: /Patient's ID in your LIS/ })).toBeInTheDocument();
    expect(api.sentTo(`GET ${ENTITLEMENTS_PATH}`)).toHaveLength(2);
  });

  it('speaks Hindi when asked, and remembers', async () => {
    fakeApi(signedIn());

    const { user } = renderApp('/patients');
    await user.selectOptions(await screen.findByRole('combobox', { name: 'Language' }), 'hi');

    expect(await screen.findByRole('heading', { name: 'मरीज़ खोजें' })).toBeInTheDocument();
    expect(localStorage.getItem('labos.language')).toBe('hi');
    expect(document.documentElement.lang).toBe('hi');
  });

  it('shows a page that does not exist as such', async () => {
    fakeApi(signedIn());

    renderApp('/no-such-screen');

    expect(await screen.findByRole('heading', { name: 'Page not found' })).toBeInTheDocument();
  });
});
