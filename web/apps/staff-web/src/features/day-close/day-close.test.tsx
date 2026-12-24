import { screen, within } from '@testing-library/react';
import { fakeApi, json, problem } from '../../test/fake-api';
import {
  adminSession,
  DAY_CLOSE_PATH,
  DAY_CLOSES_PATH,
  deskClose,
  deskSession,
  deskTakings,
  mainSite,
  signedIn,
  SITES_PATH,
} from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;
const summary = { site: deskClose.site, date: deskClose.date, takings: deskTakings, lastLeftPaise: 0 };
const UNBILLED = 'GET /api/v1/billing/unbilled-visits';
const allBilled = { [UNBILLED]: json({ items: [] }) };

describe('closing my day', () => {
  it('shows what the records expect, and closes a count that matches without a reason', async () => {
    const api = fakeApi({
      ...signedIn(deskSession),
      ...allBilled,
      [`GET ${SITES_PATH}`]: json({ items: [mainSite] }),
      [`GET ${DAY_CLOSE_PATH}`]: [
        json(summary),
        json({
          ...summary,
          close: { ...deskClose, countedCashPaise: 25000, cashDifferencePaise: 0, reason: undefined },
        }),
      ],
      [`POST ${DAY_CLOSES_PATH}`]: json(deskClose, 201),
    });
    const { user } = renderApp('/day-close');

    expect(await screen.findByRole('heading', { level: 1, name: 'Close my day' })).toBeInTheDocument();
    expect(await screen.findByText('₹250')).toBeInTheDocument();
    expect(screen.getByText('(₹300 in, ₹50 given back)')).toBeInTheDocument();
    expect(screen.getByText('1 bill, ₹450')).toBeInTheDocument();
    expect(api.sentTo(`GET ${DAY_CLOSE_PATH}`)[0]?.query.get('siteId')).toBe(mainSite.id);

    const form = within(screen.getByRole('form', { name: 'What you counted' }));
    await user.type(form.getByRole('textbox', { name: 'Cash counted (₹)' }), '250');
    await user.type(form.getByRole('textbox', { name: 'UPI received (₹)' }), '50.50');
    await user.type(form.getByRole('textbox', { name: 'Card machine total (₹)' }), '0');
    expect(form.getAllByText('Matches')).toHaveLength(3);
    expect(form.queryByRole('textbox', { name: 'Why it differs' })).not.toBeInTheDocument();
    await user.click(form.getByRole('button', { name: 'Close the day' }));

    expect(await screen.findByText(/^Day closed at/)).toBeInTheDocument();
    const sent = api.sentTo(`POST ${DAY_CLOSES_PATH}`)[0];
    expect(sent?.body).toEqual({
      siteId: mainSite.id,
      date: summary.date,
      countedCashPaise: 25000,
      countedUpiPaise: 5050,
      countedCardPaise: 0,
      openingFloatPaise: 0,
      bankedCashPaise: 0,
    });
    expect(sent?.headers.get('Idempotency-Key')).toMatch(UUID);
  });

  it('asks why a count differs, and sends the reason', async () => {
    const api = fakeApi({
      ...signedIn(deskSession),
      ...allBilled,
      [`GET ${SITES_PATH}`]: json({ items: [mainSite] }),
      [`GET ${DAY_CLOSE_PATH}`]: [json(summary), json({ ...summary, close: deskClose })],
      [`POST ${DAY_CLOSES_PATH}`]: json(deskClose, 201),
    });
    const { user } = renderApp('/day-close');

    const form = within(await screen.findByRole('form', { name: 'What you counted' }));
    await user.type(form.getByRole('textbox', { name: 'Cash counted (₹)' }), '240');
    await user.type(form.getByRole('textbox', { name: 'UPI received (₹)' }), '50.50');
    await user.type(form.getByRole('textbox', { name: 'Card machine total (₹)' }), '0');
    expect(form.getByText('₹10 short')).toBeInTheDocument();
    await user.click(form.getByRole('button', { name: 'Close the day' }));
    const reason = form.getByRole('textbox', { name: 'Why it differs' });
    expect(reason).toHaveAccessibleDescription(/Say why the count differs\./);
    await user.type(reason, 'Change given short');
    await user.click(form.getByRole('button', { name: 'Close the day' }));

    expect(await screen.findByText('Change given short')).toBeInTheDocument();
    expect(screen.getByText('₹10 short')).toBeInTheDocument();
    expect(api.sentTo(`POST ${DAY_CLOSES_PATH}`)[0]?.body).toMatchObject({
      countedCashPaise: 24000,
      reason: 'Change given short',
    });
  });

  it('says so when the day is already closed', async () => {
    fakeApi({
      ...signedIn(deskSession),
      ...allBilled,
      [`GET ${SITES_PATH}`]: json({ items: [mainSite] }),
      [`GET ${DAY_CLOSE_PATH}`]: json(summary),
      [`POST ${DAY_CLOSES_PATH}`]: problem(422, 'BILLING_DAY_CLOSED'),
    });
    const { user } = renderApp('/day-close');

    const form = within(await screen.findByRole('form', { name: 'What you counted' }));
    await user.type(form.getByRole('textbox', { name: 'Cash counted (₹)' }), '250');
    await user.type(form.getByRole('textbox', { name: 'UPI received (₹)' }), '50.50');
    await user.type(form.getByRole('textbox', { name: 'Card machine total (₹)' }), '0');
    await user.click(form.getByRole('button', { name: 'Close the day' }));
    expect(await form.findByRole('alert')).toHaveTextContent('This day is closed at this site');
  });
});

