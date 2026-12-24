import { screen, within } from '@testing-library/react';
import { fakeApi, json } from '../../test/fake-api';
import { cbcVisit, deskSession, mainSite, signedIn, SITES_PATH } from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const DAY_VISITS = '/api/v1/orders/day-visits';

describe("a day's visits", () => {
  it('lists the visits a site registered that day, with how far their tests are [REQ-ORDR-023]', async () => {
    fakeApi({
      ...signedIn(deskSession),
      [`GET ${SITES_PATH}`]: json({ items: [mainSite] }),
      [`GET ${DAY_VISITS}`]: json({ items: [cbcVisit] }),
    });
    const { user } = renderApp('/');

    await user.click(await screen.findByRole('link', { name: "Day's visits" }));
    const row = (await screen.findByRole('link', { name: cbcVisit.number })).closest('tr') as HTMLElement;
    expect(within(row).getByText(cbcVisit.patient.fullName)).toBeInTheDocument();
    expect(within(row).getByText(/^Ordered: \d+$/)).toBeInTheDocument();
  });
});
