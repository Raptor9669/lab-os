import type { Breach, BreachNotice, PatientsAdded } from '@labos/api-client/consent';
import { screen, within } from '@testing-library/react';
import { fakeApi, json } from '../../test/fake-api';
import {
  adminSession,
  assessedBreach,
  boardIntimation,
  BREACHES_PATH,
  deskSession,
  reportedBreach,
  signedIn,
} from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const INCIDENT = `${BREACHES_PATH}/${reportedBreach.id}`;
const GET = `GET ${INCIDENT}`;
const ASSESS = `POST ${INCIDENT}/assessments`;
const NOTIFIED = `POST ${INCIDENT}/notifications`;
const TELL = `POST ${INCIDENT}/patient-notices`;
const NOTE = `POST ${INCIDENT}/notes`;
const CLOSE = `POST ${INCIDENT}/closure`;
const NOTICE = (kind: string) => `GET ${INCIDENT}/notices/${kind}`;
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;

/** The patients' notice of [assessedBreach], in English and in Hindi. */
const patientNotice = (language: 'en' | 'hi'): BreachNotice => ({
  notice: 'patients',
  language,
  languages: ['en', 'hi'],
  drill: false,
  sent: false,
  templateVersion: 1,
  title: language === 'en' ? 'A data breach at Demo Diagnostics' : 'डेमो डायग्नोस्टिक्स में डेटा उल्लंघन',
  sections: [
    {
      heading: language === 'en' ? 'What you can do' : 'आप क्या कर सकते हैं',
      paragraphs: [],
      items: [language === 'en' ? 'Beware of calls asking for money.' : 'पैसे माँगने वाले कॉल से सावधान रहें।'],
    },
  ],
  text: language === 'en' ? 'A data breach at Demo Diagnostics' : 'डेमो डायग्नोस्टिक्स में डेटा उल्लंघन',
});

const done = (breach: Breach, type: string, at: string, reference?: string): Breach => ({
  ...breach,
  obligations: breach.obligations.map((obligation) =>
    obligation.type === type
      ? { ...obligation, status: 'done', doneAt: at, ...(reference ? { reference } : {}) }
      : obligation,
  ),
});

