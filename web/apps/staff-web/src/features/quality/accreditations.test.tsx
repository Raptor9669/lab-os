import { screen, within } from '@testing-library/react';
import { fakeApi, json, problem } from '../../test/fake-api';
import {
  aboRate,
  ACCREDITATIONS_PATH,
  accreditationOf,
  adminSession,
  cbcRate,
  mainSite,
  pathologistSession,
  signedIn,
  SITES_PATH,
  TESTS_PATH,
  technologistSession,
} from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;
const ACCREDITATION = accreditationOf();
const SITES = { [`GET ${SITES_PATH}`]: json({ items: [mainSite] }) };
const TESTS = {
  [`GET ${TESTS_PATH}`]: json({
    items: [
      { id: cbcRate.testId, code: 'CBC', name: 'Complete blood count', activeVersion: 1 },
      { id: aboRate.testId, code: 'ABO', name: 'Blood group', activeVersion: 1 },
      { id: 'b1c2d3e4-f5a6-4b7c-8d9e-0f1a2b3c4d5e', code: 'NEW', name: 'Draft test', draftStatus: 'draft' },
    ],
  }),
};

function site() {
  return within(screen.getByRole('heading', { level: 2, name: mainSite.name }).closest('section') ?? document.body);
}

describe('the NABL accreditation page', () => {
  it("adds a site's accreditation once, checking the certificate and dates first [REQ-QUAL-007]", async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      ...SITES,
      [`GET ${ACCREDITATIONS_PATH}`]: json({ items: [] }),
      [`POST ${ACCREDITATIONS_PATH}`]: json(accreditationOf({ symbol: false, scope: [] }), 201),
    });
    const { user } = renderApp('/');

    await user.click(await screen.findByRole('link', { name: 'NABL' }));
    const form = within(await screen.findByRole('form', { name: 'Add the accreditation' }));
    expect(screen.getByText('Not accredited.')).toBeInTheDocument();
    await user.type(form.getByLabelText(/^Certificate number/), 'MC 0001!');
    await user.type(form.getByLabelText(/^Valid from/), '01-01-2027');
    await user.type(form.getByLabelText(/^Valid until/), '31-12-2026');
    await user.click(form.getByRole('button', { name: 'Add the accreditation' }));

    expect(form.getByText(/^Enter the certificate number as NABL prints it/)).toBeInTheDocument();
    expect(form.getByText("Valid until can't be before valid from.")).toBeInTheDocument();
    expect(api.sentTo(`POST ${ACCREDITATIONS_PATH}`)).toHaveLength(0);

    await user.clear(form.getByLabelText(/^Certificate number/));
    await user.type(form.getByLabelText(/^Certificate number/), 'MC-0001');
    await user.clear(form.getByLabelText(/^Valid until/));
    await user.type(form.getByLabelText(/^Valid until/), '31-12-2028');
    await user.click(form.getByRole('button', { name: 'Add the accreditation' }));

    await screen.findByRole('heading', { level: 2, name: mainSite.name });
    await vi.waitFor(() => {
      expect(api.sentTo(`POST ${ACCREDITATIONS_PATH}`)).toHaveLength(1);
    });
    const [sent] = api.sentTo(`POST ${ACCREDITATIONS_PATH}`);
    expect(sent?.body).toEqual({
      siteId: mainSite.id,
      certificateNumber: 'MC-0001',
      validFrom: '2027-01-01',
      validUntil: '2028-12-31',
    });
    expect(sent?.headers.get('Idempotency-Key')).toMatch(UUID);
  });

  it('warns that reports claim nothing until the symbol is uploaded, and uploads only a PNG of 256 KB or less', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      ...SITES,
      ...TESTS,
      [`GET ${ACCREDITATIONS_PATH}`]: json({ items: [accreditationOf({ symbol: false })] }),
      [`PUT ${ACCREDITATIONS_PATH}/${ACCREDITATION.id}/symbol`]: json(ACCREDITATION),
    });
    const { user } = renderApp('/accreditations');

    expect(await screen.findByText(/^No symbol yet: reports claim nothing/)).toBeInTheDocument();
    const form = within(screen.getByRole('form', { name: 'NABL symbol' }));
    await user.click(form.getByRole('button', { name: 'Upload' }));
    expect(form.getByText("Choose the symbol's file.")).toBeInTheDocument();

    await user.upload(
      form.getByLabelText(/^Symbol/),
      new File([new Uint8Array(300 * 1024)], 'symbol.png', { type: 'image/png' }),
    );
    await user.click(form.getByRole('button', { name: 'Upload' }));
    expect(form.getByText('The symbol must be 256 KB or smaller.')).toBeInTheDocument();

    await user.upload(
      form.getByLabelText(/^Symbol/),
      new File([new Uint8Array(1024)], 'symbol.png', { type: 'image/png' }),
    );
    await user.click(form.getByRole('button', { name: 'Upload' }));

    expect(await form.findByText('Uploaded.')).toBeInTheDocument();
    const [sent] = api.sentTo(`PUT ${ACCREDITATIONS_PATH}/${ACCREDITATION.id}/symbol`);
    expect(sent?.headers.get('If-Match')).toBe('"3"');
    expect((sent?.body as FormData).get('file')).toBeInstanceOf(File);
  });

  it('sets the scope from the approved tests, and lists the tests removed from it [REQ-QUAL-008]', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      ...SITES,
      ...TESTS,
      [`GET ${ACCREDITATIONS_PATH}`]: json({
        items: [
          accreditationOf({
            removed: [
              {
                test: { id: aboRate.testId, code: 'ABO', name: 'Blood group' },
                addedAt: '2026-01-02T04:30:00Z',
                removedAt: '2026-06-01T04:30:00Z',
              },
            ],
          }),
        ],
      }),
      [`PUT ${ACCREDITATIONS_PATH}/${ACCREDITATION.id}/scope`]: json(ACCREDITATION),
    });
    const { user } = renderApp('/accreditations');

    const form = within(await screen.findByRole('form', { name: 'Scope' }));
    expect(await form.findByRole('checkbox', { name: 'CBC Complete blood count' })).toBeChecked();
    expect(form.queryByRole('checkbox', { name: 'NEW Draft test' })).not.toBeInTheDocument();
    expect(form.getByText('Blood group: in scope from 02-01-2026 10:00 AM to 01-06-2026 10:00 AM')).toBeInTheDocument();
    await user.click(form.getByRole('checkbox', { name: 'ABO Blood group' }));
    await user.click(form.getByRole('button', { name: 'Save the scope' }));

    expect(await form.findByText('Saved: 2 tests in scope.')).toBeInTheDocument();
    const [sent] = api.sentTo(`PUT ${ACCREDITATIONS_PATH}/${ACCREDITATION.id}/scope`);
    expect(sent?.body).toEqual({ testIds: [cbcRate.testId, aboRate.testId] });
  });

  it('suspends with a reason, and shows the suspension until it is lifted', async () => {
    const suspended = accreditationOf({
      status: 'suspended',
      suspendedAt: '2026-12-15T05:00:00Z',
      suspensionReason: 'Pending a surveillance assessment',
      version: 4,
    });
    const api = fakeApi({
      ...signedIn(adminSession),
      ...SITES,
      ...TESTS,
      [`GET ${ACCREDITATIONS_PATH}`]: [json({ items: [ACCREDITATION] }), json({ items: [suspended] })],
      [`PUT ${ACCREDITATIONS_PATH}/${ACCREDITATION.id}/suspension`]: json(suspended),
    });
    const { user } = renderApp('/accreditations');

    const form = within(await screen.findByRole('form', { name: 'Suspend' }));
    await user.click(form.getByRole('button', { name: 'Suspend' }));
    expect(form.getByText('Give the reason.')).toBeInTheDocument();
    await user.type(form.getByLabelText(/^Reason/), 'Pending a surveillance assessment');
    await user.click(form.getByRole('button', { name: 'Suspend' }));

    expect(
      await screen.findByText('Suspended 15-12-2026 10:30 AM: Pending a surveillance assessment'),
    ).toBeInTheDocument();
    const [sent] = api.sentTo(`PUT ${ACCREDITATIONS_PATH}/${ACCREDITATION.id}/suspension`);
    expect(sent?.body).toEqual({ reason: 'Pending a surveillance assessment' });
    expect(site().getByText('Suspended')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Lift the suspension' })).toBeInTheDocument();
  });

  it('shows a signatory the scope without the controls', async () => {
    fakeApi({
      ...signedIn(pathologistSession),
      ...SITES,
      [`GET ${ACCREDITATIONS_PATH}`]: json({ items: [ACCREDITATION] }),
    });
    renderApp('/accreditations');

    expect(await screen.findByText('MC-0001')).toBeInTheDocument();
    expect(screen.getByText('Valid 01-01-2026 to 31-12-2027')).toBeInTheDocument();
    expect(screen.getByText('Complete blood count')).toBeInTheDocument();
    expect(screen.queryByRole('form', { name: 'Scope' })).not.toBeInTheDocument();
    expect(screen.queryByRole('form', { name: 'Suspend' })).not.toBeInTheDocument();
  });

  it("isn't in the bench's navigation", async () => {
    fakeApi({ ...signedIn(technologistSession) });
    renderApp('/');

    expect(await screen.findByRole('link', { name: 'QC' })).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'NABL' })).not.toBeInTheDocument();
  });

  it('names the problem when the site already has an accreditation', async () => {
    fakeApi({
      ...signedIn(adminSession),
      ...SITES,
      [`GET ${ACCREDITATIONS_PATH}`]: json({ items: [] }),
      [`POST ${ACCREDITATIONS_PATH}`]: problem(409, 'QUALITY_ACCREDITATION_EXISTS'),
    });
    const { user } = renderApp('/accreditations');

    const form = within(await screen.findByRole('form', { name: 'Add the accreditation' }));
    await user.type(form.getByLabelText(/^Certificate number/), 'MC-0001');
    await user.type(form.getByLabelText(/^Valid from/), '01-01-2026');
    await user.type(form.getByLabelText(/^Valid until/), '31-12-2027');
    await user.click(form.getByRole('button', { name: 'Add the accreditation' }));

    expect(await form.findByText('The site already has an accreditation: renew it instead.')).toBeInTheDocument();
  });
});
