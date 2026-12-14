import { screen, within } from '@testing-library/react';
import type { UserEvent } from '@testing-library/user-event';
import { fakeApi, json, problem } from '../../test/fake-api';
import {
  adminSession,
  deskSession,
  notice,
  noticeDetails,
  NOTICE_PATH,
  noticeTemplate,
  noticeTexts,
  noticeVersion,
  signedIn,
} from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const NOTICE = `GET ${NOTICE_PATH}`;
const VERSION = (number: number) => `GET ${NOTICE_PATH}/versions/${String(number)}`;
const TEMPLATES = 'GET /api/v1/consent/notice-templates';
const PREVIEW = 'POST /api/v1/consent/notice-templates/patient/versions/2/preview';
const PUBLISH = `POST ${NOTICE_PATH}/versions`;
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;
const NEW_PHONE = '+91 20 5550 0199';

async function fillPhone(user: UserEvent, phone: string) {
  const field = await screen.findByLabelText('Phone for privacy requests');
  await user.clear(field);
  await user.type(field, phone);
}

describe('the privacy notice', () => {
  it('shows the latest version as patients see it, in each of its languages, and any earlier one', async () => {
    fakeApi({
      ...signedIn(deskSession),
      [NOTICE]: json(notice(1, 2)),
      [VERSION(2)]: json(noticeVersion(2)),
      [VERSION(1)]: json(noticeVersion(1)),
    });

    const { user } = renderApp('/privacy-notice');

    expect(await screen.findByText('Version 2')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Privacy notice' })).toHaveAttribute('aria-current', 'page');
    const purpose = screen.getByRole('heading', { name: 'Testing and reporting', level: 3 }).closest('li');
    expect(within(purpose as HTMLElement).getByText('Your name, age and sex')).toBeInTheDocument();
    expect(
      screen.getByText('From notice text version 2, approved by Nobody: test text on 14-12-2026.'),
    ).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Publish a new version' })).not.toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'हिन्दी' }));
    const hindiTitle = screen.getByRole('heading', { name: 'गोपनीयता सूचना', level: 2 });
    expect(hindiTitle.closest('article')).toHaveAttribute('lang', 'hi');
    expect(screen.getByText('privacy@demo.example पर लिखें या +91 20 5550 0100 पर फ़ोन करें।')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /^Version 1,/ }));
    expect(await screen.findByText('Version 1')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /^Version 1,/ })).toHaveAttribute('aria-pressed', 'true');
  });

  it('says when the lab has not published it yet', async () => {
    fakeApi({ ...signedIn(deskSession), [NOTICE]: json(notice()) });

    renderApp('/privacy-notice');

    expect(await screen.findByText("The lab hasn't published its privacy notice yet.")).toBeInTheDocument();
  });
});

