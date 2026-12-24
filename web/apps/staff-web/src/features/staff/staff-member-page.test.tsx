import type { StaffMember } from '@labos/api-client/platform';
import { screen, within } from '@testing-library/react';
import { fakeApi, json, problem } from '../../test/fake-api';
import {
  adminAccount,
  adminSession,
  deskMember,
  mainSite,
  registeredSignatory,
  signatoryMember,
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

  it('corrects their name against the version loaded, and never their email [REQ-PLAT-034]', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      ...oneSite,
      [`GET ${MEMBER_PATH}`]: json(deskMember),
      [`PUT ${MEMBER_PATH}/name`]: json({ ...deskMember, displayName: 'Corrected Tester', version: 4 }),
    });

    const { user } = renderApp(`/staff/${deskMember.id}`);
    const name = await screen.findByRole('textbox', { name: 'Name' });
    expect(name).toHaveValue(deskMember.displayName);
    expect(screen.getByRole('button', { name: 'Save name' })).toBeDisabled();
    await user.clear(name);
    await user.type(name, 'Corrected Tester ');
    await user.click(screen.getByRole('button', { name: 'Save name' }));

    expect(await screen.findByRole('heading', { name: 'Corrected Tester', level: 1 })).toBeVisible();
    expect(screen.getByText('The name is saved.')).toBeVisible();
    const [sent] = api.sentTo(`PUT ${MEMBER_PATH}/name`);
    expect(sent?.body).toEqual({ displayName: 'Corrected Tester' });
    expect(sent?.headers.get('If-Match')).toBe('"3"');
    expect(screen.queryByRole('textbox', { name: /email/i })).toBeNull();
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

  it("records a signatory's registration, as the server keeps it, for the signatory engine", async () => {
    const path = `${STAFF_PATH}/${signatoryMember.id}`;
    const api = fakeApi({
      ...signedIn(adminSession),
      ...oneSite,
      [`GET ${path}`]: json(signatoryMember),
      [`PUT ${path}/profile`]: json(registeredSignatory),
    });

    const { user } = renderApp(`/staff/${signatoryMember.id}`);
    const form = await screen.findByRole('form', { name: 'Signatory registration' });
    await user.type(
      within(form).getByRole('textbox', { name: 'Name as registered with the council' }),
      ' Dr  Invented Signatory',
    );
    await user.click(within(form).getByRole('checkbox', { name: 'MD Pathology' }));
    await user.type(within(form).getByRole('textbox', { name: 'Council' }), 'Invented Medical Council');
    await user.type(within(form).getByRole('textbox', { name: 'Registration number' }), 'IMC/2011/0451');
    await user.type(within(form).getByLabelText('Valid until'), '2030-03-31');
    await user.click(within(form).getByRole('button', { name: 'Save the registration' }));

    // The saved profile is a new version of the account, so the form starts afresh from it.
    expect(
      await screen.findByText('The registration is saved. The signatory engine uses it from now on.'),
    ).toBeVisible();
    const saved = screen.getByRole('form', { name: 'Signatory registration' });
    expect(within(saved).getByRole('textbox', { name: 'Name as registered with the council' })).toHaveValue(
      'Dr Invented Signatory',
    );
    const [sent] = api.sentTo(`PUT ${path}/profile`);
    expect(sent?.headers.get('If-Match')).toBe('"2"');
    expect(sent?.body).toEqual({
      registeredName: ' Dr  Invented Signatory',
      qualifications: [{ degree: 'md', subject: 'pathology' }],
      councilRegistration: { council: 'Invented Medical Council', number: 'IMC/2011/0451', validUntil: '2030-03-31' },
    });
  });

  it('refuses a council without its registration number before sending, and a name the server refuses', async () => {
    const path = `${STAFF_PATH}/${signatoryMember.id}`;
    const api = fakeApi({
      ...signedIn(adminSession),
      ...oneSite,
      [`GET ${path}`]: json(signatoryMember),
      [`PUT ${path}/profile`]: problem(400, 'PLATFORM_STAFF_PROFILE_INVALID', [
        { field: 'registeredName', code: 'Size' },
      ]),
    });

    const { user } = renderApp(`/staff/${signatoryMember.id}`);
    const form = await screen.findByRole('form', { name: 'Signatory registration' });
    await user.type(within(form).getByRole('textbox', { name: 'Name as registered with the council' }), 'Dr Invented');
    await user.type(within(form).getByRole('textbox', { name: 'Council' }), 'Invented Medical Council');
    await user.click(within(form).getByRole('button', { name: 'Save the registration' }));

    expect(within(form).getByText(/Enter the registration number/)).toBeVisible();
    expect(api.sentTo(`PUT ${path}/profile`)).toHaveLength(0);
    await user.type(within(form).getByRole('textbox', { name: 'Registration number' }), 'IMC/0451');
    await user.click(within(form).getByRole('button', { name: 'Save the registration' }));

    expect(await within(form).findByText('Enter their name as registered, up to 100 characters.')).toBeVisible();
  });

  it('starts the registration afresh when someone else changed the account first', async () => {
    const path = `${STAFF_PATH}/${signatoryMember.id}`;
    fakeApi({
      ...signedIn(adminSession),
      ...oneSite,
      [`GET ${path}`]: [json(signatoryMember), json(registeredSignatory)],
      [`PUT ${path}/profile`]: problem(412, 'PLATFORM_STALE_VERSION'),
    });

    const { user } = renderApp(`/staff/${signatoryMember.id}`);
    const form = await screen.findByRole('form', { name: 'Signatory registration' });
    await user.type(within(form).getByRole('textbox', { name: 'Name as registered with the council' }), 'Dr Other');
    await user.click(within(form).getByRole('button', { name: 'Save the registration' }));
    await user.click(await within(form).findByRole('button', { name: 'Try again' }));

    const reloaded = await screen.findByRole('form', { name: 'Signatory registration' });
    expect(await within(reloaded).findByRole('textbox', { name: 'Name as registered with the council' })).toHaveValue(
      'Dr Invented Signatory',
    );
    expect(within(reloaded).getByRole('checkbox', { name: 'MD Pathology' })).toBeChecked();
  });

  it('shows the registration only of signatories, or of whoever has one', async () => {
    fakeApi({
      ...signedIn(adminSession),
      ...oneSite,
      [`GET ${MEMBER_PATH}`]: json(deskMember),
    });

    renderApp(`/staff/${deskMember.id}`);

    expect(await screen.findByRole('button', { name: 'Save the roles' })).toBeVisible();
    expect(screen.queryByRole('form', { name: 'Signatory registration' })).toBeNull();
  });
});
