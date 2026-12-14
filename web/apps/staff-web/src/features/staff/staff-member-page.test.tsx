import type { StaffMember } from '@labos/api-client/platform';
import { screen } from '@testing-library/react';
import { fakeApi, json, problem } from '../../test/fake-api';
import {
  adminAccount,
  adminSession,
  deskMember,
  mainSite,
  signedIn,
  SITES_PATH,
  STAFF_PATH,
} from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const MEMBER_PATH = `${STAFF_PATH}/${deskMember.id}`;
const oneSite = { [`GET ${SITES_PATH}`]: json({ items: [mainSite] }) };

describe('a staff member', () => {
  it('changes their roles against the version loaded', async () => {
    const technologist: StaffMember = { ...deskMember, roles: [{ role: 'technologist' }], version: 4 };
    const api = fakeApi({
      ...signedIn(adminSession),
      ...oneSite,
      [`GET ${MEMBER_PATH}`]: json(deskMember),
      [`PUT ${MEMBER_PATH}/roles`]: json(technologist),
    });

    const { user } = renderApp(`/staff/${deskMember.id}`);
    const save = await screen.findByRole('button', { name: 'Save the roles' });
    expect(save).toBeDisabled();
    await user.click(screen.getByRole('checkbox', { name: 'Front desk' }));
    await user.click(screen.getByRole('checkbox', { name: 'Technologist' }));
    await user.click(save);

    expect(await screen.findByText('The roles are saved. They apply from their next action.')).toBeVisible();
    expect(screen.getByRole('checkbox', { name: 'Technologist' })).toBeChecked();
    const [sent] = api.sentTo(`PUT ${MEMBER_PATH}/roles`);
    expect(sent?.headers.get('If-Match')).toBe('"3"');
    expect(sent?.body).toEqual({ roles: [{ role: 'technologist' }] });
  });

  it('loads the account again when someone else changed it first', async () => {
    const changed: StaffMember = { ...deskMember, roles: [{ role: 'accounts' }], version: 4 };
    fakeApi({
      ...signedIn(adminSession),
      ...oneSite,
      [`GET ${MEMBER_PATH}`]: [json(deskMember), json(changed)],
      [`PUT ${MEMBER_PATH}/roles`]: problem(412, 'PLATFORM_STALE_VERSION'),
    });

    const { user } = renderApp(`/staff/${deskMember.id}`);
    await user.click(await screen.findByRole('checkbox', { name: 'Technologist' }));
    await user.click(screen.getByRole('button', { name: 'Save the roles' }));
    await user.click(await screen.findByRole('button', { name: 'Try again' }));

    expect(await screen.findByRole('checkbox', { name: 'Accounts' })).toBeChecked();
    expect(screen.getByRole('checkbox', { name: 'Technologist' })).not.toBeChecked();
  });

  it('deactivates someone who has left, after a check, and reactivates them', async () => {
    const deactivated: StaffMember = { ...deskMember, status: 'deactivated', version: 4 };
    const api = fakeApi({
      ...signedIn(adminSession),
      ...oneSite,
      [`GET ${MEMBER_PATH}`]: json(deskMember),
      [`PUT ${MEMBER_PATH}/status`]: [json(deactivated), json({ ...deskMember, version: 5 })],
    });

    const { user } = renderApp(`/staff/${deskMember.id}`);
    await user.click(await screen.findByRole('button', { name: 'Deactivate' }));
    expect(screen.getByText(/Deactivate Farah Desk\? They lose access at once/)).toBeVisible();
    await user.click(screen.getByRole('button', { name: 'Yes, deactivate' }));

    expect(await screen.findByText('Farah Desk is deactivated.')).toBeVisible();
    expect(screen.getByText(/can't sign in to the lab\. Their roles are kept/)).toBeVisible();
    await user.click(screen.getByRole('button', { name: 'Reactivate' }));

    expect(await screen.findByText('Farah Desk is active again.')).toBeVisible();
    const [deactivation, reactivation] = api.sentTo(`PUT ${MEMBER_PATH}/status`);
    expect(deactivation?.headers.get('If-Match')).toBe('"3"');
    expect(deactivation?.body).toEqual({ status: 'deactivated' });
    expect(reactivation?.headers.get('If-Match')).toBe('"4"');
    expect(reactivation?.body).toEqual({ status: 'active' });
  });

  it("offers no way to deactivate the admin's own account", async () => {
    fakeApi({
      ...signedIn(adminSession),
      ...oneSite,
      [`GET ${STAFF_PATH}/${adminAccount.id}`]: json(adminAccount),
    });

    renderApp(`/staff/${adminAccount.id}`);

    expect(await screen.findByText('This is your own account. Another lab admin can deactivate it.')).toBeVisible();
    expect(screen.queryByRole('button', { name: 'Deactivate' })).toBeNull();
  });
});
