import { screen } from '@testing-library/react';
import { fakeApi, json, problem } from '../../test/fake-api';
import {
  CONSENTS_PATH,
  consentCapture,
  deskSession,
  deskWithdrawal,
  patient,
  patientConsents,
  patientRecord,
  signedIn,
} from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const PAGE = `/patients/${patient.id}/consent/withdraw`;
const WITHDRAW = `POST ${CONSENTS_PATH}/${patient.id}/withdrawals`;
const since = '2026-12-14T08:05:00Z';

/** The test patient, consenting to both purposes of notice version 1. */
const consenting = patientConsents(
  patient,
  [
    { purpose: 'testing-and-reporting', status: 'given', onOtherRecord: false, since, noticeVersion: 1 },
    { purpose: 'report-by-sms', status: 'given', onOtherRecord: false, since, noticeVersion: 1 },
  ],
  consentCapture(['testing-and-reporting', 'report-by-sms']),
);

describe('withdrawing consent at the desk', () => {
  it('withdraws what the patient asks, with no code, once however often it is retried', async () => {
    const api = fakeApi({
      ...signedIn(),
      ...patientRecord(patient, consenting),
      [WITHDRAW]: [problem(503, 'PLATFORM_UNAVAILABLE'), json(deskWithdrawal, 201)],
    });
    const { user } = renderApp(PAGE);

    expect(await screen.findByRole('heading', { level: 1, name: 'Withdraw consent' })).toHaveFocus();
    await user.click(await screen.findByRole('checkbox', { name: 'Withdraw: Reports by SMS' }));
    expect(screen.getByRole('checkbox', { name: 'Withdraw: Testing and reporting' })).not.toBeChecked();
    await user.click(screen.getByRole('button', { name: 'Withdraw' }));
    expect(await screen.findByRole('alert')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Withdraw' }));

    const done = await screen.findByRole('status');
    expect(done).toHaveFocus();
    expect(done).toHaveTextContent(
      "Withdrawn on 14-12-2026 01:50 PM. The lab no longer uses the patient's data for these purposes:Reports by SMS",
    );
    const [first, retry] = api.sentTo(WITHDRAW);
    expect(first?.body).toEqual({ purposes: ['report-by-sms'] });
    expect(retry?.headers.get('Idempotency-Key')).toBe(first?.headers.get('Idempotency-Key'));
    expect(api.unexpected).toEqual([]);
  });

  it('asks for a tick before withdrawing anything', async () => {
    const api = fakeApi({ ...signedIn(), ...patientRecord(patient, consenting) });
    const { user } = renderApp(PAGE);

    await user.click(await screen.findByRole('button', { name: 'Withdraw' }));

    expect(screen.getByText('Tick at least one purpose to withdraw.')).toBeInTheDocument();
    expect(screen.getByRole('checkbox', { name: 'Withdraw: Testing and reporting' })).toHaveFocus();
    expect(api.sentTo(WITHDRAW)).toEqual([]);
  });

  it('says when there is nothing to withdraw', async () => {
    fakeApi({ ...signedIn(), ...patientRecord() });

    renderApp(PAGE);

    expect(
      await screen.findByText("The patient doesn't consent to any purpose now, so there is nothing to withdraw."),
    ).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Withdraw' })).not.toBeInTheDocument();
  });

  it('is only for staff who take consent', async () => {
    fakeApi({
      ...signedIn({ ...deskSession, permissions: ['consent.record.view', 'identity.patient.view'] }),
      ...patientRecord(patient, consenting),
    });

    renderApp(PAGE);

    expect(await screen.findByRole('alert')).toHaveTextContent("You don't have permission to do this.");
    expect(screen.queryByRole('checkbox')).not.toBeInTheDocument();
  });
});
