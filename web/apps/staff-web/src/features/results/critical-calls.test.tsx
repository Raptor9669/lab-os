import type { CriticalAlert } from '@labos/api-client/results';
import { screen, within } from '@testing-library/react';
import { fakeApi, json, problem } from '../../test/fake-api';
import {
  adminSession,
  CRITICAL_ALERTS_PATH,
  CRITICAL_POLICY_PATH,
  criticalAlertOf,
  criticalCall,
  deskSession,
  signedIn,
  technologistSession,
} from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const ALERT = criticalAlertOf();
const CALLS = `POST ${CRITICAL_ALERTS_PATH}/${ALERT.id}/calls`;
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;

/** Open and closed alerts as the board lists them, by the status asked for. */
function board(open: unknown[], closed: unknown[] = []) {
  return {
    [`GET ${CRITICAL_ALERTS_PATH}`]: (request: { query: URLSearchParams }) =>
      json({ items: request.query.get('status') === 'closed' ? closed : open }),
    [`GET ${CRITICAL_POLICY_PATH}`]: json({ callWithinMinutes: 30 }),
  };
}

describe('the critical-calls board', () => {
  it("is in the bench's navigation, with each open alert's patient, critical values and due time, overdue ones marked", async () => {
    fakeApi({ ...signedIn(technologistSession), ...board([criticalAlertOf('overdue', [criticalCall(false)])]) });
    const { user } = renderApp('/');

    await user.click(await screen.findByRole('link', { name: 'Critical calls' }));

    const alert = within(await screen.findByRole('region', { name: 'Asha Verma, Complete blood count' }));
    expect(alert.getByText('Overdue')).toBeInTheDocument();
    expect(within(alert.getByRole('list', { name: 'Critical values' })).getByText('6.1 g/dL')).toBeInTheDocument();
    expect(alert.getByText('Critical low')).toBeInTheDocument();
    expect(alert.getByText(/^Overdue since 14-12-2026 11:00 AM/)).toBeInTheDocument();
    expect(
      within(alert.getByRole('list', { name: 'Calls so far' })).getByText(
        "14-12-2026 10:42 AM: couldn't reach Dr Invented (doctor) on +91 99999 00001.",
      ),
    ).toBeInTheDocument();
    expect(screen.getByText('Staff have 30 minutes to tell someone.')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Change' })).not.toBeInTheDocument();
  });

  it('says an alert asks for a call back, and whom the corrected value was told to [REQ-RSLT-023]', async () => {
    const earlier = criticalAlertOf('called', [criticalCall(true)]);
    const callBack = {
      ...criticalAlertOf('open'),
      id: '7de4f5a6-b7c8-4d9e-8fa0-b1c2d3e4f5a6',
      criticalValues: [],
      callBack: { alertId: earlier.id, calls: earlier.calls },
    };
    fakeApi({
      ...signedIn(technologistSession),
      ...board([callBack], [{ ...callBack, status: 'called', calls: earlier.calls }]),
    });
    renderApp('/critical-calls');

    const alert = within(await screen.findByRole('region', { name: 'Asha Verma, Complete blood count' }));
    expect(
      alert.getByText(/the value has since been corrected: it is no longer critical\. Call them back/),
    ).toBeVisible();
    expect(
      within(alert.getByRole('list', { name: 'Calls about the value since corrected' })).getByText(
        /Dr Invented \(doctor\)/,
      ),
    ).toBeInTheDocument();
    expect(alert.queryByText('Its critical value was replaced.')).not.toBeInTheDocument();
    expect(alert.getByRole('button', { name: /^Log a call/ })).toBeInTheDocument();
    expect(await screen.findByText('Called Dr Invented (doctor) back with the correction')).toBeInTheDocument();
  });

  it("shows no value of a sensitive test's alert, only how to see it", async () => {
    const sensitive = { ...ALERT, test: { ...ALERT.test, sensitive: true }, criticalValues: [] };
    fakeApi({ ...signedIn(technologistSession), ...board([sensitive]) });
    renderApp('/critical-calls');

    const alert = within(await screen.findByRole('region', { name: 'Asha Verma, Complete blood count' }));
    expect(alert.getByText('A sensitive test: open the test to see its value.')).toBeInTheDocument();
    expect(alert.queryByRole('list', { name: 'Critical values' })).not.toBeInTheDocument();
    expect(alert.getByRole('link', { name: 'Open the test' })).toBeInTheDocument();
  });

  it('logs a call once, asks for the read-back of one that reached someone, and closes the alert', async () => {
    const api = fakeApi({
      ...signedIn(technologistSession),
      ...board([ALERT]),
      [CALLS]: json(criticalAlertOf('called', [criticalCall(true)]), 201),
    });
    const { user } = renderApp('/critical-calls');

    await user.click(
      await screen.findByRole('button', { name: 'Log a call about Complete blood count for Asha Verma' }),
    );
    const form = within(screen.getByRole('form', { name: 'Log a call about Complete blood count for Asha Verma' }));
    await user.click(form.getByRole('button', { name: 'Log the call' }));
    expect(form.getByText('Say whom you called.')).toBeInTheDocument();
    expect(form.getByText(/^Give the number called/)).toBeInTheDocument();
    expect(form.getByText('Write what they read back.')).toBeInTheDocument();
    expect(api.sentTo(CALLS)).toHaveLength(0);

    await user.type(form.getByRole('textbox', { name: /^Whom you called/ }), 'Dr Invented');
    await user.type(form.getByRole('textbox', { name: /^Number called/ }), '+91 99999 00001');
    await user.type(form.getByRole('textbox', { name: /^What they read back/ }), 'Haemoglobin 6.1, critical low');
    await user.click(form.getByRole('button', { name: 'Log the call' }));

    expect(
      await screen.findByText('Call logged. The alert for Complete blood count (Asha Verma) is closed.'),
    ).toBeInTheDocument();
    const [sent] = api.sentTo(CALLS);
    expect(sent?.headers.get('Idempotency-Key')).toMatch(UUID);
    expect(sent?.body).toEqual({
      person: 'Dr Invented',
      relation: 'doctor',
      phone: '+91 99999 00001',
      reached: true,
      readBack: 'Haemoglobin 6.1, critical low',
    });
  });

  it("logs a call that didn't reach anyone without a read-back, and shows the server's reasons at their fields", async () => {
    const api = fakeApi({
      ...signedIn(technologistSession),
      ...board([ALERT]),
      [CALLS]: [
        problem(400, 'RESULTS_CRITICAL_CALL_INVALID', [{ field: 'person', code: 'Format' }]),
        json(criticalAlertOf('open', [criticalCall(false)]), 201),
      ],
    });
    const { user } = renderApp('/critical-calls');

    await user.click(await screen.findByRole('button', { name: /^Log a call about/ }));
    const form = within(screen.getByRole('form', { name: /^Log a call about/ }));
    await user.type(form.getByRole('textbox', { name: /^Whom you called/ }), 'Dr Invented');
    await user.selectOptions(form.getByRole('combobox', { name: /^They are the/ }), 'patient');
    await user.type(form.getByRole('textbox', { name: /^Number called/ }), '9999900001');
    await user.click(form.getByRole('radio', { name: 'Not reached' }));
    expect(form.queryByRole('textbox', { name: /^What they read back/ })).not.toBeInTheDocument();
    await user.click(form.getByRole('button', { name: 'Log the call' }));
    expect(await form.findByText('Use up to 100 characters.')).toBeInTheDocument();
    await user.click(form.getByRole('button', { name: 'Log the call' }));

    expect(
      await screen.findByText(
        'Call logged. The alert for Complete blood count (Asha Verma) stays open until someone is told.',
      ),
    ).toBeInTheDocument();
    expect(api.sentTo(CALLS)[1]?.body).toEqual({
      person: 'Dr Invented',
      relation: 'patient',
      phone: '9999900001',
      reached: false,
    });
  });

  it('lets the lab admin change the call time, within 5 to 240 minutes', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      ...board([]),
      [`PUT ${CRITICAL_POLICY_PATH}`]: json({ callWithinMinutes: 15 }),
    });
    const { user } = renderApp('/critical-calls');

    expect(
      await screen.findByText('No open alerts. Critical values appear here as soon as they are recorded.'),
    ).toBeInTheDocument();
    await user.click(await screen.findByRole('button', { name: 'Change' }));
    const form = within(screen.getByRole('form', { name: 'Call time and escalation' }));
    const minutes = form.getByRole('textbox', { name: /^Minutes to call/ });
    await user.clear(minutes);
    await user.type(minutes, '300');
    await user.click(form.getByRole('button', { name: 'Save' }));
    expect(form.getByText('Give a whole number of minutes from 5 to 240.')).toBeInTheDocument();
    await user.clear(minutes);
    await user.type(minutes, '15');
    await user.click(form.getByRole('button', { name: 'Save' }));

    expect(await screen.findByText('Staff have 15 minutes to tell someone.')).toBeInTheDocument();
    expect(api.sentTo(`PUT ${CRITICAL_POLICY_PATH}`)[0]?.body).toEqual({ callWithinMinutes: 15 });
  });

  it('lets the lab admin name an escalation contact, a name and a mobile number together', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      ...board([]),
      [`PUT ${CRITICAL_POLICY_PATH}`]: json({
        callWithinMinutes: 30,
        escalation: { name: 'Dr On Call', mobile: '9000000001' },
      }),
    });
    const { user } = renderApp('/critical-calls');

    expect(
      await screen.findByText('Overdue alerts go to no one by SMS. The lab admin sets an escalation contact here.'),
    ).toBeInTheDocument();
    await user.click(await screen.findByRole('button', { name: 'Change' }));
    const form = within(screen.getByRole('form', { name: 'Call time and escalation' }));
    const contact = within(form.getByRole('group', { name: 'Escalation contact' }));
    await user.type(contact.getByRole('textbox', { name: 'Name' }), 'Dr On Call');
    await user.click(form.getByRole('button', { name: 'Save' }));
    expect(form.getByText('Give a 10-digit mobile number starting 6 to 9, or clear the name.')).toBeInTheDocument();
    await user.type(contact.getByRole('textbox', { name: /^Mobile number/ }), '9000000001');
    await user.click(form.getByRole('button', { name: 'Save' }));

    expect(await screen.findByText('Overdue alerts are sent to Dr On Call by SMS.')).toBeInTheDocument();
    expect(api.sentTo(`PUT ${CRITICAL_POLICY_PATH}`)[0]?.body).toEqual({
      callWithinMinutes: 30,
      escalation: { name: 'Dr On Call', mobile: '9000000001' },
    });
  });

  it('shows what became of each escalation SMS, and whom to phone [REQ-RSLT-036]', async () => {
    const alert: CriticalAlert = {
      ...criticalAlertOf('overdue'),
      escalations: [{ contact: 'first', sentAt: '2026-12-14T05:30:00Z', failedAt: '2026-12-14T05:46:00Z' }],
      doctor: { fullName: 'Dr Invented', mobile: '9000000003' },
    };
    fakeApi({ ...signedIn(technologistSession), ...board([alert]) });
    renderApp('/critical-calls');

    expect(
      await screen.findByText('The SMS to the escalation contact failed on 14-12-2026 11:16 AM.'),
    ).toBeInTheDocument();
    expect(screen.getByText('No SMS about this alert got through. Tell the pathologist yourself.')).toBeInTheDocument();
    expect(screen.getByText('Referred by Dr Invented: 9000000003')).toBeInTheDocument();
  });

  it('lists the alerts closed this week with whom was told, or that the value was replaced', async () => {
    fakeApi({
      ...signedIn(technologistSession),
      ...board([], [criticalAlertOf('called', [criticalCall(false), criticalCall(true)]), criticalAlertOf('replaced')]),
    });
    renderApp('/critical-calls');

    const closed = within(await screen.findByRole('region', { name: 'Closed this week' }));
    expect(
      await closed.findByRole('row', {
        name: /Asha Verma .* Complete blood count 14-12-2026 10:42 AM Told Dr Invented \(doctor\)/,
      }),
    ).toBeInTheDocument();
    expect(closed.getByRole('row', { name: /Value replaced$/ })).toBeInTheDocument();
  });

  it("isn't open to the front desk", async () => {
    fakeApi(signedIn(deskSession));
    renderApp('/critical-calls');

    expect(await screen.findByText(/permission/i)).toBeInTheDocument();
    expect(
      within(screen.getByRole('navigation', { name: 'Main' })).queryByRole('link', { name: 'Critical calls' }),
    ).toBeNull();
  });
});