describe('working an incident', () => {
  it('assesses it, sending the version the admin saw, and shows the duties that leaves', async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [GET]: json(reportedBreach),
      [ASSESS]: json(assessedBreach, 201),
      [NOTICE('patients')]: json(patientNotice('en')),
    });
    const { user } = renderApp(`/breaches/${reportedBreach.id}`);

    expect(await screen.findByRole('heading', { level: 1, name: 'A laptop was left on a train' })).toHaveFocus();
    expect(screen.getByText('The desk laptop was left on the 08:10 train. It was locked.')).toBeInTheDocument();
    expect(screen.getByText("When it happened isn't known yet.")).toBeInTheDocument();
    expect(
      screen.getByText('Assess the incident first: the notices are made from its assessment.'),
    ).toBeInTheDocument();
    expect(
      screen.getByText('Assess the incident first: patients are told only of a personal data breach.'),
    ).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Save as version 1' }));
    expect(await screen.findAllByText('Choose yes or no.')).toHaveLength(2);
    const personal = screen.getByRole('radiogroup', { name: 'Is it a personal data breach?' });
    expect(within(personal).getByRole('radio', { name: 'Yes' })).toHaveFocus();

    await user.click(within(personal).getByRole('radio', { name: 'Yes' }));
    await user.click(
      within(screen.getByRole('radiogroup', { name: 'Must CERT-In be told?' })).getByRole('radio', { name: 'No' }),
    );
    await user.selectOptions(screen.getByRole('combobox', { name: 'What kind of breach' }), 'Lost or stolen device');
    await user.click(screen.getByRole('button', { name: 'Save as version 1' }));
    expect(await screen.findByText('Tick the personal data involved.')).toBeInTheDocument();
    expect(screen.getByRole('checkbox', { name: 'Name, age and sex' })).toHaveFocus();

    await user.click(screen.getByRole('checkbox', { name: 'Name, age and sex' }));
    await user.click(screen.getByRole('checkbox', { name: 'Mobile numbers and addresses' }));
    await user.type(screen.getByRole('textbox', { name: 'About how many patients may be affected' }), '40');
    await user.click(screen.getByRole('checkbox', { name: 'Unwanted calls or messages' }));
    await user.click(screen.getByRole('checkbox', { name: 'Removed the access that was misused' }));
    await user.click(
      screen.getByRole('checkbox', { name: 'Beware of calls or messages asking for money, codes or details' }),
    );
    await user.type(screen.getByRole('textbox', { name: 'Likely impact' }), 'Patients could get unwanted calls.');
    await user.click(screen.getByRole('button', { name: 'Save as version 1' }));

    expect(await screen.findByText('Version 1, saved on 14-12-2026 11:30 AM.')).toBeInTheDocument();
    expect(screen.getByText("The assessment says CERT-In needn't be told.")).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Save as version 2' })).toBeInTheDocument();
    const [sent] = api.sentTo(ASSESS);
    expect(sent?.headers.get('If-Match')).toBe('"0"');
    expect(sent?.body).toEqual({
      personalData: true,
      certIn: false,
      kind: 'lost_device',
      data: ['identity', 'contact'],
      affectedEstimate: 40,
      consequences: ['unwanted_contact'],
      measures: ['access_revoked'],
      steps: ['beware_calls'],
      impact: 'Patients could get unwanted calls.',
    });
    // CERT-In needn't be told, so only the Board's duties are left to record.
    const duty = within(screen.getByRole('radiogroup', { name: 'Duty done' }));
    expect(duty.getAllByRole('radio').map((radio) => radio.closest('label')?.textContent)).toEqual([
      'Board: intimation',
      'Board: report',
    ]);
    expect(await screen.findByRole('heading', { name: 'A data breach at Demo Diagnostics' })).toBeInTheDocument();
    expect(api.unexpected).toEqual([]);
  });

  it("shows the patients' notice in each of its languages, and the Board's to copy into its form", async () => {
    const api = fakeApi({
      ...signedIn(adminSession),
      [GET]: json(assessedBreach),
      [NOTICE('patients')]: [json(patientNotice('en')), json(patientNotice('hi'))],
      [NOTICE('board_intimation')]: json(boardIntimation),
    });
    const { user } = renderApp(`/breaches/${reportedBreach.id}`);

    expect(await screen.findByRole('heading', { name: 'A data breach at Demo Diagnostics' })).toBeInTheDocument();
    expect(screen.getByText('Draft, from the latest assessment')).toBeInTheDocument();
    await user.click(screen.getByRole('radio', { name: 'हिन्दी' }));
    const hindi = await screen.findByRole('heading', { name: 'डेमो डायग्नोस्टिक्स में डेटा उल्लंघन' });
    expect(hindi.closest('article')).toHaveAttribute('lang', 'hi');
    expect(screen.getByText('पैसे माँगने वाले कॉल से सावधान रहें।')).toBeInTheDocument();

    await user.click(
      within(screen.getByRole('radiogroup', { name: 'Notice' })).getByRole('radio', { name: 'Board: intimation' }),
    );
    expect(await screen.findByRole('heading', { name: 'Intimation of a personal data breach' })).toBeInTheDocument();
    expect(screen.getByText('About 40 Data Principals may be affected.')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Copy the text' }));
    expect(await screen.findByText('Copied.')).toBeInTheDocument();
    expect(await navigator.clipboard.readText()).toBe(boardIntimation.text);
    expect(api.unexpected).toEqual([]);
  });

  it('records the Board told outside Lab OS, and tells the patients chosen by number', async () => {
    const intimated = done(assessedBreach, 'board_intimation', '2026-12-14T06:30:00Z', 'BRD-2026-001');
    const added: PatientsAdded = {
      added: 1,
      alreadyIncluded: 0,
      unknownNumbers: ['P00000044'],
      breach: {
        ...intimated,
        patients: {
          total: 1,
          told: 0,
          toldOtherwise: 0,
          waiting: 1,
          unreachable: 0,
          held: 0,
          firstAddedAt: '2026-12-14T07:00:00Z',
        },
      },
    };
    const api = fakeApi({
      ...signedIn(adminSession),
      [GET]: json(assessedBreach),
      [NOTICE('patients')]: json(patientNotice('en')),
      [NOTIFIED]: json(intimated),
      [TELL]: json(added),
    });
    const { user } = renderApp(`/breaches/${reportedBreach.id}`);

    const duty = within(await screen.findByRole('radiogroup', { name: 'Duty done' }));
    await user.click(duty.getByRole('radio', { name: 'Board: report' }));
    expect(
      screen.getByText(
        "The Board's report needs the facts and the measures to prevent it happening again: add them to the assessment below first.",
      ),
    ).toBeInTheDocument();
    await user.click(duty.getByRole('radio', { name: 'Board: intimation' }));
    expect(
      screen.getByText("The Board's notice below is kept exactly as it is now, as the one sent."),
    ).toBeInTheDocument();
    await user.clear(screen.getByRole('textbox', { name: 'When it was done' }));
    await user.type(screen.getByRole('textbox', { name: 'When it was done' }), '14-12-2026 12:00');
    await user.type(screen.getByRole('textbox', { name: 'Reference given back, if any' }), 'BRD-2026-001');
    await user.click(screen.getByRole('button', { name: 'Record it' }));

    expect(await screen.findByText('Done on 14-12-2026 12:00 PM. Reference: BRD-2026-001.')).toBeInTheDocument();
    expect(api.sentTo(NOTIFIED)[0]?.body).toEqual({
      obligation: 'board_intimation',
      at: '2026-12-14T12:00:00+05:30',
      reference: 'BRD-2026-001',
    });

    await user.click(screen.getByRole('radio', { name: 'By patient number' }));
    const numbers = screen.getByRole('textbox', { name: 'Patient numbers' });
    await user.type(numbers, 'P00000043, p00000044{Enter}X1');
    await user.click(screen.getByRole('button', { name: 'Add these patients' }));
    expect(await screen.findByText("These aren't patient numbers: X1.")).toBeInTheDocument();
    expect(numbers).toHaveFocus();

    await user.clear(numbers);
    await user.type(numbers, 'P00000043, p00000044');
    await user.click(screen.getByRole('button', { name: 'Add these patients' }));
    expect(await screen.findByText('Added 1 patient.')).toBeInTheDocument();
    expect(screen.getByText('No patient has these numbers: P00000044.')).toBeInTheDocument();
    expect(screen.getByText('Waiting for their message to go')).toBeInTheDocument();
    const [told] = api.sentTo(TELL);
    expect(told?.body).toEqual({ method: 'numbers', numbers: ['P00000043', 'P00000044'] });
    expect(told?.headers.get('Idempotency-Key')).toMatch(UUID);
    expect(api.unexpected).toEqual([]);
  });

  it('closes the incident with the lessons learnt, after a last note, and then shows it closed', async () => {
    const finished = done(
      done(done(assessedBreach, 'board_intimation', '2026-12-14T06:30:00Z'), 'patients', '2026-12-14T07:00:00Z'),
      'board_report',
      '2026-12-15T06:30:00Z',
    );
    const noted: Breach = {
      ...finished,
      timeline: [...finished.timeline, { at: '2026-12-15T07:00:00Z', kind: 'note', text: 'The laptop was found.' }],
    };
    const closed: Breach = {
      ...noted,
      state: 'closed',
      closure: { closedAt: '2026-12-15T08:30:00Z', lessons: 'Laptops stay chained to the desk.' },
      timeline: [...noted.timeline, { at: '2026-12-15T08:30:00Z', kind: 'closed' }],
    };
    const api = fakeApi({
      ...signedIn(adminSession),
      [GET]: json(finished),
      [NOTICE('patients')]: json(patientNotice('en')),
      [NOTE]: json(noted, 201),
      [CLOSE]: json(closed),
    });
    const { user } = renderApp(`/breaches/${reportedBreach.id}`);

    await user.type(await screen.findByRole('textbox', { name: 'Add a note' }), 'The laptop was found.');
    await user.click(screen.getByRole('button', { name: 'Add the note' }));
    expect(await screen.findByText('The laptop was found.')).toBeInTheDocument();
    expect(screen.getByRole('textbox', { name: 'Add a note' })).toHaveValue('');
    expect(api.sentTo(NOTE)[0]?.body).toEqual({ text: 'The laptop was found.' });

    await user.click(screen.getByRole('button', { name: 'Close the incident' }));
    expect(await screen.findByText('Write what the lab learnt.')).toBeInTheDocument();
    expect(screen.getByRole('textbox', { name: 'Lessons learnt' })).toHaveFocus();
    await user.type(screen.getByRole('textbox', { name: 'Lessons learnt' }), 'Laptops stay chained to the desk.');
    await user.click(screen.getByRole('button', { name: 'Close the incident' }));

    expect(await screen.findByRole('heading', { level: 2, name: 'Closed on 15-12-2026 02:00 PM' })).toBeInTheDocument();
    expect(screen.getByText('Laptops stay chained to the desk.')).toBeInTheDocument();
    expect(screen.getByText('Closed.')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Add the note' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /^Save as version/ })).not.toBeInTheDocument();
    expect(api.sentTo(CLOSE)[0]?.body).toEqual({ lessons: 'Laptops stay chained to the desk.' });
    expect(api.unexpected).toEqual([]);
  });

  it("isn't open to the desk", async () => {
    fakeApi({ ...signedIn(deskSession) });
    renderApp(`/breaches/${reportedBreach.id}`);

    expect(await screen.findByRole('alert')).toHaveTextContent("You don't have permission to do this.");
  });
});
