import { screen, within } from '@testing-library/react';
import { fakeApi, json, problem } from '../../test/fake-api';
import {
  pathologistSession,
  proposedReflex,
  readyReport,
  REFLEX_ORDERS_PATH,
  REPORTS_PATH,
  signedIn,
  technologistSession,
} from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const APPROVE = `POST ${REFLEX_ORDERS_PATH}/${proposedReflex.id}/approval`;
const DECLINE = `POST ${REFLEX_ORDERS_PATH}/${proposedReflex.id}/decline`;
const LIST = `GET ${REFLEX_ORDERS_PATH}`;

describe('reflex tests', () => {
  it('shows the value and rule that call for each test, and adds an approved one at the version seen [REQ-RSLT-028]', async () => {
    let waiting = [proposedReflex];
    const api = fakeApi({
      ...signedIn(pathologistSession),
      [LIST]: () => json({ items: waiting }),
      [APPROVE]: () => {
        waiting = [];
        return json({ ...proposedReflex, version: 2, status: 'approved' });
      },
    });
    const { user } = renderApp('/');
    await user.click(await screen.findByRole('link', { name: 'Reflex tests' }));

    const reflex = within(await screen.findByRole('region', { name: 'Free T4 for Asha Verma' }));
    expect(reflex.getByText('Complete blood count, Haemoglobin:')).toBeInTheDocument();
    expect(reflex.getByText('9.8 g/dL')).toBeInTheDocument();
    expect(reflex.getByText('Low')).toBeInTheDocument();
    expect(reflex.getByText(/Rule: Placeholder protocol\./)).toBeInTheDocument();
    expect(reflex.getByText('The sample keeps for it until 15-12-2026 10:20 AM.')).toBeInTheDocument();

    await user.click(reflex.getByRole('button', { name: 'Approve Free T4 for Asha Verma' }));

    expect(await screen.findByText(/^Free T4 added to visit MAIN-261214-0001 for Asha Verma\./)).toBeInTheDocument();
    expect(await screen.findByText('No reflex tests are waiting.')).toBeInTheDocument();
    expect(api.sentTo(APPROVE)[0]?.headers.get('If-Match')).toBe('"1"');
  });

  it('declines only with a reason, and says why a test could not be added [REQ-RSLT-028]', async () => {
    const api = fakeApi({
      ...signedIn(pathologistSession),
      [LIST]: json({ items: [proposedReflex] }),
      [APPROVE]: problem(422, 'SPECIMEN_PAST_STABILITY'),
      [DECLINE]: json({ ...proposedReflex, version: 2, status: 'declined' }),
    });
    const { user } = renderApp('/reflex-tests');
    await user.click(await screen.findByRole('button', { name: 'Approve Free T4 for Asha Verma' }));
    expect(
      await screen.findByText('The sample is too old for this test. Collect a new one on a new visit.'),
    ).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Decline Free T4 for Asha Verma' }));
    const form = within(screen.getByRole('form', { name: 'Decline Free T4 for Asha Verma' }));
    await user.click(form.getByRole('button', { name: 'Decline' }));
    expect(form.getByText('Give the reason.')).toBeInTheDocument();
    expect(api.sentTo(DECLINE)).toHaveLength(0);
    await user.type(form.getByLabelText(/^Why it is declined/), ' Sample too old ');
    await user.click(form.getByRole('button', { name: 'Decline' }));

    expect(await screen.findByText('Free T4 for Asha Verma declined.')).toBeInTheDocument();
    expect(api.sentTo(DECLINE)[0]?.body).toEqual({ note: 'Sample too old' });
  });

  it("hides a sensitive test's value, and offers no approval of a test the lab no longer has [REQ-RSLT-028]", async () => {
    const hidden = {
      ...proposedReflex,
      source: { ...proposedReflex.source, sensitive: true },
      value: undefined,
      test: undefined,
      keepsUntil: undefined,
    };
    fakeApi({
      ...signedIn(pathologistSession),
      [LIST]: json({ items: [hidden] }),
    });
    renderApp('/reflex-tests');

    expect(await screen.findByText('A sensitive test: open it to see its value.')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /^Approve/ })).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: /^Decline/ })).toBeInTheDocument();
  });

  it('warns the signatory of them before the report is signed, and no one else [REQ-RSLT-027]', async () => {
    const report = { [`GET ${REPORTS_PATH}/${readyReport.id}`]: json(readyReport) };
    const api = fakeApi({ ...signedIn(pathologistSession), ...report, [LIST]: json({ items: [proposedReflex] }) });
    const { unmount } = renderApp(`/reports/${readyReport.id}`);
    expect(await screen.findByText(/^1 reflex test for this visit waits for a decision\./)).toBeInTheDocument();
    expect(api.sentTo(LIST)[0]?.query.get('visitId')).toBe(readyReport.visitId);
    unmount();

    const bench = fakeApi({ ...signedIn(technologistSession), ...report });
    renderApp(`/reports/${readyReport.id}`);
    await screen.findByRole('heading', { level: 1 });
    expect(bench.sentTo(LIST)).toHaveLength(0);
  });
});
