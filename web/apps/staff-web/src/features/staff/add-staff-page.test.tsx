import { screen } from '@testing-library/react';
import type { UserEvent } from '@testing-library/user-event';
import { fakeApi, json, problem, unreachable } from '../../test/fake-api';
import {
  adminSession,
  collectionCentre,
  deskMember,
  mainSite,
  signedIn,
  SITES_PATH,
  STAFF_PATH,
} from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const oneSite = { [`GET ${SITES_PATH}`]: json({ items: [mainSite] }) };

async function fillIn(user: UserEvent) {
  await user.type(await screen.findByLabelText('Full name'), ' Farah Desk ');
  await user.type(screen.getByLabelText('Work email'), 'Farah@Demo.example');
}

describe('adding a staff member', () => {
  it('points out what to fill in before sending anything', async () => {
    const api = fakeApi({ ...signedIn(adminSession), ...oneSite });

    const { user } = renderApp('/staff/new');
    await user.type(await screen.findByLabelText('Work email'), 'farah@');
    await user.click(screen.getByRole('button', { name: 'Add' }));

    expect(screen.getByLabelText('Full name')).toHaveFocus();
    expect(screen.getByLabelText('Full name')).toHaveAccessibleDescription(
      expect.stringContaining('Fill this in.') as string,
    );
    expect(screen.getByLabelText('Work email')).toHaveAccessibleDescription(
      expect.stringContaining('Enter an email address') as string,
    );
    expect(screen.getByRole('group', { name: 'Roles' })).toHaveAccessibleDescription(
      expect.stringContaining('Choose at least one role.') as string,
    );
    expect(api.sentTo(`POST ${STAFF_PATH}`)).toHaveLength(0);
  });

  it('adds them once per attempt, with the same key on a retry, and opens their record', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      ...oneSite,
      [`POST ${STAFF_PATH}`]: [unreachable(), json({ ...deskMember, version: 1 }, 201)],
      [`GET ${STAFF_PATH}/${deskMember.id}`]: json({ ...deskMember, version: 1 }),
    });

    const { user } = renderApp('/staff/new');
    await fillIn(user);
    await user.click(screen.getByRole('checkbox', { name: 'Front desk' }));
    expect(screen.getByRole('checkbox', { name: 'Front desk' })).toHaveAccessibleDescription(
      'Registers patients, takes their consent and records their requests.',
    );
    await user.click(screen.getByRole('button', { name: 'Add' }));
    expect(await screen.findByText(/Can't reach Lab OS/)).toBeVisible();
    await user.click(screen.getByRole('button', { name: 'Add' }));

    expect(await screen.findByRole('heading', { level: 1, name: 'Farah Desk' })).toBeVisible();
    expect(screen.getByText(/Farah Desk is added\. They'll get an email to set a password/)).toBeVisible();
    const [first, retry] = api.sentTo(`POST ${STAFF_PATH}`);
    expect(retry?.headers.get('Idempotency-Key')).toBe(first?.headers.get('Idempotency-Key'));
    expect(first?.body).toEqual({
      displayName: 'Farah Desk',
      email: 'farah@demo.example',
      roles: [{ role: 'front-desk' }],
    });
  });

  it('with more than one site, gives a role for one site or for every site', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${SITES_PATH}`]: json({ items: [mainSite, collectionCentre] }),
      [`POST ${STAFF_PATH}`]: json(deskMember, 201),
      [`GET ${STAFF_PATH}/${deskMember.id}`]: json(deskMember),
    });

    const { user } = renderApp('/staff/new');
    await fillIn(user);
    await user.click(screen.getByRole('checkbox', { name: 'Front desk at Demo Diagnostics, Kothrud' }));
    await user.click(screen.getByRole('checkbox', { name: 'Accounts at every site' }));
    expect(screen.getByRole('checkbox', { name: 'Accounts at Demo Diagnostics, Kothrud' })).toBeDisabled();
    expect(screen.getByRole('checkbox', { name: 'Lab admin at Demo Diagnostics, Kothrud' })).toBeDisabled();
    await user.click(screen.getByRole('button', { name: 'Add' }));

    await screen.findByRole('heading', { level: 1, name: 'Farah Desk' });
    expect(api.sentTo(`POST ${STAFF_PATH}`)[0]?.body).toMatchObject({
      roles: [{ role: 'front-desk', siteId: collectionCentre.id }, { role: 'accounts' }],
    });
  });

  it('shows someone already on staff at their email', async () => {
    fakeApi({
      ...signedIn(adminSession),
      ...oneSite,
      [`POST ${STAFF_PATH}`]: problem(422, 'PLATFORM_STAFF_MEMBER_EXISTS'),
    });

    const { user } = renderApp('/staff/new');
    await fillIn(user);
    await user.click(screen.getByRole('checkbox', { name: 'Front desk' }));
    await user.click(screen.getByRole('button', { name: 'Add' }));

    await vi.waitFor(() => {
      expect(screen.getByLabelText('Work email')).toHaveFocus();
    });
    expect(screen.getByLabelText('Work email')).toHaveAccessibleDescription(
      expect.stringContaining("That person is already on the lab's staff.") as string,
    );
  });

  it('explains a plan that has no room for another active account', async () => {
    fakeApi({
      ...signedIn(adminSession),
      ...oneSite,
      [`POST ${STAFF_PATH}`]: problem(422, 'PLATFORM_PLAN_LIMIT_REACHED'),
    });

    const { user } = renderApp('/staff/new');
    await fillIn(user);
    await user.click(screen.getByRole('checkbox', { name: 'Front desk' }));
    await user.click(screen.getByRole('button', { name: 'Add' }));

    expect(await screen.findByText(/Deactivate someone who has left/)).toBeVisible();
  });
});
