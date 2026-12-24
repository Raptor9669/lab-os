import type { Site } from '@labos/api-client/platform';
import { screen, within } from '@testing-library/react';
import { fakeApi, json, problem } from '../../test/fake-api';
import {
  adminSession,
  deskSession,
  gurugramSite,
  mainSite,
  mainSiteDetails,
  signedIn,
  SITES_PATH,
} from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const GURUGRAM = `${SITES_PATH}/${gurugramSite.id}`;
const MAIN = `${SITES_PATH}/${mainSite.id}`;
const gurugramListed: Site = {
  id: gurugramSite.id,
  code: gurugramSite.code,
  name: gurugramSite.name,
  stateCode: gurugramSite.stateCode,
  pincode: gurugramSite.pincode,
  status: gurugramSite.status,
};

describe('sites', () => {
  it("are in the lab admin's navigation, and a Haryana site gives its address and registration number", async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${SITES_PATH}`]: json({ items: [mainSite, gurugramListed] }),
      [`GET ${GURUGRAM}`]: json(gurugramSite),
      [`PUT ${GURUGRAM}/details`]: json({
        ...gurugramSite,
        address: '12 Fixture Road, Sector 14\nGurugram 122001',
        registrationNumber: 'HR/GGN/0001',
        version: 2,
      }),
    });
    const { user } = renderApp('/');

    await user.click(await screen.findByRole('link', { name: 'Sites' }));
    expect(await screen.findByRole('row', { name: 'Demo Diagnostics, Sector 14 GGN IN-HR Open' })).toBeInTheDocument();
    await user.click(screen.getByRole('link', { name: 'Demo Diagnostics, Sector 14' }));

    expect(await screen.findByText(/Follows the Haryana rule-pack, version 2027\.2\./)).toBeInTheDocument();
    await user.type(
      screen.getByRole('textbox', { name: /Address/ }),
      ' 12 Fixture  Road, Sector 14 {Enter}Gurugram 122001',
    );
    await user.type(screen.getByRole('textbox', { name: /CE Registration No\./ }), 'HR/<1>');
    await user.click(screen.getByRole('button', { name: 'Save' }));

    expect(
      await screen.findByText(
        'Use only letters, digits, spaces and . / -, starting with a letter or digit, up to 40 characters.',
      ),
    ).toBeInTheDocument();
    expect(api.sentTo(`PUT ${GURUGRAM}/details`)).toHaveLength(0);

    await user.clear(screen.getByRole('textbox', { name: /CE Registration No\./ }));
    await user.type(screen.getByRole('textbox', { name: /CE Registration No\./ }), 'HR/GGN/0001');
    await user.click(screen.getByRole('button', { name: 'Save' }));

    expect(
      await screen.findByText("The site's details are saved. Reports and bills made from now on print them."),
    ).toBeInTheDocument();
    expect(screen.getByRole('textbox', { name: /Address/ })).toHaveValue('12 Fixture Road, Sector 14\nGurugram 122001');
    const [sent] = api.sentTo(`PUT ${GURUGRAM}/details`);
    expect(sent?.headers.get('If-Match')).toBe('"1"');
    expect(sent?.body).toEqual({
      address: ' 12 Fixture  Road, Sector 14 \nGurugram 122001',
      registrationNumber: 'HR/GGN/0001',
    });
  });

  it('takes only an address where no registration law applies, and shows a refusal at its field', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${MAIN}`]: json(mainSiteDetails),
      [`PUT ${MAIN}/details`]: problem(400, 'PLATFORM_SITE_DETAILS_INVALID', [{ field: 'address', code: 'Size' }]),
    });
    const { user } = renderApp(`/sites/${mainSite.id}`);

    expect(await screen.findByText(/No registration law applies in its state/)).toBeInTheDocument();
    expect(screen.queryByRole('textbox', { name: /Registration/ })).toBeNull();
    await user.type(screen.getByRole('textbox', { name: /Address/ }), '1 Main Road, Pune 411001');
    await user.click(screen.getByRole('button', { name: 'Save' }));

    expect(await screen.findByText('Enter the address: up to 4 lines and 300 characters.')).toBeInTheDocument();
    expect(api.sentTo(`PUT ${MAIN}/details`)[0]?.body).toEqual({ address: '1 Main Road, Pune 411001' });
  });

  it('keep their GSTIN when another detail changes, and say when one is mistyped [REQ-PLAT-022]', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${MAIN}`]: json({ ...mainSiteDetails, gstin: '06AAAAA0000A1Z6' }),
      [`PUT ${MAIN}/details`]: problem(400, 'PLATFORM_SITE_DETAILS_INVALID', [{ field: 'gstin', code: 'Pattern' }]),
    });
    const { user } = renderApp(`/sites/${mainSite.id}`);

    await user.type(await screen.findByRole('textbox', { name: /Address/ }), '1 Main Road, Pune 411001');
    expect(screen.getByRole('textbox', { name: 'GSTIN' })).toHaveValue('06AAAAA0000A1Z6');
    await user.click(screen.getByRole('button', { name: 'Save' }));

    expect(api.sentTo(`PUT ${MAIN}/details`)[0]?.body).toEqual({
      address: '1 Main Road, Pune 411001',
      gstin: '06AAAAA0000A1Z6',
    });
    expect(await screen.findByText(/This isn't a valid GSTIN/)).toBeInTheDocument();
  });

  it("aren't open to the front desk", async () => {
    fakeApi(signedIn(deskSession));
    renderApp('/sites');

    expect(await screen.findByText(/permission/i)).toBeInTheDocument();
    expect(within(screen.getByRole('navigation', { name: 'Main' })).queryByRole('link', { name: 'Sites' })).toBeNull();
  });
});
