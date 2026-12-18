import { bloodGroup, haemoglobin } from '../../test/fixtures';
import {
  emptyRange,
  emptyVersion,
  fromDays,
  type ParameterValues,
  type RangeValues,
  toDays,
  versionSchema,
  type VersionValues,
} from './version-form';

function version(...parameters: ParameterValues[]): VersionValues {
  return {
    ...emptyVersion(),
    code: 'CBC',
    name: 'Complete blood count',
    department: 'haematology',
    tube: 'edta',
    routineHours: '6',
    parameters,
  };
}

function hb(...ranges: Partial<RangeValues>[]): ParameterValues {
  return {
    code: 'hb',
    name: 'Haemoglobin',
    baseTest: haemoglobin,
    decimals: '1',
    ranges: ranges.map((range) => ({ ...emptyRange(), source: 'Placeholder source', low: '1', ...range })),
    entry: 'text',
    answers: [],
  };
}

/** A rapid card read from an invented answer list: no clinical content. */
function card(entry: ParameterValues['entry'], ...answers: { label: string; abnormal?: boolean }[]): ParameterValues {
  return {
    code: 'card',
    name: 'Card',
    baseTest: bloodGroup,
    decimals: '',
    ranges: [],
    entry,
    answers: answers.map((answer) => ({ abnormal: false, ...answer })),
  };
}

function problems(values: VersionValues): string[] {
  const result = versionSchema.safeParse(values);
  return result.success ? [] : result.error.issues.map((issue) => `${issue.path.join('.')} ${issue.message}`);
}

describe('ages', () => {
  it('turns months and years into days as ADR-037 does', () => {
    expect(toDays(18, 'years')).toBe(6575);
    expect(toDays(6, 'months')).toBe(183);
    expect(toDays(1, 'months')).toBe(30);
    expect(toDays(28, 'days')).toBe(28);
  });

  it('shows days in the largest unit that gives them back exactly', () => {
    expect(fromDays(6575)).toEqual({ value: 18, unit: 'years' });
    expect(fromDays(183)).toEqual({ value: 6, unit: 'months' });
    expect(fromDays(28)).toEqual({ value: 28, unit: 'days' });
    expect(fromDays(0)).toEqual({ value: 0, unit: 'years' });
    for (let days = 0; days <= 800; days += 1) {
      const { value, unit } = fromDays(days);
      expect(toDays(value, unit)).toBe(days);
    }
  });
});

describe('the form rules', () => {
  it('sends a range with its critical limits, the critical low at most the low limit and the critical high at least the high (ADR-068)', () => {
    const parsed = versionSchema.parse(version(hb({ low: '12', high: '15.5', criticalLow: '7', criticalHigh: '20' })));
    expect(parsed.parameters[0]?.ranges[0]).toMatchObject({ low: 12, high: 15.5, criticalLow: 7, criticalHigh: 20 });

    expect(problems(version(hb({ low: '12', high: '15.5', criticalLow: '12.5', criticalHigh: '15' })))).toEqual([
      'parameters.0.ranges.0.criticalLow criticalAboveLow',
      'parameters.0.ranges.0.criticalHigh criticalBelowHigh',
    ]);
    expect(problems(version(hb({ low: '12', criticalLow: 'seven' })))).toEqual([
      'parameters.0.ranges.0.criticalLow limit',
    ]);
  });

  it('sends an answer list in order with each answer marked, and a narrative as such (ADR-067)', () => {
    const parsed = versionSchema.parse(
      version(card('answers', { label: ' Positive ', abnormal: true }, { label: 'Negative' }), {
        ...card('narrative'),
        code: 'notes',
      }),
    );

    expect(parsed.parameters).toEqual([
      {
        code: 'CARD',
        name: 'Card',
        baseTest: 'ABO',
        ranges: [],
        answers: [
          { label: 'Positive', abnormal: true },
          { label: 'Negative', abnormal: false },
        ],
      },
      { code: 'NOTES', name: 'Card', baseTest: 'ABO', ranges: [], narrative: true },
    ]);
  });

  it('wants 2 to 20 answers, each labelled once whatever its case', () => {
    expect(problems(version(card('answers', { label: 'Positive' })))).toEqual(['parameters.0.answers answersSize']);
    expect(problems(version(card('answers', { label: 'Positive' }, { label: 'positive' }, { label: ' ' })))).toEqual([
      'parameters.0.answers.1.label duplicateAnswer',
      'parameters.0.answers.2.label required',
    ]);
  });

  it('sends a parameter without a unit with no decimals and no ranges', () => {
    const parsed = versionSchema.parse(
      version({
        code: 'abo',
        name: 'Blood group',
        baseTest: bloodGroup,
        decimals: '3',
        ranges: [emptyRange()],
        entry: 'text',
        answers: [],
      }),
    );

    expect(parsed).toEqual({
      name: 'Complete blood count',
      department: 'haematology',
      tube: 'edta',
      turnaroundHours: { routine: 6 },
      sensitive: false,
      parameters: [{ code: 'ABO', name: 'Blood group', baseTest: 'ABO', ranges: [] }],
    });
  });

  it('checks turnaround times, parameter codes and the limits of each range', () => {
    const values = {
      ...version(hb({ low: '', high: '' }, { low: '15', high: '12', fromValue: '2', toValue: '1' }), {
        ...hb(),
        name: 'Repeat',
        decimals: '5',
      }),
      routineHours: '4',
      urgentHours: '6',
    };

    expect(problems(values)).toEqual([
      'parameters.0.ranges.0.low noLimit',
      'parameters.0.ranges.1.toValue ageToAfterFrom',
      'parameters.0.ranges.1.high belowLow',
      'parameters.1.decimals decimals',
      'urgentHours aboveRoutine',
      'parameters.1.code duplicateCode',
    ]);
  });

  it("needs a department, which decides who may sign the test's reports", () => {
    expect(problems({ ...version(hb({ high: '2' })), department: '' })).toEqual(['department required']);
  });
});
