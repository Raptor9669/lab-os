import type { StaffMember, StaffRegistrationList, Training } from '@labos/api-client/platform';
import { screen, within } from '@testing-library/react';
import { fakeApi, json, problem } from '../../test/fake-api';
import { adminSession, deskMember, mainSite, signedIn, SITES_PATH, STAFF_PATH } from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const REGISTRATIONS_PATH = '/api/v1/platform/staff-registrations';

// Invented staff, registrations and training.
const technologist: StaffMember = {
  ...deskMember,
  displayName: 'Tara Technologist',
  roles: [{ role: 'technologist' }],
};
const MEMBER_PATH = `${STAFF_PATH}/${technologist.id}`;
const course: Training = {
  id: '0a1b2c3d-4e5f-4a6b-8c7d-8e9f0a1b2c3d',
  title: 'Quality control basics',
  provider: 'Invented Institute',
  completedOn: '2026-11-20',
  minutes: 90,
  recordedAt: '2026-12-01T05:00:00Z',
  recordedByName: 'Admin Tester',
};
const standings: StaffRegistrationList = {
  minutesNeeded: 900,
  items: [
    {
      userId: '7f8091a2-b3c4-4d5e-8f60-8192a3b4c5d6',
      displayName: 'Dr Invented Signatory',
      technologist: false,
      council: { standing: 'valid' },
      minutesInYear: 0,
    },
    {
      userId: technologist.id,
      displayName: technologist.displayName,
      technologist: true,
      ncahp: { standing: 'expiring', validUntil: '2027-01-31' },
      minutesInYear: 899,
    },
  ],
};
const base = { ...signedIn(adminSession), [`GET ${SITES_PATH}`]: json({ items: [mainSite] }) };

