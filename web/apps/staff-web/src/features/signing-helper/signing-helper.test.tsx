import { screen, within } from '@testing-library/react';
import { fakeApi, json, problem } from '../../test/fake-api';
import {
  adminSession,
  deskSession,
  pathologistSession,
  roomHelper,
  signedIn,
  SIGNING_HELPERS_PATH,
} from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const MINE = `${SIGNING_HELPERS_PATH}/mine`;
const CERTIFICATE = '/api/v1/reporting/signing-certificate';
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;

const certificate = {
  subject: 'CN=FIXTURE SIGNATORY,O=Personal,C=IN',
  issuer: 'CN=Fixture CA,O=Lab OS,C=IN',
  serialNumber: '1a2b',
  notBefore: '2026-01-01T00:00:00Z',
  notAfter: '2028-01-01T00:00:00Z',
  fingerprint: 'ab'.repeat(32),
  registeredAt: '2026-12-14T04:05:00Z',
};

describe('the signing helper page', () => {
  it("is in a signatory's navigation, pairs a helper with the code it shows, and lists their helpers", async () => {
    const api = fakeApi({
      ...signedIn(pathologistSession),
      [`GET ${MINE}`]: [json({ lab: 'demo', items: [] }), json({ lab: 'demo', items: [roomHelper] })],
      [`GET ${CERTIFICATE}`]: json(certificate),
      [`POST ${SIGNING_HELPERS_PATH}`]: json({ ...roomHelper, status: 'offline' }, 201),
    });
    const { user } = renderApp('/');

    await user.click(await screen.findByRole('link', { name: 'Signing helper' }));
    expect(await screen.findByText("You haven't paired a signing helper yet.")).toBeInTheDocument();
    expect(screen.getByText('demo')).toBeInTheDocument();
    expect(screen.getByText(window.location.origin)).toBeInTheDocument();
    expect(screen.getByText('CN=FIXTURE SIGNATORY,O=Personal,C=IN')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Pair' }));
    expect(screen.getByText('Enter the code the signing helper shows.')).toBeInTheDocument();
    await user.type(screen.getByRole('textbox', { name: /^Code/ }), '7kqm-3xpd-w9ta');
    await user.type(screen.getByRole('textbox', { name: /^PC name/ }), 'Pathology room PC');
    await user.click(screen.getByRole('button', { name: 'Pair' }));

    expect(await screen.findByText('Paired Pathology room PC. It connects within a minute.')).toBeInTheDocument();
    const [sent] = api.sentTo(`POST ${SIGNING_HELPERS_PATH}`);
    expect(sent?.body).toEqual({ code: '7kqm-3xpd-w9ta', name: 'Pathology room PC' });
    expect(sent?.headers.get('Idempotency-Key')).toMatch(UUID);
    const card = within(await screen.findByRole('region', { name: 'Pathology room PC' }));
    expect(card.getByText('Online')).toBeInTheDocument();
  });

  it('says when no certificate is registered, and revokes a helper only once confirmed', async () => {
    const api = fakeApi({
      ...signedIn(pathologistSession),
      [`GET ${MINE}`]: json({ lab: 'demo', items: [roomHelper] }),
      [`GET ${CERTIFICATE}`]: problem(404, 'PLATFORM_NOT_FOUND'),
      [`PUT ${MINE}/${roomHelper.id}/revocation`]: json({ ...roomHelper, status: 'revoked' }),
    });
    const { user } = renderApp('/signing-helper');

    expect(await screen.findByText(/No certificate is registered yet/)).toBeInTheDocument();
    const card = within(await screen.findByRole('region', { name: 'Pathology room PC' }));
    await user.click(card.getByRole('button', { name: 'Revoke Pathology room PC' }));
    expect(api.sentTo(`PUT ${MINE}/${roomHelper.id}/revocation`)).toHaveLength(0);
    await user.click(card.getByRole('button', { name: 'Revoke the signing helper' }));

    expect(await card.findByText('Revoked')).toBeInTheDocument();
    expect(api.sentTo(`PUT ${MINE}/${roomHelper.id}/revocation`)).toHaveLength(1);
  });

  it("isn't open to the front desk", async () => {
    fakeApi(signedIn(deskSession));
    renderApp('/signing-helper');

    expect(await screen.findByText(/permission/i)).toBeInTheDocument();
  });
});

describe("the lab admin's signing helpers", () => {
  it("lists every signatory's helpers on the Lab Connect page, and revokes one once confirmed", async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      'GET /api/v1/connect/devices': json({ items: [] }),
      [`GET ${SIGNING_HELPERS_PATH}`]: json({ items: [roomHelper] }),
      [`PUT ${SIGNING_HELPERS_PATH}/${roomHelper.id}/revocation`]: json({ ...roomHelper, status: 'revoked' }),
    });
    const { user } = renderApp('/lab-connect');

    const section = within(await screen.findByRole('region', { name: 'Signing helpers' }));
    expect(
      await section.findByRole('row', { name: /^Pathologist Tester Pathology room PC Online/ }),
    ).toBeInTheDocument();
    await user.click(
      section.getByRole('button', { name: "Revoke Pathologist Tester's signing helper Pathology room PC" }),
    );
    await user.click(section.getByRole('button', { name: 'Revoke the signing helper' }));

    expect(
      await section.findByText("Revoked Pathologist Tester's signing helper Pathology room PC."),
    ).toBeInTheDocument();
    expect(api.sentTo(`PUT ${SIGNING_HELPERS_PATH}/${roomHelper.id}/revocation`)).toHaveLength(1);
  });
});
