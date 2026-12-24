import { screen } from '@testing-library/react';
import { fakeApi, json, problem } from '../../test/fake-api';
import { operatorSession, OPERATOR_SESSION_PATH, sharmaDiagnostics, signedIn } from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const UNDELIVERED = '/ops/v1/platform/undelivered-events';
const event = {
  id: '7e2a0c63-9d4f-4b80-9c35-4f6e8a0b2c34',
  labId: sharmaDiagnostics.id,
  labName: sharmaDiagnostics.displayName,
  event: 'SampleAccepted',
  listener: 'SampleListener.on',
  publishedAt: '2026-12-20T05:30:00Z',
};

describe('undelivered work', () => {
  it('lists what the server gave up on, and has it delivered again', async () => {
    const api = fakeApi({
      [`GET ${OPERATOR_SESSION_PATH}`]: signedIn(),
      [`GET ${UNDELIVERED}`]: [json({ items: [event], more: true }), json({ items: [] })],
      [`POST ${UNDELIVERED}/${event.id}/retry`]: () => new Response(null, { status: 204 }),
    });

    const { user } = renderApp('/undelivered');

    expect(await screen.findByText('SampleAccepted')).toBeVisible();
    expect(screen.getByRole('link', { name: 'Sharma Diagnostics' })).toHaveAttribute('href', `/labs/${event.labId}`);
    expect(screen.getByText(/There are more than are listed here/)).toBeVisible();
    await user.click(screen.getByRole('button', { name: 'Deliver again' }));

    expect(await screen.findByText(/It is tried again within a minute or two/)).toBeVisible();
    expect(await screen.findByText('Every event was delivered.')).toBeVisible();
    expect(api.unexpected).toEqual([]);
  });

  it('says when someone else already had it delivered', async () => {
    fakeApi({
      [`GET ${OPERATOR_SESSION_PATH}`]: signedIn(),
      [`GET ${UNDELIVERED}`]: [json({ items: [event] }), json({ items: [] })],
      [`POST ${UNDELIVERED}/${event.id}/retry`]: problem(404, 'PLATFORM_NOT_FOUND'),
    });

    const { user } = renderApp('/undelivered');
    await user.click(await screen.findByRole('button', { name: 'Deliver again' }));

    expect(await screen.findByRole('alert')).toBeVisible();
    expect(screen.queryByText(/It is tried again within a minute or two/)).toBeNull();
  });

  it('is only for an operator who may recover events', async () => {
    fakeApi({ [`GET ${OPERATOR_SESSION_PATH}`]: json({ ...operatorSession, permissions: ['saas.lab.view'] }) });

    renderApp('/undelivered');

    expect(await screen.findByRole('navigation')).toBeVisible();
    expect(screen.queryByRole('link', { name: 'Undelivered work' })).toBeNull();
    expect(screen.queryByRole('heading', { name: 'Undelivered work' })).toBeNull();
  });
});
