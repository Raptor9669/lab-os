import { screen, within } from '@testing-library/react';
import { fakeApi, json } from '../../test/fake-api';
import {
  adminAccount,
  adminSession,
  collectionCentre,
  deskMember,
  deskSession,
  mainSite,
  signedIn,
  SITES_PATH,
  STAFF_PATH,
} from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

describe('the staff', () => {
  it("lists everyone with their roles and status, and marks the admin's own account", async () => {
    fakeApi({
      ...signedIn(adminSession),
      [`GET ${SITES_PATH}`]: json({ items: [mainSite, collectionCentre] }),
      [`GET ${STAFF_PATH}`]: json({
        items: [
          adminAccount,
          { ...deskMember, roles: [{ role: 'front_desk', siteId: collectionCentre.id }, { role: 'accounts' }] },
          {
            ...deskMember,
            id: 'a0b1c2d3-e4f5-4a6b-8c7d-9e0f1a2b3c4d',
            displayName: 'Gita Gone',
            status: 'deactivated',
          },
        ],
      }),
    });

    renderApp('/staff');

    const own = (await screen.findByRole('link', { name: 'Admin Tester' })).closest('tr') as HTMLElement;
    expect(within(own).getByText('(You)')).toBeVisible();
    expect(within(own).getByText('Lab admin')).toBeVisible();
    const desk = screen.getByRole('link', { name: 'Farah Desk' }).closest('tr') as HTMLElement;
    expect(within(desk).getByText('Front desk (KOTH), Accounts')).toBeVisible();
    const gone = screen.getByRole('link', { name: 'Gita Gone' }).closest('tr') as HTMLElement;
    expect(within(gone).getByText('Deactivated')).toBeVisible();
    expect(screen.getByRole('link', { name: 'Add a staff member' })).toBeVisible();
  });

  it("is in the lab admin's navigation, and not the desk's", async () => {
    fakeApi({ ...signedIn(deskSession), [`GET /api/v1/identity/patients`]: json({ items: [] }) });

    renderApp('/staff');

    expect(await screen.findByText("You don't have permission to do this. Ask your lab admin.")).toBeVisible();
    expect(document.title).toBe('No permission · Lab OS');
    expect(within(screen.getByRole('navigation', { name: 'Main' })).queryByRole('link', { name: 'Staff' })).toBeNull();
  });
});
