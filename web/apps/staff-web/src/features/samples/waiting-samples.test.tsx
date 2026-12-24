import { screen, within } from '@testing-library/react';
import { fakeApi, json } from '../../test/fake-api';
import {
  cbcSample,
  deskSession,
  mainSite,
  sampleAt,
  signedIn,
  SITES_PATH,
  technologistSession,
} from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const WAITING = '/api/v1/specimen/waiting-specimens';

describe('samples waiting for a step', () => {
  it('lists those not received, then those not collected, each with its visit [REQ-SPEC-021]', async () => {
    const api = fakeApi({
      ...signedIn({ ...deskSession, permissions: [...deskSession.permissions, 'specimen.sample.view'] }),
      [`GET ${SITES_PATH}`]: json({ items: [mainSite] }),
      [`GET ${WAITING}`]: [json({ items: [cbcSample] }), json({ items: [] })],
    });
    const { user } = renderApp('/');

    await user.click(await screen.findByRole('link', { name: 'Samples waiting' }));
    const row = (await screen.findByText(cbcSample.sampleId)).closest('tr') as HTMLElement;
    expect(within(row).getByRole('link', { name: cbcSample.visit.number })).toHaveAttribute(
      'href',
      `/visits/${cbcSample.visit.id}`,
    );
    expect(within(row).getByText(cbcSample.patient.fullName)).toBeInTheDocument();

    await user.click(screen.getByRole('radio', { name: 'Collected' }));
    expect(await screen.findByText('No sample is waiting for this step.')).toBeInTheDocument();
    expect(api.sentTo(`GET ${WAITING}`).map((request) => request.query.get('step'))).toEqual(['receipt', 'collection']);
  });

  it('records one that never arrived as lost or broken, for the desk to recollect [REQ-SPEC-023]', async () => {
    const sample = sampleAt(cbcSample, 'collected');
    const path = `/api/v1/specimen/specimens/${sample.id}/rejection`;
    const api = fakeApi({
      ...signedIn(technologistSession),
      [`GET ${SITES_PATH}`]: json({ items: [mainSite] }),
      [`GET ${WAITING}`]: [json({ items: [sample] }), json({ items: [] })],
      [`PUT ${path}`]: json({
        ...sample,
        status: 'rejected',
        rejection: { reason: 'lost', at: '2026-12-14T04:45:00Z', recollection: { status: 'open' } },
      }),
    });
    const { user } = renderApp('/waiting-samples');

    await user.click(await screen.findByRole('button', { name: `Record sample ${sample.sampleId} as lost or broken` }));
    const form = within(screen.getByRole('form', { name: `Sample ${sample.sampleId} is lost or broken` }));
    expect(form.queryByRole('radio')).not.toBeInTheDocument();
    await user.type(form.getByRole('textbox', { name: /Note/ }), 'Dropped at the counter');
    await user.click(form.getByRole('button', { name: 'Record as lost or broken' }));

    expect(await screen.findByText(/was recorded as lost or broken/)).toBeInTheDocument();
    expect(await screen.findByText('No sample is waiting for this step.')).toBeInTheDocument();
    expect(api.sentTo(`PUT ${path}`)[0]?.body).toEqual({ reason: 'lost', note: 'Dropped at the counter' });
  });
});
