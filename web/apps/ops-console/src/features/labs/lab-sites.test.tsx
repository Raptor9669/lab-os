import { screen, within } from '@testing-library/react';
import { fakeApi, json } from '../../test/fake-api';
import {
  LABS_PATH,
  mainSite,
  OPERATOR_SESSION_PATH,
  planOnly,
  plans,
  PLANS_PATH,
  quietLab,
  sharmaDiagnostics,
  signedIn,
} from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const LAB = `${LABS_PATH}/${sharmaDiagnostics.id}`;
const lab = {
  [`GET ${OPERATOR_SESSION_PATH}`]: signedIn(),
  [`GET ${LAB}`]: json(sharmaDiagnostics),
  [`GET ${PLANS_PATH}`]: json(plans),
  ...quietLab(sharmaDiagnostics.id),
};

describe("a lab's sites", () => {
  it('adds a branch, with every field checked first [REQ-PLAT-031]', async () => {
    const api = fakeApi({ ...lab, [`POST ${LAB}/sites`]: json({ ...mainSite, id: 'x', name: 'West' }, 201) });
    const { user } = renderApp(`/labs/${sharmaDiagnostics.id}`);

    await user.click(await screen.findByRole('button', { name: 'Add a site' }));
    const form = within(screen.getByRole('form', { name: 'Add a site' }));
    await user.click(form.getByRole('button', { name: 'Save' }));
    expect(form.getByText('Enter the 6-digit PIN code.')).toBeVisible();
    await user.type(form.getByLabelText(/Site code/), 'WEST');
    await user.type(form.getByLabelText(/Site name/), 'West');
    await user.type(form.getByLabelText(/State or union territory/), 'IN-MH');
    await user.type(form.getByLabelText(/PIN code/), '411002');
    await user.click(form.getByRole('button', { name: 'Save' }));

    expect(await screen.findByText(/^West is open\./)).toBeVisible();
    expect(api.sentTo(`POST ${LAB}/sites`)).toHaveLength(1);
    expect(api.sentTo(`POST ${LAB}/sites`)[0]?.body).toEqual({
      code: 'WEST',
      name: 'West',
      stateCode: 'IN-MH',
      pincode: '411002',
    });
  });

  it('warns that another state clears the registration, and closes a site at the version seen [REQ-PLAT-031]', async () => {
    const api = fakeApi({ ...lab, [`PUT ${LAB}/sites/${mainSite.id}`]: json({ ...mainSite, status: 'closed' }) });
    const { user } = renderApp(`/labs/${sharmaDiagnostics.id}`);

    await user.click(await screen.findByRole('button', { name: `Change ${mainSite.name}` }));
    const state = screen.getByLabelText(/State or union territory/);
    await user.clear(state);
    await user.type(state, 'IN-KA');
    expect(screen.getByText(/registration number and GSTIN belong to the old state/)).toBeVisible();
    await user.click(screen.getByRole('checkbox', { name: /^Closed/ }));
    await user.click(screen.getByRole('button', { name: 'Save' }));

    expect(await screen.findByText(`${mainSite.name} is changed.`)).toBeVisible();
    const sent = api.sentTo(`PUT ${LAB}/sites/${mainSite.id}`)[0];
    expect(sent?.headers.get('If-Match')).toBe('"1"');
    expect(sent?.body).toEqual({ name: mainSite.name, stateCode: 'IN-KA', pincode: '411001', status: 'closed' });
  });
});

describe('what a lab has beyond its plan', () => {
  it('gives an agreed limit for a reason, never offers a compliance feature, and ends one [REQ-SAAS-013]', async () => {
    const override = {
      id: '8f3b1d74-0e5a-4c91-8d46-5a7f9b1c3d45',
      entitlement: 'platform.users',
      limit: 12,
      reason: 'Contract of December',
      from: '2026-12-14T06:00:00Z',
    };
    const api = fakeApi({
      ...lab,
      [`POST ${LAB}/entitlement-overrides`]: json({ ...planOnly, overrides: [override] }, 201),
      [`PUT ${LAB}/entitlement-overrides/${override.id}/end`]: json(planOnly),
    });
    const { user } = renderApp(`/labs/${sharmaDiagnostics.id}`);

    const form = within(await screen.findByRole('form', { name: 'Give an add-on or a limit' }));
    expect(form.getByRole('option', { name: 'Basic MIS' })).toBeInTheDocument();
    expect(form.queryByRole('option', { name: 'Internal QC' })).not.toBeInTheDocument();
    await user.selectOptions(form.getByLabelText(/What to give/), 'Active staff accounts (now 3)');
    await user.type(form.getByLabelText(/New limit/), '12');
    await user.click(form.getByRole('button', { name: 'Give it' }));
    expect(form.getByText('Give the reason.')).toBeVisible();
    await user.type(form.getByLabelText(/Reason/), 'Contract of December');
    await user.click(form.getByRole('button', { name: 'Give it' }));

    expect(await screen.findByText('It is in force from now.')).toBeVisible();
    expect(api.sentTo(`POST ${LAB}/entitlement-overrides`)[0]?.body).toEqual({
      entitlement: 'platform.users',
      limit: 12,
      reason: 'Contract of December',
    });
    await user.click(screen.getByRole('button', { name: 'End now: Active staff accounts' }));
    expect(await screen.findByText('The lab has what its plan includes, and no more.')).toBeVisible();
  });
});