describe('technologist registrations and training', () => {
  beforeEach(() => {
    document.cookie = 'XSRF-TOKEN=admin-token';
  });

  it('[REQ-PLAT-029] the lab admin records a registration against the version loaded', async () => {
    const registered: StaffMember = {
      ...technologist,
      version: 4,
      ncahpRegistration: { number: 'INV/2027/14', validUntil: '2031-12-31' },
    };
    const api = fakeApi({
      ...base,
      [`GET ${MEMBER_PATH}`]: json(technologist),
      [`GET ${MEMBER_PATH}/training`]: json({ items: [], minutesInYear: 0, minutesNeeded: 900 }),
      [`PUT ${MEMBER_PATH}/ncahp-registration`]: [
        problem(400, 'PLATFORM_STAFF_REGISTRATION_INVALID', [{ field: 'number', code: 'Format' }]),
        json(registered),
      ],
    });
    const { user } = renderApp(`/staff/${technologist.id}`);

    const form = await screen.findByRole('form', { name: 'Technologist registration' });
    await user.type(within(form).getByRole('textbox', { name: /Registration number/ }), '#14');
    await user.type(within(form).getByLabelText(/Valid until/), '2031-12-31');
    await user.click(within(form).getByRole('button', { name: 'Save the registration' }));
    expect(await within(form).findByText(/starting with a letter or digit/)).toBeVisible();
    await user.clear(within(form).getByRole('textbox', { name: /Registration number/ }));
    await user.type(within(form).getByRole('textbox', { name: /Registration number/ }), 'INV/2027/14');
    await user.click(within(form).getByRole('button', { name: 'Save the registration' }));

    expect(await screen.findByText('The registration is saved.')).toBeVisible();
    const sent = api.sentTo(`PUT ${MEMBER_PATH}/ncahp-registration`)[1];
    expect(sent?.headers.get('If-Match')).toBe('"3"');
    expect(sent?.body).toEqual({ number: 'INV/2027/14', validUntil: '2031-12-31' });
  });

  it('[REQ-PLAT-029] says a registration saved again unchanged is saved', async () => {
    const registered: StaffMember = {
      ...technologist,
      ncahpRegistration: { number: 'INV/2027/14', validUntil: '2031-12-31' },
    };
    fakeApi({
      ...base,
      [`GET ${MEMBER_PATH}`]: json(registered),
      [`GET ${MEMBER_PATH}/training`]: json({ items: [], minutesInYear: 0, minutesNeeded: 900 }),
      [`PUT ${MEMBER_PATH}/ncahp-registration`]: json(registered),
    });
    const { user } = renderApp(`/staff/${technologist.id}`);

    await user.click(await screen.findByRole('button', { name: 'Save the registration' }));

    expect(await screen.findByText('The registration is saved.')).toBeVisible();
  });

  it('[REQ-PLAT-030] training is recorded in hours, and a wrong entry is struck out with a reason', async () => {
    const struck: Training = {
      ...course,
      struckOutAt: '2026-12-02T05:00:00Z',
      struckOutByName: 'Admin Tester',
      struckOutReason: 'Another person',
    };
    const strikePath = `POST ${MEMBER_PATH}/training/${course.id}/strike-out`;
    const api = fakeApi({
      ...base,
      [`GET ${MEMBER_PATH}`]: json(technologist),
      [`GET ${MEMBER_PATH}/training`]: [
        json({ items: [], minutesInYear: 0, minutesNeeded: 900 }),
        json({ items: [course], minutesInYear: 90, minutesNeeded: 900 }),
        json({ items: [struck], minutesInYear: 0, minutesNeeded: 900 }),
      ],
      [`POST ${MEMBER_PATH}/training`]: json(course, 201),
      [strikePath]: json(struck),
    });
    const { user } = renderApp(`/staff/${technologist.id}`);

    const form = await screen.findByRole('form', { name: 'Record training' });
    const submit = within(form).getByRole('button', { name: 'Record the training' });
    await user.type(within(form).getByLabelText(/^Training/), course.title);
    await user.type(within(form).getByLabelText(/^Given by/), course.provider);
    await user.type(within(form).getByLabelText(/^Completed on/), '2999-01-01');
    await user.type(within(form).getByLabelText(/^Hours/), '0.1');
    await user.click(submit);
    expect(within(form).getByText('Give the day it was completed, today or earlier.')).toBeInTheDocument();
    expect(within(form).getByText('Enter the hours, from 0.25 to 100.')).toBeInTheDocument();
    expect(api.sentTo(`POST ${MEMBER_PATH}/training`)).toHaveLength(0);
    await user.clear(within(form).getByLabelText(/^Completed on/));
    await user.type(within(form).getByLabelText(/^Completed on/), course.completedOn);
    await user.clear(within(form).getByLabelText(/^Hours/));
    await user.type(within(form).getByLabelText(/^Hours/), '1.5');
    await user.click(submit);

    expect(await screen.findByText('1.5 of 15 hours in the last 12 months')).toBeVisible();
    const sent = api.sentTo(`POST ${MEMBER_PATH}/training`)[0];
    expect(sent?.body).toEqual({
      title: course.title,
      provider: course.provider,
      completedOn: course.completedOn,
      minutes: 90,
    });
    expect(sent?.headers.get('Idempotency-Key')).toMatch(/^[0-9a-f-]{36}$/);

    await user.click(screen.getByRole('button', { name: 'Strike out Quality control basics' }));
    await user.type(screen.getByLabelText(/Why is it wrong/), 'Another person');
    await user.click(screen.getByRole('button', { name: 'Strike it out' }));
    expect(await screen.findByText('0 of 15 hours in the last 12 months')).toBeVisible();
    expect(screen.getByText('Struck out')).toBeVisible();
    expect(api.sentTo(strikePath)[0]?.body).toEqual({ reason: 'Another person' });
  });

  it('[REQ-PLAT-029] registrations about to end come first, and hours short of the need never round up to it', async () => {
    fakeApi({ ...base, [`GET ${REGISTRATIONS_PATH}`]: json(standings) });
    renderApp('/staff/registrations');

    const rows = (await screen.findAllByRole('row')).slice(1);
    expect(rows[0]).toHaveTextContent('Tara Technologist');
    expect(rows[0]).toHaveTextContent('Ends soon');
    expect(rows[0]).toHaveTextContent('31-01-2027');
    expect(rows[0]).toHaveTextContent('14.9 of 15 hours');
    expect(rows[1]).toHaveTextContent('Dr Invented Signatory');
    expect(rows[1]).toHaveTextContent('Valid');
  });

  it('[REQ-PLAT-029] the staff list warns of registrations that are ending', async () => {
    fakeApi({
      ...base,
      [`GET ${STAFF_PATH}`]: json({ items: [technologist] }),
      [`GET ${REGISTRATIONS_PATH}`]: json(standings),
    });
    renderApp('/staff');

    expect(
      await screen.findByText('1 staff member has a registration that has ended or ends within 90 days.'),
    ).toBeVisible();
    expect(screen.getByRole('link', { name: 'Registrations' })).toHaveAttribute('href', '/staff/registrations');
  });
});
