import { screen, within } from '@testing-library/react';
import { fakeApi, json, problem } from '../../test/fake-api';
import {
  BILLS_PATH,
  cbcVisit,
  deskSession,
  DISCOUNTS_PATH,
  prescriptionsPath,
  signedIn,
  slipPhoto,
  SPECIMENS_PATH,
  technologistSession,
  VISITS_PATH,
} from '../../test/fixtures';
import { renderApp } from '../../test/render-app';
import { refusalOf, sizeText } from './prescription-file';

const PRESCRIPTIONS = prescriptionsPath(cbcVisit.id);
const ATTACH = `POST ${PRESCRIPTIONS}`;
const slipPdf = {
  ...slipPhoto,
  id: 'b1c2d3e4-f5a6-4b7c-8d9e-0f1a2b3c4d02',
  contentType: 'application/pdf' as const,
  sizeBytes: 2_400_000,
};

function visitReplies() {
  return {
    [`GET ${VISITS_PATH}/${cbcVisit.id}`]: json(cbcVisit),
    [`GET ${BILLS_PATH}`]: json({ items: [] }),
    [`GET ${DISCOUNTS_PATH}`]: json({ items: [] }),
    [`GET ${SPECIMENS_PATH}`]: json({ items: [] }),
  };
}

function photo(name = 'slip.jpg', type = 'image/jpeg', size = 2048): File {
  return new File([new Uint8Array(size)], name, { type });
}

describe("a visit's prescription", () => {
  it('shows each file attached, opened in a tab of its own, and the desk attaches a photo as soon as it is chosen', async () => {
    const api = fakeApi({
      ...signedIn(deskSession),
      ...visitReplies(),
      [`GET ${PRESCRIPTIONS}`]: [
        json({ items: [slipPhoto], maxFiles: 5 }),
        json({ items: [slipPhoto, slipPdf], maxFiles: 5 }),
      ],
      [ATTACH]: json(slipPdf, 201),
    });
    const { user } = renderApp(`/visits/${cbcVisit.id}`);

    const card = within(await screen.findByRole('region', { name: 'Prescription' }));
    const open = await card.findByRole('link', { name: 'Open Photo 1' });
    expect(open).toHaveAttribute('href', `${PRESCRIPTIONS}/${slipPhoto.id}/file`);
    expect(open).toHaveAttribute('target', '_blank');
    expect(card.getByText('Photo 1 · 471 KB')).toBeInTheDocument();
    expect(card.getByText('14-12-2026 10:01 AM by Desk Tester')).toBeInTheDocument();

    const scan = new File(['%PDF-1.7'], 'scan.pdf', { type: 'application/pdf' });
    await user.upload(card.getByLabelText('Attach a photo or PDF of the prescription'), scan);

    expect(await card.findByText('Prescription attached.')).toBeInTheDocument();
    expect(card.getByRole('link', { name: 'Open PDF 2' })).toHaveAttribute(
      'href',
      `${PRESCRIPTIONS}/${slipPdf.id}/file`,
    );
    expect(card.getByText('PDF 2 · 2.3 MB')).toBeInTheDocument();
    const [sent] = api.sentTo(ATTACH);
    expect(api.sentTo(ATTACH)).toHaveLength(1);
    expect(sent?.headers.get('Idempotency-Key')).toMatch(/^[0-9a-f-]{36}$/);
    expect((sent?.body as FormData).get('file')).toBe(scan);
  });

  it('refuses a file too large or of another type before sending it, and shows the reason the server gives', async () => {
    const api = fakeApi({
      ...signedIn(deskSession),
      ...visitReplies(),
      [`GET ${PRESCRIPTIONS}`]: json({ items: [], maxFiles: 5 }),
      [ATTACH]: problem(400, 'ORDERS_PRESCRIPTION_INVALID', [{ field: 'file', code: 'Type' }]),
    });
    const { user } = renderApp(`/visits/${cbcVisit.id}`);

    const card = within(await screen.findByRole('region', { name: 'Prescription' }));
    expect(await card.findByText('No prescription is attached.')).toBeInTheDocument();
    const input = card.getByLabelText('Attach a photo or PDF of the prescription');
    await user.upload(input, photo('slip.jpg', 'image/jpeg', 10 * 1024 * 1024 + 1));
    expect(input).toHaveAccessibleDescription(/more than 10 MB/);
    expect(api.sentTo(ATTACH)).toEqual([]);

    await user.upload(input, photo('slip.heic', 'image/jpeg'));
    expect(await card.findByText('Only a JPEG or PNG photo, or a PDF, can be attached.')).toBeInTheDocument();
    expect(api.sentTo(ATTACH)).toHaveLength(1);
  });

  it('offers no more once the visit has as many as it takes, and nothing to attach to whoever may not', async () => {
    fakeApi({
      ...signedIn(deskSession),
      ...visitReplies(),
      [`GET ${PRESCRIPTIONS}`]: json({ items: [slipPhoto, slipPdf], maxFiles: 2 }),
    });
    renderApp(`/visits/${cbcVisit.id}`);
    const card = within(await screen.findByRole('region', { name: 'Prescription' }));
    expect(await card.findByText('The visit has 2 files, the most it takes.')).toBeInTheDocument();
    expect(card.queryByLabelText('Attach a photo or PDF of the prescription')).not.toBeInTheDocument();
  });

  it('shows the technologist the files, with nothing to attach', async () => {
    fakeApi({
      ...signedIn(technologistSession),
      ...visitReplies(),
      [`GET ${PRESCRIPTIONS}`]: json({ items: [slipPhoto], maxFiles: 5 }),
    });
    renderApp(`/visits/${cbcVisit.id}`);
    const card = within(await screen.findByRole('region', { name: 'Prescription' }));
    expect(await card.findByRole('link', { name: 'Open Photo 1' })).toBeInTheDocument();
    expect(card.queryByLabelText('Attach a photo or PDF of the prescription')).not.toBeInTheDocument();
  });
});

describe('a file the desk chooses', () => {
  it.each([
    [photo('empty.jpg', 'image/jpeg', 0), 'Empty'],
    [photo('slip.gif', 'image/gif'), 'Type'],
    [photo('slip.png', 'image/png'), undefined],
    [photo('slip', ''), undefined],
  ])('%o is refused for %s', (file, reason) => {
    expect(refusalOf(file)).toBe(reason);
  });

  it('reads its size in KB or MB', () => {
    expect(sizeText(300, 'en')).toBe('1 KB');
    expect(sizeText(1_572_864, 'en')).toBe('1.5 MB');
  });
});