describe('publishing the privacy notice', () => {
  it('starts from the latest details, and publishes exactly what was previewed, once', async () => {
    const changed = { ...noticeDetails, contactPhone: NEW_PHONE };
    const api = fakeApi({
      ...signedIn(adminSession),
      [NOTICE]: [json(notice(1)), json(notice(1, 2))],
      [VERSION(1)]: json(noticeVersion(1)),
      [VERSION(2)]: json(noticeVersion(2, changed)),
      [TEMPLATES]: json({ items: [noticeTemplate] }),
      [PREVIEW]: json({ texts: noticeTexts(changed) }),
      [PUBLISH]: json(noticeVersion(2, changed), 201),
    });

    const { user } = renderApp('/privacy-notice');
    await user.click(await screen.findByRole('button', { name: 'Publish a new version' }));
    expect(await screen.findByLabelText("Lab's legal name")).toHaveValue('Demo Diagnostics');
    await fillPhone(user, `  ${NEW_PHONE} `);
    await user.click(screen.getByRole('button', { name: 'Preview' }));

    const preview = within(await screen.findByRole('region', { name: 'Preview of version 2' }));
    expect(preview.getByText(`Write to privacy@demo.example or call ${NEW_PHONE}.`)).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Publish version 2' }));

    expect(await screen.findByText('Version 2 of the privacy notice is published.')).toHaveFocus();
    expect(await screen.findByText('Version 2')).toBeInTheDocument();
    expect(api.sentTo(PREVIEW).map((request) => request.body)).toEqual([changed]);
    const [sent] = api.sentTo(PUBLISH);
    expect(api.sentTo(PUBLISH)).toHaveLength(1);
    expect(sent?.body).toEqual({ templateVersion: 2, details: changed });
    expect(sent?.headers.get('If-Match')).toBe('"1"');
    expect(sent?.headers.get('Idempotency-Key')).toMatch(UUID);
    expect(api.unexpected).toEqual([]);
  });

  it('needs a new preview after a detail changes', async () => {
    fakeApi({
      ...signedIn(adminSession),
      [NOTICE]: json(notice(1)),
      [VERSION(1)]: json(noticeVersion(1)),
      [TEMPLATES]: json({ items: [noticeTemplate] }),
      [PREVIEW]: json({ texts: noticeTexts() }),
    });

    const { user } = renderApp('/privacy-notice');
    await user.click(await screen.findByRole('button', { name: 'Publish a new version' }));
    await user.click(await screen.findByRole('button', { name: 'Preview' }));
    expect(await screen.findByRole('button', { name: 'Publish version 2' })).toBeInTheDocument();
    await fillPhone(user, NEW_PHONE);

    expect(screen.queryByRole('button', { name: 'Publish version 2' })).not.toBeInTheDocument();
  });

  it('explains invalid details before sending anything', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [NOTICE]: json(notice()),
      [TEMPLATES]: json({ items: [noticeTemplate] }),
    });

    const { user } = renderApp('/privacy-notice');
    await user.click(await screen.findByRole('button', { name: 'Publish the privacy notice' }));
    await user.type(await screen.findByLabelText('Email for privacy requests'), 'privacy at demo');
    await user.click(screen.getByRole('button', { name: 'Preview' }));

    expect(await screen.findByText('Give an email address, such as privacy@yourlab.in.')).toBeInTheDocument();
    expect(screen.getAllByText('Fill this in.')).toHaveLength(3);
    expect(api.sentTo(PREVIEW)).toEqual([]);
  });

  it('shows the version someone else published meanwhile', async () => {
    fakeApi({
      ...signedIn(adminSession),
      [NOTICE]: [json(notice(1)), json(notice(1, 2))],
      [VERSION(1)]: json(noticeVersion(1)),
      [VERSION(2)]: json(noticeVersion(2)),
      [TEMPLATES]: json({ items: [noticeTemplate] }),
      [PREVIEW]: json({ texts: noticeTexts() }),
      [PUBLISH]: problem(412, 'PLATFORM_STALE_VERSION'),
    });

    const { user } = renderApp('/privacy-notice');
    await user.click(await screen.findByRole('button', { name: 'Publish a new version' }));
    await user.click(await screen.findByRole('button', { name: 'Preview' }));
    await user.click(await screen.findByRole('button', { name: 'Publish version 2' }));

    expect(await screen.findByText(/Someone published a new version while you were working/)).toHaveFocus();
    expect(await screen.findByText('Version 2')).toBeInTheDocument();
    expect(screen.queryByRole('region', { name: 'Preview of version 2' })).not.toBeInTheDocument();
  });

  it('asks to start again when a newer notice text is approved meanwhile', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [NOTICE]: json(notice(1)),
      [VERSION(1)]: json(noticeVersion(1)),
      [TEMPLATES]: [json({ items: [noticeTemplate] }), json({ items: [{ ...noticeTemplate, version: 3 }] })],
      [PREVIEW]: json({ texts: noticeTexts() }),
      [PUBLISH]: problem(422, 'CONSENT_NOTICE_TEMPLATE_SUPERSEDED'),
    });

    const { user } = renderApp('/privacy-notice');
    await user.click(await screen.findByRole('button', { name: 'Publish a new version' }));
    await user.click(await screen.findByRole('button', { name: 'Preview' }));
    await user.click(await screen.findByRole('button', { name: 'Publish version 2' }));

    expect(
      await screen.findByText('A newer version of the notice text is approved. Start again to publish from it.'),
    ).toBeInTheDocument();
    expect(await screen.findByText(/^Notice text version 3,/)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Publish version 2' })).not.toBeInTheDocument();
    expect(api.sentTo(TEMPLATES)).toHaveLength(2);
  });

  it('has nothing to publish until counsel approves a notice text', async () => {
    fakeApi({ ...signedIn(adminSession), [NOTICE]: json(notice()), [TEMPLATES]: json({ items: [] }) });

    const { user } = renderApp('/privacy-notice');
    await user.click(await screen.findByRole('button', { name: 'Publish the privacy notice' }));

    expect(
      await screen.findByText('No notice text has been approved yet, so there is nothing to publish.'),
    ).toBeInTheDocument();
  });
});
