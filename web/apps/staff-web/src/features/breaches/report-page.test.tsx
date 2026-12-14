import { screen } from '@testing-library/react';
import { fakeApi, json } from '../../test/fake-api';
import { adminSession, BREACHES_PATH, deskSession, reportedBreach, signedIn } from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const REPORT = `POST ${BREACHES_PATH}`;
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;
const IST_MINUTE = /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:00\+05:30$/;

describe('reporting a breach', () => {
  it('is open to anyone on staff, from their navigation, and says it reached the lab admin', async () => {
    const api = fakeApi({ ...signedIn(deskSession), [REPORT]: json(reportedBreach, 201) });
    const { user } = renderApp('/');

    await user.click(await screen.findByRole('link', { name: 'Report a breach' }));
    expect(await screen.findByRole('heading', { level: 1, name: 'Report a breach' })).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Breaches' })).not.toBeInTheDocument();
    expect(screen.queryByRole('checkbox', { name: /This is a drill/ })).not.toBeInTheDocument();
    await user.type(
      screen.getByRole('textbox', { name: 'What happened, in one line' }),
      'A laptop was left on a train',
    );
    await user.type(
      screen.getByRole('textbox', { name: 'What you know' }),
      'The desk laptop was left on the 08:10 train. It was locked.',
    );
    await user.type(screen.getByRole('textbox', { name: 'Where it happened, if known' }), 'The 08:10 train');
    await user.click(screen.getByRole('button', { name: 'Report the breach' }));

    expect(
      await screen.findByText(
        'Reported: A laptop was left on a train. The lab admin will see it on the breach register.',
      ),
    ).toBeInTheDocument();
    const [sent] = api.sentTo(REPORT);
    const { awareAt, ...rest } = sent?.body as { awareAt: string };
    expect(awareAt).toMatch(IST_MINUTE);
    expect(rest).toEqual({
      summary: 'A laptop was left on a train',
      description: 'The desk laptop was left on the 08:10 train. It was locked.',
      drill: false,
      location: 'The 08:10 train',
    });
    expect(sent?.headers.get('Idempotency-Key')).toMatch(UUID);

    await user.click(screen.getByRole('button', { name: 'Report another' }));
    expect(screen.getByRole('textbox', { name: 'What happened, in one line' })).toHaveValue('');
    expect(api.unexpected).toEqual([]);
  });

  it('points to each field to fix before sending anything', async () => {
    const api = fakeApi({ ...signedIn(deskSession) });
    const { user } = renderApp('/breaches/new');

    const aware = await screen.findByRole('textbox', { name: 'When the lab became aware of it' });
    await user.clear(aware);
    await user.type(screen.getByRole('textbox', { name: 'When it began, if known' }), '01-01-2099 10:00');
    await user.type(screen.getByRole('textbox', { name: 'When it ended, if known' }), '31-13-2026 10:00');
    await user.click(screen.getByRole('button', { name: 'Report the breach' }));

    expect(await screen.findByText('Say what happened in one line.')).toBeInTheDocument();
    expect(screen.getByRole('textbox', { name: 'What happened, in one line' })).toHaveFocus();
    expect(screen.getByText('Describe what you know.')).toBeInTheDocument();
    expect(screen.getByText('Enter the date and time.')).toBeInTheDocument();
    expect(screen.getByText('This time is in the future.')).toBeInTheDocument();
    expect(screen.getByText('Enter the date and time as DD-MM-YYYY HH:MM.')).toBeInTheDocument();

    await user.type(aware, '14-12-2026 10:00 AM');
    await user.clear(screen.getByRole('textbox', { name: 'When it began, if known' }));
    await user.type(screen.getByRole('textbox', { name: 'When it began, if known' }), '14-12-2026 09:00');
    await user.clear(screen.getByRole('textbox', { name: 'When it ended, if known' }));
    await user.type(screen.getByRole('textbox', { name: 'When it ended, if known' }), '14-12-2026 08:00');
    await user.click(screen.getByRole('button', { name: 'Report the breach' }));

    expect(await screen.findByText('This is before it began.')).toBeInTheDocument();
    expect(api.sentTo(REPORT)).toHaveLength(0);
  });

  it('takes the lab admin to the incident reported, and lets the admin report a drill', async () => {
    const drill = { ...reportedBreach, drill: true };
    const api = fakeApi({
      ...signedIn(adminSession),
      [REPORT]: json(drill, 201),
      [`GET ${BREACHES_PATH}/${drill.id}`]: json(drill),
    });
    const { user } = renderApp('/breaches/new');

    await user.type(
      await screen.findByRole('textbox', { name: 'What happened, in one line' }),
      'A laptop was left on a train',
    );
    await user.type(screen.getByRole('textbox', { name: 'What you know' }), 'The desk laptop was left on a train.');
    await user.clear(screen.getByRole('textbox', { name: 'When the lab became aware of it' }));
    await user.type(screen.getByRole('textbox', { name: 'When the lab became aware of it' }), '14-12-2026 10:00 AM');
    await user.click(screen.getByRole('checkbox', { name: /This is a drill/ }));
    await user.click(screen.getByRole('button', { name: 'Report the breach' }));

    expect(await screen.findByRole('heading', { level: 1, name: 'A laptop was left on a train' })).toHaveFocus();
    expect(api.sentTo(REPORT)[0]?.body).toEqual({
      summary: 'A laptop was left on a train',
      description: 'The desk laptop was left on a train.',
      awareAt: '2026-12-14T10:00:00+05:30',
      drill: true,
    });
    expect(api.unexpected).toEqual([]);
  });
});
