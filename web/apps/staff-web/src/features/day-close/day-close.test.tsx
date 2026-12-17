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
const summary = { site: deskClose.site, date: deskClose.date, takings: deskTakings };

describe('closing my day', () => {
  it('shows what the records expect, and closes a count that matches without a reason', async () => {
    const api = fakeApi({
      ...signedIn(deskSession),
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
    expect(form.getAllByText('Matches')).toHaveLength(2);
    expect(form.queryByRole('textbox', { name: 'Why it differs' })).not.toBeInTheDocument();
    await user.click(form.getByRole('button', { name: 'Close the day' }));

    expect(await screen.findByText(/^Day closed at/)).toBeInTheDocument();
    const sent = api.sentTo(`POST ${DAY_CLOSES_PATH}`)[0];
    expect(sent?.body).toEqual({
      siteId: mainSite.id,
      date: summary.date,
      countedCashPaise: 25000,
      countedUpiPaise: 5050,
    });
    expect(sent?.headers.get('Idempotency-Key')).toMatch(UUID);
  });

  it('asks why a count differs, and sends the reason', async () => {
    const api = fakeApi({
      ...signedIn(deskSession),
      [`GET ${SITES_PATH}`]: json({ items: [mainSite] }),
      [`GET ${DAY_CLOSE_PATH}`]: [json(summary), json({ ...summary, close: deskClose })],
      [`POST ${DAY_CLOSES_PATH}`]: json(deskClose, 201),
    });
    const { user } = renderApp('/day-close');

    const form = within(await screen.findByRole('form', { name: 'What you counted' }));
    await user.type(form.getByRole('textbox', { name: 'Cash counted (₹)' }), '240');
    await user.type(form.getByRole('textbox', { name: 'UPI received (₹)' }), '50.50');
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
      [`GET ${SITES_PATH}`]: json({ items: [mainSite] }),
      [`GET ${DAY_CLOSE_PATH}`]: json(summary),
      [`POST ${DAY_CLOSES_PATH}`]: problem(422, 'BILLING_DAY_CLOSED'),
    });
    const { user } = renderApp('/day-close');

    const form = within(await screen.findByRole('form', { name: 'What you counted' }));
    await user.type(form.getByRole('textbox', { name: 'Cash counted (₹)' }), '250');
    await user.type(form.getByRole('textbox', { name: 'UPI received (₹)' }), '50.50');
    await user.click(form.getByRole('button', { name: 'Close the day' }));
    expect(await form.findByRole('alert')).toHaveTextContent('This day is closed at this site');
  });
});

describe("a day's closes", () => {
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