describe('the visits not billed', () => {
  it('[REQ-BILL-027] are counted before the day is closed', async () => {
    const visit = { visitId: 'v1', number: 'MAIN-261214-0001', patient: {}, tests: ['Complete blood count'] };
    fakeApi({
      ...signedIn(deskSession),
      [UNBILLED]: json({ items: [visit, { ...visit, visitId: 'v2' }] }),
      [`GET ${SITES_PATH}`]: json({ items: [mainSite] }),
      [`GET ${DAY_CLOSE_PATH}`]: json(summary),
    });
    renderApp('/day-close');

    expect(await screen.findByText(/2 visits of this day aren't billed yet\./)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'See them' })).toHaveAttribute('href', '/unbilled-visits');
  });
});

describe('the till', () => {
  it('[REQ-BILL-028] starts with what was last left in it, and says where its cash went', async () => {
    const api = fakeApi({
      ...signedIn(deskSession),
      ...allBilled,
      [`GET ${SITES_PATH}`]: json({ items: [mainSite] }),
      [`GET ${DAY_CLOSE_PATH}`]: json({ ...summary, lastLeftPaise: 50000 }),
      [`POST ${DAY_CLOSES_PATH}`]: json(deskClose, 201),
    });
    const { user } = renderApp('/day-close');

    const form = within(await screen.findByRole('form', { name: 'What you counted' }));
    expect(form.getByRole('textbox', { name: 'Float at the start (₹)' })).toHaveValue('500');
    await user.type(form.getByRole('textbox', { name: 'Cash counted (₹)' }), '750');
    await user.type(form.getByRole('textbox', { name: 'UPI received (₹)' }), '50.50');
    await user.type(form.getByRole('textbox', { name: 'Card machine total (₹)' }), '0');
    expect(form.getAllByText('Matches')).toHaveLength(3);
    await user.type(form.getByRole('textbox', { name: 'Handed over (₹)' }), '300');
    expect(form.getByText('₹450 stays in the till.')).toBeInTheDocument();
    await user.click(form.getByRole('button', { name: 'Close the day' }));
    expect(form.getByText('Enter who took it.')).toBeInTheDocument();
    await user.type(form.getByRole('textbox', { name: 'Handed over to' }), 'Accounts Tester');
    await user.click(form.getByRole('button', { name: 'Close the day' }));

    await vi.waitFor(() => {
      expect(api.sentTo(`POST ${DAY_CLOSES_PATH}`)[0]?.body).toMatchObject({
        openingFloatPaise: 50000,
        countedCashPaise: 75000,
        handedOverPaise: 30000,
        handedOverTo: 'Accounts Tester',
      });
    });
  });
});

describe("a day's closes", () => {
  it("[REQ-BILL-028] closes someone else's day, always with why", async () => {
    const userId = '3c4d5e6f-7081-4923-8a4b-5c6d7e8f9012';
    const unclosed = { userId, name: 'Late Tester', site: deskClose.site, takings: deskTakings };
    const api = fakeApi({
      ...signedIn(adminSession),
      [`GET ${SITES_PATH}`]: json({ items: [mainSite] }),
      [`GET ${DAY_CLOSES_PATH}`]: [json({ closes: [], unclosed: [unclosed] }), json({ closes: [], unclosed: [] })],
      [`POST ${DAY_CLOSES_PATH}/for-others`]: json(deskClose, 201),
    });
    const { user } = renderApp('/day-closes');

    await user.click(await screen.findByRole('button', { name: 'Close for them: Late Tester' }));
    const form = within(screen.getByRole('form', { name: 'Close the day of Late Tester' }));
    await user.type(form.getByRole('textbox', { name: 'Cash counted (₹)' }), '250');
    await user.type(form.getByRole('textbox', { name: 'UPI received (₹)' }), '50.50');
    await user.type(form.getByRole('textbox', { name: 'Card machine total (₹)' }), '0');
    await user.click(form.getByRole('button', { name: 'Close the day' }));
    await user.type(form.getByRole('textbox', { name: 'Why you are closing it' }), 'Left the lab');
    await user.click(form.getByRole('button', { name: 'Close the day' }));

    expect(await screen.findByText('Everyone who took money this day has closed it.')).toBeInTheDocument();
    expect(api.sentTo(`POST ${DAY_CLOSES_PATH}/for-others`)[0]?.body).toMatchObject({ userId, reason: 'Left the lab' });
  });

  it('lists each close with its difference, and who took money without closing', async () => {
    fakeApi({
      ...signedIn(adminSession),
      [`GET ${SITES_PATH}`]: json({ items: [mainSite] }),
      [`GET ${DAY_CLOSES_PATH}`]: json({
        closes: [deskClose],
        unclosed: [
          {
            userId: '3c4d5e6f-7081-4923-8a4b-5c6d7e8f9012',
            name: 'Late Tester',
            site: deskClose.site,
            takings: { ...deskTakings, cashOutPaise: 0, expectedCashPaise: 30000 },
          },
        ],
      }),
    });
    renderApp('/day-closes');

    expect(await screen.findByRole('heading', { level: 1, name: 'Day-end closes' })).toBeInTheDocument();
    const closed = within(await screen.findByRole('region', { name: 'Closed' }));
    const row = closed.getByRole('row', { name: /Desk Tester/ });
    expect(row).toHaveTextContent('₹240 counted, ₹250 expected');
    expect(row).toHaveTextContent('₹10 short');
    expect(row).toHaveTextContent('Change given short');
    const unclosed = within(screen.getByRole('region', { name: 'Took money without closing' }));
    expect(unclosed.getByRole('row', { name: /Late Tester/ })).toHaveTextContent('₹300');
  });

  it('is only for those who see every close', async () => {
    fakeApi({ ...signedIn(deskSession) });
    renderApp('/day-closes');
    expect(await screen.findByText(/permission/i)).toBeInTheDocument();
  });
});
