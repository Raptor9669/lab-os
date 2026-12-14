import type { ProcessingReview } from '@labos/api-client/consent';
import { screen, within } from '@testing-library/react';
import { fakeApi, json } from '../../test/fake-api';
import {
  adminSession,
  deskSession,
  notice,
  NOTICE_PATH,
  noticeVersion,
  PROCESSING_RECORD_PATH,
  PROCESSING_REVIEWS_PATH,
  processingRecord,
  signedIn,
} from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;

const review: ProcessingReview = {
  number: 1,
  recordedAt: '2026-12-14T09:00:00Z',
  note: 'Checked the processors against their contracts.',
  record: { ...processingRecord, storage: 'In India, as review 1 kept it.' },
};

describe('the records of processing', () => {
  it('shows the records generated for the lab, and keeps a review of them to show later', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${PROCESSING_RECORD_PATH}`]: json(processingRecord),
      [`GET ${PROCESSING_REVIEWS_PATH}`]: [json({ items: [] }), json({ items: [review] })],
      [`POST ${PROCESSING_REVIEWS_PATH}`]: json(review, 201),
      [`GET ${PROCESSING_REVIEWS_PATH}/1`]: json(review),
    });
    const { user } = renderApp('/processing-record');

    expect(await screen.findByRole('heading', { level: 1, name: 'Records of processing' })).toBeInTheDocument();
    expect(
      await screen.findByText('Generated on 14-12-2026 02:00 PM from privacy notice version 1.'),
    ).toBeInTheDocument();
    expect(screen.getAllByText('Not yet confirmed by counsel')).toHaveLength(2);
    expect(screen.getByText('Demo Diagnostics Private Limited')).toBeInTheDocument();
    const processors = screen.getByRole('region', { name: 'Processors' });
    expect(within(processors).getAllByRole('row')[1]).toHaveTextContent(
      'Amazon Web ServicesCloud hostingMumbai, India',
    );
    expect(screen.getByText('Access to their data: within 30 days')).toBeInTheDocument();
    expect(screen.getByText('No review has been recorded yet.')).toBeInTheDocument();

    await user.type(
      screen.getByRole('textbox', { name: 'What you checked, if you want to say' }),
      'Checked the processors against their contracts.',
    );
    await user.click(screen.getByRole('button', { name: 'Record the review' }));
    expect(await screen.findByText('Review 1 recorded.')).toBeInTheDocument();
    const [sent] = api.sentTo(`POST ${PROCESSING_REVIEWS_PATH}`);
    expect(sent?.body).toEqual({ note: 'Checked the processors against their contracts.' });
    expect(sent?.headers.get('Idempotency-Key')).toMatch(UUID);

    await user.click(await screen.findByRole('button', { name: 'Review 1 on 14-12-2026 02:30 PM' }));
    expect(await screen.findByText('In India, as review 1 kept it.')).toBeInTheDocument();
    expect(screen.getByText('Showing the records as review 1 kept them.')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Record the review' })).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Show the current records' }));
    expect(await screen.findByText('In India.')).toBeInTheDocument();
    expect(api.unexpected).toEqual([]);
  });

  it("opens from the privacy notice for the lab admin, and isn't open to the desk", async () => {
    fakeApi({
      ...signedIn(adminSession),
      [`GET ${NOTICE_PATH}`]: json(notice(1)),
      [`GET ${NOTICE_PATH}/versions/1`]: json(noticeVersion(1)),
      [`GET ${PROCESSING_RECORD_PATH}`]: json(processingRecord),
      [`GET ${PROCESSING_REVIEWS_PATH}`]: json({ items: [] }),
    });
    const { user, unmount } = renderApp('/privacy-notice');

    await user.click(await screen.findByRole('link', { name: 'Records of processing' }));
    expect(await screen.findByRole('heading', { level: 1, name: 'Records of processing' })).toBeInTheDocument();
    unmount();

    fakeApi({ ...signedIn(deskSession), [`GET ${NOTICE_PATH}`]: json(notice(1)) });
    renderApp('/processing-record');
    expect(await screen.findByRole('alert')).toHaveTextContent("You don't have permission to do this.");
  });
});
