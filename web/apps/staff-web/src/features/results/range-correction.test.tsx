import type { AffectedResultList } from '@labos/api-client/results';
import { screen, within } from '@testing-library/react';
import { fakeApi, json } from '../../test/fake-api';
import { cbcTest, pathologistSession, proposedReflex, signedIn, technologistSession } from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const TEST = cbcTest();
const CORRECTIONS = '/api/v1/results/range-corrections';
const PAGE = `/tests/${TEST.id}/range-corrections`;
const VERSION = '7c3b2a10-5d1e-4f7a-9b61-0c2d3e4f5a61';
const OTHER = '7c3b2a10-5d1e-4f7a-9b61-0c2d3e4f5a62';

/** Invented results and placeholder ranges. */
const affected: AffectedResultList = {
  versionId: VERSION,
  testCode: 'CBC',
  testName: 'Complete blood count',
  more: false,
  items: [
    {
      test: { ...proposedReflex.source, status: 'to-validate' },
      changes: [
        {
          parameterCode: 'HB',
          parameterName: 'Haemoglobin',
          value: '11.8',
          unit: 'g/dL',
          flagBefore: 'normal',
          flagAfter: 'low',
          rangeBefore: { low: '11.0', high: '15.5' },
          rangeAfter: { low: '12.0', high: '15.5' },
        },
      ],
    },
    {
      test: { ...proposedReflex.source, id: OTHER, sampleId: '0000000039', status: 'validated' },
      changes: [{ parameterCode: 'HB', parameterName: 'Haemoglobin' }],
    },
  ],
};

describe('corrected ranges', () => {
  it('shows what the corrected range changes, and reads the chosen results again for a reason [REQ-RSLT-034] [REQ-RSLT-035]', async () => {
    const api = fakeApi({
      ...signedIn(pathologistSession),
      [`GET ${CORRECTIONS}`]: [json(affected), json({ ...affected, items: [] })],
      [`POST ${CORRECTIONS}`]: json({ id: OTHER, reread: 1, toSendBack: 0 }, 201),
    });
    const { user } = renderApp(PAGE);

    const first = (await screen.findByText('Range 11.0–15.5, corrected to 12.0–15.5')).closest('tr') as HTMLElement;
    expect(within(first).getByText('Normal')).toBeInTheDocument();
    expect(within(first).getByText('Low')).toBeInTheDocument();
    await user.click(screen.getByRole('checkbox', { name: 'Read sample 0000000039 again' }));
    await user.click(screen.getByRole('button', { name: 'Read 1 result again' }));
    expect(await screen.findByText('Give a reason.')).toBeInTheDocument();
    expect(api.sentTo(`POST ${CORRECTIONS}`)).toHaveLength(0);

    await user.type(screen.getByRole('textbox', { name: /Reason/ }), ' Typed 11 for 12 ');
    await user.click(screen.getByRole('button', { name: 'Read 1 result again' }));

    expect(await screen.findByText('1 open test was read again.')).toBeInTheDocument();
    expect(await screen.findByText(/No result in this time would read differently/)).toBeInTheDocument();
    expect(api.sentTo(`GET ${CORRECTIONS}`)[0]?.query.get('days')).toBe('90');
    expect(api.sentTo(`POST ${CORRECTIONS}`)[0]?.body).toEqual({
      testId: TEST.id,
      versionId: VERSION,
      testResultIds: [proposedReflex.source.id],
      reason: 'Typed 11 for 12',
    });
  });

  it('is for signatories only [REQ-RSLT-035]', async () => {
    const api = fakeApi(signedIn(technologistSession));
    renderApp(PAGE);
    expect(await screen.findByRole('alert')).toBeInTheDocument();
    expect(api.sentTo(`GET ${CORRECTIONS}`)).toHaveLength(0);
  });
});
